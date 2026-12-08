package tech.zakomi.zakdroid.remote

import tech.zakomi.zakdroid.remote.net.PeerIdentity
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory

/**
 * Test-only TLS identity: an EC P-256 key pair and a minimal self-signed X.509 certificate,
 * built in memory for each test run. Nothing is written to disk; on devices the key lives in
 * the Android Keystore instead.
 */
object TestIdentity {
    fun create(name: String = "test"): PeerIdentity {
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val algorithm = seq(oid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02)))
        val subject = seq(set(seq(oid(byteArrayOf(0x55, 0x04, 0x03)), tlv(0x0C, name.toByteArray()))))
        val now = System.currentTimeMillis()
        val validity = seq(time(Date(now - 86_400_000L)), time(Date(now + 86_400_000L * 365)))
        val tbs = seq(
            tlv(0xA0, tlv(0x02, byteArrayOf(2))),
            tlv(0x02, BigInteger.valueOf(now).toByteArray()),
            algorithm,
            subject,
            validity,
            subject,
            keys.public.encoded,
        )
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(tbs)
            sign()
        }
        val der = seq(tbs, algorithm, tlv(0x03, byteArrayOf(0) + signature))
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("id", keys.private, CharArray(0), arrayOf(certificate))
        }
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        return PeerIdentity(factory.keyManagers, certificate)
    }

    private fun time(date: Date): ByteArray {
        val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(0x17, format.format(date).toByteArray())
    }

    private fun oid(body: ByteArray) = tlv(0x06, body)
    private fun seq(vararg parts: ByteArray) = tlv(0x30, *parts)
    private fun set(vararg parts: ByteArray) = tlv(0x31, *parts)

    private fun tlv(tag: Int, vararg parts: ByteArray): ByteArray {
        val body = ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(tag)
        when {
            body.size < 0x80 -> out.write(body.size)
            body.size < 0x100 -> { out.write(0x81); out.write(body.size) }
            else -> { out.write(0x82); out.write(body.size shr 8); out.write(body.size and 0xFF) }
        }
        out.write(body)
        return out.toByteArray()
    }
}
