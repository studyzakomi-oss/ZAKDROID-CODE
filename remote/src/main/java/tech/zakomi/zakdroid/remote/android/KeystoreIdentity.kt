package tech.zakomi.zakdroid.remote.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import tech.zakomi.zakdroid.remote.net.PeerIdentity
import tech.zakomi.zakdroid.remote.net.SingleKeyManager
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.security.auth.x500.X500Principal

/**
 * This device's Remote Control identity: an EC P-256 key pair created once in the Android
 * Keystore (the private key never leaves it) with a self-signed certificate. Peers pin the
 * certificate's SHA-256 fingerprint. Uninstalling the app deletes it; peers then pair again.
 */
object KeystoreIdentity {
    private const val ALIAS = "zakdroid-remote-identity"
    private const val PROVIDER = "AndroidKeyStore"

    @Volatile private var cached: PeerIdentity? = null

    /** Loads or creates the identity. Slow the first time (key generation): call off the main thread. */
    @Synchronized
    fun get(): PeerIdentity {
        cached?.let { return it }
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        if (!store.containsAlias(ALIAS)) generate()
        val entry = store.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
        val certificate = entry.certificate as X509Certificate
        return PeerIdentity(arrayOf(SingleKeyManager(entry.privateKey, arrayOf(certificate))), certificate).also { cached = it }
    }

    private fun generate() {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE)
            .setCertificateSubject(X500Principal("CN=zakdroid-code Remote Control"))
            .setCertificateSerialNumber(BigInteger.ONE)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).apply { initialize(spec) }.generateKeyPair()
    }
}
