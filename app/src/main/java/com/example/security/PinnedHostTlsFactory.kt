package com.example.security

import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.X509TrustManager

/**
 * Thrown during the TLS handshake before any HTTP headers or device tokens are
 * transmitted whenever Big Mac's certificate SPKI fingerprint does not match
 * the pinned host identity.
 */
class WrongHostIdentityException(
    val expectedPin: String,
    val observedPin: String
) : CertificateException(
    "Big Mac host identity mismatch. Expected $expectedPin, observed $observedPin."
)

object PinnedHostTlsFactory {

    fun computeSpkiPin(certificate: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded)
        val b64 = Base64Util.encode(digest)
        return "sha256/$b64"
    }

    fun createPinnedClient(
        expectedPin: String,
        expectedHost: String,
        connectTimeoutSeconds: Long = 8,
        readTimeoutSeconds: Long = 20
    ): OkHttpClient {
        val normalizedExpected = HostPairingConfig.normalizeFingerprint(expectedPin)
        require(HostPairingConfig.isValidFingerprint(normalizedExpected)) {
            "Invalid expected host SPKI pin."
        }

        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Client auth not used on Android peer.")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw WrongHostIdentityException(normalizedExpected, "none")
                leaf.checkValidity()
                val observedPin = computeSpkiPin(leaf)
                val matches = MessageDigest.isEqual(
                    normalizedExpected.toByteArray(Charsets.UTF_8),
                    observedPin.toByteArray(Charsets.UTF_8)
                )
                if (!matches) {
                    throw WrongHostIdentityException(normalizedExpected, observedPin)
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustManager), SecureRandom())

        // Verify the connected peer matches our configured host AND its leaf cert
        // matches the exact pinned SPKI digest (preventing redirect/MITM confusion).
        val hostnameVerifier = HostnameVerifier { hostname, session ->
            val cleanExpected = expectedHost.trim().trim('[', ']')
            val cleanActual = hostname.trim().trim('[', ']')
            if (!cleanActual.equals(cleanExpected, ignoreCase = true)) {
                return@HostnameVerifier false
            }
            val peerCert = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }
                .getOrNull() ?: return@HostnameVerifier false
            val observed = computeSpkiPin(peerCert)
            MessageDigest.isEqual(
                normalizedExpected.toByteArray(Charsets.UTF_8),
                observed.toByteArray(Charsets.UTF_8)
            )
        }

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun unwrapWrongHostIdentity(error: Throwable): WrongHostIdentityException? {
        var current: Throwable? = error
        val seen = HashSet<Throwable>()
        while (current != null && seen.add(current)) {
            if (current is WrongHostIdentityException) return current
            if (current is SSLPeerUnverifiedException) {
                return WrongHostIdentityException("pinned host", "unverified peer")
            }
            current = current.cause
        }
        return null
    }
}
