package dev.setrelay.app

import android.util.Base64
import okhttp3.HttpUrl
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal const val SERVER_TLS_NAME = "setrelay.internal"

private const val QR_PREFIX = "setrelay:"
private const val TOKEN_ENCODING = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
private val fingerprintPattern = Regex("[0-9a-f]{64}")
private val tokenPattern = Regex("[A-Za-z0-9_-]{43}")

internal data class ServerAddress(val host: String, val port: Int) {
    companion object {
        fun parse(hostText: String, portText: String): ServerAddress {
            val host = hostText.trim().removeSurrounding("[", "]")
            val port = requireNotNull(portText.trim().toIntOrNull()) { "Enter a port number." }
            require(host.isNotEmpty() && host.none { it.isWhitespace() || it in "/?#@%" }) {
                "Enter the server’s IP address or hostname."
            }
            require(port in 1..65535) { "Enter a port from 1 to 65535." }
            val url = HttpUrl.Builder().scheme("https").host(host).port(port).build()
            return ServerAddress(url.host, url.port)
        }
    }
}

internal data class PairingCode(val address: ServerAddress, val fingerprint: String, val invite: String) {
    companion object {
        fun parse(raw: String): PairingCode {
            require(raw.length <= 1024 && raw.startsWith(QR_PREFIX)) { "Scan a SetRelay pairing QR code." }
            try {
                val json = JSONObject(raw.removePrefix(QR_PREFIX))
                require(json.getInt("v") == 1)
                val encodedAddress = json.getString("address")
                val separator = encodedAddress.lastIndexOf(':')
                require(separator > 0)
                val host = encodedAddress.substring(0, separator)
                require(':' !in host || (host.startsWith('[') && host.endsWith(']')))
                val address = ServerAddress.parse(host, encodedAddress.substring(separator + 1))
                val fingerprint = json.getString("ca_sha256")
                require(fingerprintPattern.matches(fingerprint))
                val invite = json.getString("invite")
                require(validToken(invite))
                return PairingCode(address, fingerprint, invite)
            } catch (e: Exception) {
                throw IllegalArgumentException("This SetRelay pairing code is invalid.", e)
            }
        }
    }
}

internal data class Pairing(val ca: X509Certificate, val token: String)

internal fun newDeviceToken(): String {
    val secret = ByteArray(32)
    SecureRandom().nextBytes(secret)
    return Base64.encodeToString(secret, TOKEN_ENCODING)
}

internal fun validToken(token: String): Boolean =
    tokenPattern.matches(token) &&
        Base64.encodeToString(Base64.decode(token, TOKEN_ENCODING), TOKEN_ENCODING) == token

internal fun sha256Fingerprint(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

internal fun readCertificate(encoded: ByteArray): X509Certificate =
    CertificateFactory.getInstance("X.509")
        .generateCertificate(encoded.inputStream()) as X509Certificate

internal fun trustFor(ca: X509Certificate): X509TrustManager {
    val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
        load(null)
        setCertificateEntry("setrelay", ca)
    }
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
    return factory.trustManagers.filterIsInstance<X509TrustManager>().single()
}

internal class PinnedCertificateAuthority(private val fingerprint: String) : X509TrustManager {
    @Volatile
    var acceptedAuthority: X509Certificate? = null
        private set

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val ca = chain.firstOrNull { it.basicConstraints >= 0 && sha256Fingerprint(it.encoded) == fingerprint }
            ?: throw CertificateException("The server certificate does not match the pairing code.")
        ca.checkValidity()
        trustFor(ca).checkServerTrusted(chain, authType)
        acceptedAuthority = ca
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        throw CertificateException("Client certificate authentication is unavailable.")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
