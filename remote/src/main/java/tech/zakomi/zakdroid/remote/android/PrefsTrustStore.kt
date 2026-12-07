package tech.zakomi.zakdroid.remote.android

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tech.zakomi.zakdroid.remote.net.TrustStore
import tech.zakomi.zakdroid.remote.net.TrustedPeer

/**
 * Paired devices, in private app preferences: only certificate fingerprints, names and the
 * last address; no secret. Removing a device means it must pair again with a QR code or code.
 */
class PrefsTrustStore(context: Context, file: String) : TrustStore {
    private val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
    private val _peers = MutableStateFlow(load())
    val peers: StateFlow<List<TrustedPeer>> = _peers.asStateFlow()

    override fun find(fingerprintHex: String): TrustedPeer? = _peers.value.firstOrNull { it.fingerprintHex == fingerprintHex }

    @Synchronized
    override fun remember(peer: TrustedPeer) {
        prefs.edit { putString(peer.fingerprintHex, listOf(peer.name, peer.host, peer.port.toString()).joinToString(SEPARATOR)) }
        _peers.value = load()
    }

    @Synchronized
    fun forget(fingerprintHex: String) {
        prefs.edit { remove(fingerprintHex) }
        _peers.value = load()
    }

    private fun load(): List<TrustedPeer> = prefs.all.mapNotNull { (fingerprint, value) ->
        val parts = (value as? String)?.split(SEPARATOR) ?: return@mapNotNull null
        if (parts.size != 3 || fingerprint.length != 64) return@mapNotNull null
        TrustedPeer(fingerprint, parts[0], parts[1], parts[2].toIntOrNull() ?: 0)
    }.sortedBy { it.name.lowercase() }

    private companion object {
        const val SEPARATOR = "\u001f"
    }
}
