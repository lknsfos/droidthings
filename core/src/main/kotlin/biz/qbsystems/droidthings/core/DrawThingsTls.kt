package biz.qbsystems.droidthings.core

import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Trusts the certificate authority that Draw Things ships with, plus the system's own. */
internal object DrawThingsTls {
    val socketFactory: SSLSocketFactory by lazy {
        val authority = checkNotNull(javaClass.getResourceAsStream("/draw_things_root_ca.crt")).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("draw-things", authority)
        }
        val managers = listOf(trustManager(store), trustManager(null))
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(EitherTrustManager(managers)), null)
        }.socketFactory
    }

    private fun trustManager(store: KeyStore?): X509TrustManager =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).run {
            init(store)
            trustManagers.filterIsInstance<X509TrustManager>().first()
        }

    private class EitherTrustManager(private val managers: List<X509TrustManager>) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("Not a server")

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            var failure: CertificateException? = null
            for (manager in managers) {
                try {
                    return manager.checkServerTrusted(chain, authType)
                } catch (e: CertificateException) {
                    if (failure == null) failure = e
                }
            }
            throw checkNotNull(failure)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            managers.flatMap { it.acceptedIssuers.asList() }.toTypedArray()
    }
}
