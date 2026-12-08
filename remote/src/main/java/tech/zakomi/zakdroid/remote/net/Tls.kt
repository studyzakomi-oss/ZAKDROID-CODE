package tech.zakomi.zakdroid.remote.net

import android.annotation.SuppressLint
import tech.zakomi.zakdroid.remote.pairing.Fingerprints
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * This device's TLS identity: a key pair created once (Android Keystore on devices) and its
 * self-signed certificate. Peers recognise each other by the certificate's SHA-256 fingerprint.
 */
class PeerIdentity(val keyManagers: Array<KeyManager>, val certificate: X509Certificate) {
    val fingerprint: ByteArray = Fingerprints.of(certificate)
}

/** TLS 1.3 only, mutual authentication with self-signed certificates and fingerprint pinning. */
object Tls {
    const val PROTOCOL = "TLSv1.3"

    fun context(identity: PeerIdentity, trust: X509TrustManager): SSLContext =
        SSLContext.getInstance("TLS").apply { init(identity.keyManagers, arrayOf(trust), SecureRandom()) }

    fun configure(socket: SSLSocket) {
        socket.enabledProtocols = arrayOf(PROTOCOL)
    }

    fun configure(server: SSLServerSocket) {
        server.enabledProtocols = arrayOf(PROTOCOL)
        // Every Developer must present a certificate; the protocol then decides whether it is allowed.
        server.needClientAuth = true
    }

    /** The peer's certificate fingerprint of an established session. */
    fun peerFingerprint(socket: SSLSocket): ByteArray =
        Fingerprints.of(socket.session.peerCertificates.first())
}

/**
 * Deliberately custom: the peers use self-signed certificates, so there is no CA to ask.
 * Trust comes from the pinned fingerprint (QR code, paired before) or from the words both
 * users compare (manual pairing). See docs/REMOTE_CONTROL.md, "Threat model".
 *
 * Trusts a server certificate only if its fingerprint is in [pins]; with [pins] = null it
 * accepts any self-signed certificate (manual pairing, protected by the words check).
 */
@SuppressLint("CustomX509TrustManager")
class PinningTrustManager(private val pins: Set<String>?) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)

    private fun check(chain: Array<out X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        leaf.checkValidity()
        if (pins != null && Fingerprints.hex(Fingerprints.of(leaf)) !in pins) {
            throw CertificateException("certificate fingerprint is not the expected one")
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
