package com.pulse.app.data.lan

import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** "AB12-CD34-EF56-7890": the form shown on both devices so the user can compare them. */
fun shortFingerprint(fp: String): String = fp.take(16).chunked(4).joinToString("-").uppercase()

/**
 * TLS for the PC's self-signed certificate: no CA, trust is the certificate fingerprint.
 * With [pin] set, any other certificate is rejected; with null (pairing), the fingerprint seen is recorded
 * so the user can verify it before the pairing code is sent.
 */
class PinnedTls(private val pin: String?) {
    @Volatile var seen: String? = null
        private set

    private val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("client certs not supported")
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val fp = sha256Hex(chain[0].encoded)
            seen = fp
            if (pin != null && !pin.equals(fp, ignoreCase = true)) throw CertificateException("Empreinte du PC différente de celle enregistrée")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    fun apply(base: OkHttpClient): OkHttpClient {
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        return base.newBuilder()
            .sslSocketFactory(ctx.socketFactory, trustManager)
            .hostnameVerifier { _, _ -> true }  // addressed by IP on the LAN; identity = pinned fingerprint
            .build()
    }
}
