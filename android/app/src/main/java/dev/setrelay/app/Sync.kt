package dev.setrelay.app

import android.content.Context
import android.net.Uri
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
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

private const val PAIRING_LIMIT_BYTES = 32 * 1024L
private const val BOOTSTRAP_LIMIT_BYTES = 8 * 1024 * 1024L

internal data class Connection(val host: String = "", val port: Int = 8443, val paired: Boolean = false)

private data class Pairing(val name: String, val ca: X509Certificate, val token: String) {
    companion object {
        fun parse(raw: String): Pairing {
            val json = JSONObject(raw)
            require(json.getInt("schema_version") == SCHEMA_VERSION)
            val name = json.getString("tls_name")
            require(name == "setrelay.internal") { "Unknown SetRelay TLS name." }
            val token = json.getString("token")
            require(Regex("[A-Za-z0-9_-]{43}").matches(token))
            require(Base64.decode(token, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP).size == 32)
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(json.getString("ca_pem").byteInputStream()) as X509Certificate
            require(cert.basicConstraints >= 0) { "The pairing file must contain a CA certificate." }
            cert.checkValidity()
            return Pairing(name, cert, token)
        }
    }
}

internal data class SyncResult(val uploaded: Int, val conflicts: Int)

internal class Sync(private val context: Context, private val store: WorkoutStore) {
    private val preferences = context.getSharedPreferences("connection", Context.MODE_PRIVATE)

    fun connection(): Connection = Connection(
        host = preferences.getString("host", "").orEmpty(),
        port = preferences.getInt("port", 8443),
        paired = preferences.contains("pairing"),
    )

    fun importPairing(uri: Uri) {
        val raw = context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
            val data = ByteArray(PAIRING_LIMIT_BYTES.toInt() + 1)
            var used = 0
            while (used < data.size) {
                val count = input.read(data, used, data.size - used)
                if (count < 0) break
                used += count
            }
            require(used <= PAIRING_LIMIT_BYTES) { "This file is too large to be a pairing file." }
            data.decodeToString(endIndex = used, throwOnInvalidSequence = true)
        } ?: throw IOException("Could not open the pairing file.")
        Pairing.parse(raw)
        check(preferences.edit().putString("pairing", raw).commit()) { "Could not save pairing." }
    }

    fun saveAddress(hostText: String, portText: String) {
        val host = hostText.trim().removeSurrounding("[", "]")
        val port = requireNotNull(portText.trim().toIntOrNull()) { "Enter a port number." }
        require(host.isNotEmpty() && host.none { it.isWhitespace() || it in "/?#@%" }) {
            "Enter the server’s IP address or hostname."
        }
        require(port in 1..65535) { "Enter a port from 1 to 65535." }
        HttpUrl.Builder().scheme("https").host(host).port(port).build()
        check(preferences.edit().putString("host", host).putInt("port", port).commit()) {
            "Could not save the server address."
        }
    }

    suspend fun run(): SyncResult {
        val endpoint = connection()
        require(endpoint.host.isNotBlank()) { "Save your server address first." }
        val raw = requireNotNull(preferences.getString("pairing", null)) { "Import a pairing file first." }
        val pairing = Pairing.parse(raw)
        val client = makeClient(pairing, endpoint.host)
        val base = HttpUrl.Builder().scheme("https").host(pairing.name).port(endpoint.port).build()
        fun request(vararg path: String): Request.Builder {
            val url = base.newBuilder()
            path.forEach { url.addPathSegment(it) }
            return Request.Builder().url(url.build()).header("Authorization", "Bearer " + pairing.token)
        }
        var uploaded = 0
        var conflicts = 0
        try {
            for (session in store.queue()) {
                val frozen = store.freeze(session.uuid)
                val upload = request("v1", "sessions", frozen.uuid)
                    .put(frozen.body.toRequestBody("application/json".toMediaType())).build()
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
            val bootstrap = client.newCall(request("v1", "bootstrap").get().build()).execute().use { reply ->
                if (reply.code != 200) throw IOException("Plan download failed (HTTP ${reply.code}).")
                checkNotNull(reply.body).limitedText(BOOTSTRAP_LIMIT_BYTES)
            }
            store.replaceCache(bootstrap)
            return SyncResult(uploaded, conflicts)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun makeClient(pairing: Pairing, host: String): OkHttpClient {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("setrelay", pairing.ca)
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val trust = factory.trustManagers.filterIsInstance<X509TrustManager>().single()
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, trust)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(if (hostname == pairing.name) host else hostname)
            })
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(6, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun ResponseBody.limitedText(max: Long): String {
        val source = source()
        if (source.request(max + 1)) throw IOException("The server response is too large.")
        return source.readUtf8()
    }
}
