package tech.zakomi.zakdroid.remote.pairing

import java.security.MessageDigest
import java.security.cert.Certificate

/** SHA-256 certificate fingerprints and the short words both screens show in manual pairing. */
object Fingerprints {
    fun of(certificate: Certificate): ByteArray = sha256(certificate.encoded)

    fun hex(fingerprint: ByteArray): String = fingerprint.joinToString("") { "%02x".format(it) }

    fun parseHex(hex: String): ByteArray? {
        if (hex.length != 64 || hex.any { it !in "0123456789abcdefABCDEF" }) return null
        return ByteArray(32) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }

    /** "AB12 CD34 …" for display (first 8 bytes). */
    fun short(fingerprint: ByteArray): String =
        fingerprint.take(8).chunked(2).joinToString(" ") { pair -> pair.joinToString("") { "%02X".format(it) } }

    /**
     * Short authentication string for manual pairing (commit-then-reveal, as in ZRTP/Bluetooth
     * numeric comparison): both nonces are fixed before either side can see the other's, so a
     * man in the middle matches the two screens only by luck (1 in 2^30 per attempt).
     */
    fun sasWords(runnerFingerprint: ByteArray, coderFingerprint: ByteArray, runnerNonce: ByteArray, coderNonce: ByteArray): List<String> {
        val digest = MessageDigest.getInstance("SHA-256").run {
            update("zakdroid-sas-v1".toByteArray(Charsets.US_ASCII))
            update(runnerFingerprint)
            update(coderFingerprint)
            update(runnerNonce)
            update(coderNonce)
            digest()
        }
        // 5 words x 6 bits = 30 bits.
        var bits = 0L
        for (i in 0 until 4) bits = (bits shl 8) or (digest[i].toLong() and 0xFF)
        return (0 until SAS_WORD_COUNT).map { i -> WORDS[((bits ushr (26 - 6 * i)) and 0x3F).toInt()] }
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    const val SAS_WORD_COUNT = 5

    /** 64 short, distinct English words (easy to read aloud and compare). */
    val WORDS = listOf(
        "apple", "arrow", "badge", "baker", "beach", "bison", "blade", "bloom",
        "brick", "cabin", "camel", "candy", "cedar", "chalk", "chess", "cloud",
        "coral", "crane", "delta", "eagle", "ember", "fable", "flame", "frost",
        "giant", "grape", "harbor", "honey", "igloo", "ivory", "jelly", "jewel",
        "kayak", "koala", "lemon", "lilac", "lotus", "mango", "maple", "melon",
        "nectar", "noble", "ocean", "olive", "orbit", "panda", "pearl", "piano",
        "quartz", "quill", "radar", "raven", "robin", "salad", "solar", "tiger",
        "topaz", "tulip", "umbra", "velvet", "violet", "walnut", "yacht", "zebra",
    )
}
