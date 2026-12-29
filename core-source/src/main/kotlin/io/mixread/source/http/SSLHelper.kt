package io.mixread.source.http

import android.annotation.SuppressLint
import java.io.IOException
import java.io.InputStream
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * SSL helpers providing optional permissive TLS for legacy book-source sites
 * as well as standard certificate-backed SSL socket factories.
 */
@Suppress("unused")
object SSLHelper {

    data class SSLParams(
        val sslSocketFactory: SSLSocketFactory,
        val trustManager: X509TrustManager
    )

    @SuppressLint("CustomX509TrustManager")
    val unsafeTrustManager: X509TrustManager = object : X509TrustManager {
        @SuppressLint("TrustAllX509TrustManager")
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit

        @SuppressLint("TrustAllX509TrustManager")
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    val unsafeSSLSocketFactory: SSLSocketFactory by lazy {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(unsafeTrustManager), null)
        sslContext.socketFactory
    }

    @SuppressLint("BadHostnameVerifier")
    val unsafeHostnameVerifier: HostnameVerifier = HostnameVerifier { _, _ -> true }

    fun getSslSocketFactory(
        trustManager: X509TrustManager? = null,
        bksFile: InputStream? = null,
        password: String? = null,
        vararg certificates: InputStream
    ): SSLParams? = runCatching {
        val keyManagers = prepareKeyManager(bksFile, password)
        val trustManagers = if (certificates.isNotEmpty()) prepareTrustManager(*certificates) else emptyArray()
        val manager = trustManager ?: chooseTrustManager(trustManagers)
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(keyManagers, arrayOf<TrustManager>(manager), null)
        SSLParams(sslContext.socketFactory, manager)
    }.getOrNull()

    private fun prepareKeyManager(bksFile: InputStream?, password: String?): Array<KeyManager>? {
        if (bksFile == null || password == null) return null
        return runCatching {
            val clientKeyStore = KeyStore.getInstance("BKS")
            clientKeyStore.load(bksFile, password.toCharArray())
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(clientKeyStore, password.toCharArray())
            kmf.keyManagers
        }.getOrNull()
    }

    private fun prepareTrustManager(vararg certificates: InputStream): Array<TrustManager> {
        val certificateFactory = CertificateFactory.getInstance("X.509")
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType())
        keyStore.load(null)
        for ((index, certStream) in certificates.withIndex()) {
            val cert = certificateFactory.generateCertificate(certStream)
            keyStore.setCertificateEntry(index.toString(), cert)
            try {
                certStream.close()
            } catch (_: IOException) {
            }
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(keyStore)
        return tmf.trustManagers
    }

    private fun chooseTrustManager(trustManagers: Array<TrustManager>): X509TrustManager {
        for (tm in trustManagers) {
            if (tm is X509TrustManager) return tm
        }
        throw IllegalStateException("No X509TrustManager found")
    }
}
