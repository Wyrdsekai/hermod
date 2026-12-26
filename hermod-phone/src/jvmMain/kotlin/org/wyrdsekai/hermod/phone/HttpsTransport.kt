package org.wyrdsekai.hermod.phone

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * The way to the machine with the page over HTTPS, with what the JVM and Android both have.
 *
 * @param base  where the page is, such as `https://10.0.0.2:4243`, as the link in the QR code begins
 * @param trust whom it believes there: [authority] for the certificate that a house makes for itself, or null for a
 *              name with a certificate that everybody believes
 */
class HttpsTransport(base: String, private val trust: SSLSocketFactory? = null, private val connectTimeoutMs: Int = 10_000) : Transport {

    constructor(base: String, trust: SSLSocketFactory?) : this(base, trust, 10_000)

    private val base = base.trimEnd('/').also { require(it.startsWith("https://")) { "a page is reached over https" } }

    override fun post(path: String, json: String): Reply {
        try {
            val c = URI(base + path).toURL().openConnection() as HttpsURLConnection
            if (trust != null) c.sslSocketFactory = trust
            c.connectTimeout = connectTimeoutMs
            c.readTimeout = 40_000 // the machine holds a question for up to twenty seconds before it says "ask again"
            c.requestMethod = "POST"
            c.doOutput = true
            val body = json.toByteArray(Charsets.UTF_8)
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            return Reply(status, text)
        } catch (e: IOException) {
            throw Unreachable("the machine with the page was not reached: " + (e.message ?: e.javaClass.simpleName), e)
        }
    }

    /** The list of words that the house serves, for [Words.list], which checks it. */
    fun words(): String {
        try {
            val c = URI("$base/words.txt").toURL().openConnection() as HttpsURLConnection
            if (trust != null) c.sslSocketFactory = trust
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            if (c.responseCode != 200) throw Unreachable("the machine with the page has no list of words (" + c.responseCode + ")")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: IOException) {
            throw Unreachable("the machine with the page was not reached: " + (e.message ?: e.javaClass.simpleName), e)
        }
    }

    companion object {
        /**
         * Believe one authority and nobody else: the one that a house makes for the address of its page. A certificate
         * that it did not sign, or one for another address, is refused.
         *
         * @param der the authority's certificate, as `/hermod.crt` gives it
         */
        fun authority(der: ByteArray): SSLSocketFactory {
            val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            store.setCertificateEntry("house", CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)))
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
            return SSLContext.getInstance("TLS").apply { init(null, factory.trustManagers, null) }.socketFactory
        }

        /**
         * The authority of the house whose code somebody showed. The machine at the address is asked for it, and it is
         * believed only if it is the one that the link names ([Pairing.print]): the link came from the screen of
         * somebody of the house, and whoever stands between the phone and the house cannot have written it.
         *
         * @throws Unreachable if that machine shows another authority, or none
         */
        fun known(base: String, print: String): ByteArray {
            val der = shown(base) ?: throw Unreachable("the machine at that address shows no authority of a house")
            if (Pairing.printOf(der) != print) throw Unreachable("the machine at that address is not the one that the code is from")
            return der
        }

        /**
         * The authority that the machine at this address shows, taken at its word: for a link that does not name one,
         * as an older house makes them. Whoever stands between the phone and the house at that moment can show their
         * own. They cannot put a key of theirs into the house with it, because the answer to a code is sealed with the
         * code; but they would read what the phone asks afterwards. So an app shows [print] of it for its person to
         * compare, and keeps it: from then on only [authority] of it is believed.
         *
         * @return the certificate, or null if that machine serves its page under a certificate that is not the house's own
         */
        fun atFirstSight(base: String): ByteArray? = shown(base)

        private fun shown(base: String): ByteArray? {
            val all = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = throw java.security.cert.CertificateException("no")
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) { /* looked at below, and believed by nobody else */ }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val blind = SSLContext.getInstance("TLS").apply { init(null, arrayOf(all), SecureRandom()) }.socketFactory
            try {
                val c = URI(base.trimEnd('/') + "/hermod.crt").toURL().openConnection() as HttpsURLConnection
                c.sslSocketFactory = blind
                c.setHostnameVerifier { _, _ -> true }
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.connect()
                val shown = c.serverCertificates.first() as X509Certificate // read while the connection stands: afterwards it is given back
                if (c.responseCode != 200) return null
                val der = c.inputStream.use { it.readBytes() }
                // It has to be what signed the certificate that was just shown, or it is of no use and says nothing.
                val authority = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
                shown.verify(authority.publicKey)
                return der
            } catch (e: IOException) {
                throw Unreachable("the machine with the page was not reached: " + (e.message ?: e.javaClass.simpleName), e)
            } catch (e: java.security.GeneralSecurityException) {
                throw Unreachable("what that machine shows does not belong together", e)
            }
        }

        /** Builds a transport for one [Endpoint], trusting either its pinned house authority or system CAs. */
        fun forEndpoint(endpoint: Endpoint, connectTimeoutMs: Int = 5_000): HttpsTransport =
            HttpsTransport(endpoint.base, endpoint.authorityBase64?.let { authority(Bytes.fromBase64(it)) }, connectTimeoutMs)

        /** What a certificate is known by: its SHA-256, in groups, for somebody to compare. */
        fun print(der: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256").digest(der).joinToString(":") { "%02x".format(it) }
    }
}
