package tech.zakomi.zakdroid.remote.net

/** A device paired before. [host]/[port] are where a Runner was last seen (empty on the Runner side). */
data class TrustedPeer(
    val fingerprintHex: String,
    val name: String,
    val host: String = "",
    val port: Int = 0,
)

/** Devices this device has paired with. Android stores them in private preferences. */
interface TrustStore {
    fun find(fingerprintHex: String): TrustedPeer?
    fun remember(peer: TrustedPeer)
}

class MemoryTrustStore : TrustStore {
    private val peers = LinkedHashMap<String, TrustedPeer>()

    @Synchronized override fun find(fingerprintHex: String) = peers[fingerprintHex]

    @Synchronized override fun remember(peer: TrustedPeer) {
        peers[peer.fingerprintHex] = peer
    }
}
