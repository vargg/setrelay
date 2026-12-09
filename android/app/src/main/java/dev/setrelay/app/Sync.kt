package dev.setrelay.app

import android.content.Context
import android.util.Base64
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

private const val BOOTSTRAP_LIMIT_BYTES = 8 * 1024 * 1024L
private val jsonMediaType = "application/json".toMediaType()

internal data class Connection(
    val host: String = "",
    val port: Int = 8443,
    val paired: Boolean = false,
    val lastSyncMillis: Long? = null,
)

internal data class SyncResult(val uploaded: Int, val conflicts: Int)

internal class Sync(
    context: Context,
    private val store: WorkoutStore,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val preferences = context.getSharedPreferences("connection", Context.MODE_PRIVATE)

    fun connection(): Connection {
        val paired = preferences.contains("device_token") && preferences.contains("server_ca")
        return Connection(
            host = preferences.getString("host", "").orEmpty(),
            port = preferences.getInt("port", 8443),
            paired = paired,
            lastSyncMillis = preferences.getLong("last_sync", 0L).takeIf { paired && it > 0 },
        )
    }

    suspend fun pair(raw: String) {
        val code = PairingCode.parse(raw)
        val inviteID = sha256Fingerprint(code.invite.toByteArray())
        val token = if (preferences.getString("pending_invite", null) == inviteID) {
            preferences.getString("pending_token", null)
        } else null
        val deviceToken = token ?: newDeviceToken().also {
            check(preferences.edit().putString("pending_invite", inviteID).putString("pending_token", it).commit()) {
                "Could not save the pairing attempt."
            }
        }
        val trust = PinnedCertificateAuthority(code.fingerprint)
        withClient(code.address, trust) { client ->
            val body = JSONObject().put("invite", code.invite).put("device_token", deviceToken)
            val request = request(code.address, "v1", "pair", "redeem")
                .post(body.toString().toRequestBody(jsonMediaType)).build()
            client.newCall(request).execute().use { reply ->
                when (reply.code) {
                    204 -> Unit
                    401, 409, 410 -> throw IOException("This pairing code is unavailable. Start the server with --pair for a new code.")
                    else -> throw IOException("Pairing failed (HTTP ${reply.code}).")
                }
            }
        }
        val ca = checkNotNull(trust.acceptedAuthority)
        val serializedCA = Base64.encodeToString(ca.encoded, Base64.NO_WRAP)
        val switched = preferences.getString("server_ca", null) != serializedCA
        // Clear only the downloaded plan when the server changes. Drafts have their own snapshots.
        if (switched) store.clearCache()
        val edit = preferences.edit()
            .putString("host", code.address.host)
            .putInt("port", code.address.port)
            .putString("server_ca", serializedCA)
            .putString("device_token", deviceToken)
            .remove("pairing")
            .remove("pending_invite")
            .remove("pending_token")
        if (switched) edit.remove("last_sync")
        check(edit.commit()) { "Could not save pairing." }
    }

    fun saveAddress(hostText: String, portText: String) {
        val address = ServerAddress.parse(hostText, portText)
        check(preferences.edit().putString("host", address.host).putInt("port", address.port).commit()) {
            "Could not save the server address."
        }
    }

    fun clearConnection() {
        check(preferences.edit().clear().commit()) { "Could not clear the server connection." }
    }

    suspend fun downloadPlan() {
        val (address, pairing) = pairedServer()
        withClient(address, trustFor(pairing.ca)) { client ->
            refresh(client, address, pairing.token)
        }
    }

    suspend fun run(): SyncResult {
        val (address, pairing) = pairedServer()
        return withClient(address, trustFor(pairing.ca)) { client ->
            var uploaded = 0
            var conflicts = 0
            for (session in store.queue()) {
                val frozen = store.freeze(session.uuid)
                val upload = request(address, "v1", "sessions", frozen.uuid)
                    .header("Authorization", "Bearer " + pairing.token)
                    .put(frozen.body.toRequestBody(jsonMediaType)).build()
                val conflict = client.newCall(upload).execute().use { reply ->
                    when (reply.code) {
                        409 -> true
                        200, 201 -> {
                            val acknowledged = reply.body?.let { JSONObject(it.limitedText(4096L)).getString("uuid") }
                            check(acknowledged == frozen.uuid) { "The server did not confirm this workout." }
                            false
                        }
                        else -> throw IOException("Workout upload failed (HTTP ${reply.code}).")
                    }
                }
                store.resolve(frozen.uuid, conflict)
                if (conflict) conflicts++ else uploaded++
            }
            refresh(client, address, pairing.token)
            SyncResult(uploaded, conflicts)
        }
    }

    private fun pairedServer(): Pair<ServerAddress, Pairing> {
        val endpoint = connection()
        require(endpoint.paired) { "Scan a pairing QR code first." }
        val encoded = requireNotNull(preferences.getString("server_ca", null))
        val token = requireNotNull(preferences.getString("device_token", null))
        require(validToken(token)) { "Scan a new pairing QR code." }
        val ca = readCertificate(Base64.decode(encoded, Base64.NO_WRAP))
        return ServerAddress(endpoint.host, endpoint.port) to Pairing(ca, token)
    }

    private suspend fun refresh(client: OkHttpClient, address: ServerAddress, token: String) {
        val pull = request(address, "v1", "bootstrap").header("Authorization", "Bearer " + token).get().build()
        val bootstrap = client.newCall(pull).execute().use { reply ->
            if (reply.code != 200) throw IOException("Plan download failed (HTTP ${reply.code}).")
            checkNotNull(reply.body).limitedText(BOOTSTRAP_LIMIT_BYTES)
        }
        store.replaceCache(bootstrap)
        check(preferences.edit().putLong("last_sync", clock.millis()).commit()) {
            "Could not save the last sync time."
        }
    }

    private fun request(address: ServerAddress, vararg path: String): Request.Builder {
        val url = HttpUrl.Builder().scheme("https").host(SERVER_TLS_NAME).port(address.port)
        path.forEach { url.addPathSegment(it) }
        return Request.Builder().url(url.build())
    }

    private inline fun <T> withClient(address: ServerAddress, trust: X509TrustManager, block: (OkHttpClient) -> T): T {
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val client = OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, trust)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(if (hostname == SERVER_TLS_NAME) address.host else hostname)
            })
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(6, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
        try {
            return block(client)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun ResponseBody.limitedText(max: Long): String {
        val source = source()
        if (source.request(max + 1)) throw IOException("The server response is too large.")
        return source.readUtf8()
    }
}
