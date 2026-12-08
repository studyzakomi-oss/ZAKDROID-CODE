package tech.zakomi.zakdroid.remote.pairing

import java.net.InetAddress

/**
 * Contents of the Runner's QR code:
 * `zakdroid-pair:1?h=<IPv4>&p=<port>&t=<32 hex token>&f=<64 hex SHA-256 of the Runner's certificate>&v=<appVersionCode>`.
 * The Developer pins `f` during TLS and sends `t` as its AUTH secret.
 */
data class PairingUri(
    val host: String,
    val port: Int,
    val token: ByteArray,
    val fingerprint: ByteArray,
    val appVersionCode: Int,
) {
    fun encode(): String =
        "$SCHEME:$VERSION?h=$host&p=$port&t=${Fingerprints.hex(token)}&f=${Fingerprints.hex(fingerprint)}&v=$appVersionCode"

    override fun equals(other: Any?) = other is PairingUri && other.encode() == encode()
    override fun hashCode() = encode().hashCode()

    companion object {
        const val SCHEME = "zakdroid-pair"
        const val VERSION = 1

        /** Strict parser: returns null for anything that is not exactly a valid pairing code. */
        fun parse(text: String): PairingUri? {
            if (text.length > 400) return null
            val prefix = "$SCHEME:$VERSION?"
            if (!text.startsWith(prefix)) return null
            val fields = text.removePrefix(prefix).split('&').map { it.split('=', limit = 2) }
            if (fields.any { it.size != 2 }) return null
            val map = fields.associate { it[0] to it[1] }
            if (map.size != fields.size || map.keys != setOf("h", "p", "t", "f", "v")) return null
            val host = map.getValue("h").takeIf(::isIpv4Literal) ?: return null
            val port = map.getValue("p").toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val token = map.getValue("t").takeIf { it.length == 32 }?.let { hex ->
                if (hex.any { it !in "0123456789abcdef" }) null else ByteArray(16) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
            } ?: return null
            val fingerprint = Fingerprints.parseHex(map.getValue("f"))?.takeIf { map.getValue("f").all { it !in "ABCDEF" } } ?: return null
            val version = map.getValue("v").toIntOrNull()?.takeIf { it > 0 } ?: return null
            return PairingUri(host, port, token, fingerprint, version)
        }

        /** Dotted-quad IPv4 only (no host names: the QR code must not make the Developer do DNS lookups). */
        fun isIpv4Literal(host: String): Boolean {
            val parts = host.split('.')
            return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() <= 255 && (p == "0" || !p.startsWith("0")) }
        }

        fun toAddress(host: String): InetAddress? = if (isIpv4Literal(host)) InetAddress.getByName(host) else null
    }
}
