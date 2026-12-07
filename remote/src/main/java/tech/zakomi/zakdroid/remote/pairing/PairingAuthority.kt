package tech.zakomi.zakdroid.remote.pairing

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The Runner's one-time pairing secrets: a 128-bit token (inside the QR code) and an
 * 8-character code (typed by hand). Both are single-use and expire after [lifetimeMs].
 * After [maxWrongAttempts] wrong secrets in a row, new ones are issued, so an attacker on
 * the same Wi-Fi gets at most 3 guesses per code (~40 bits each).
 *
 * Thread-safe. [clock] and [random] are injectable for tests.
 */
class PairingAuthority(
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val lifetimeMs: Long = LIFETIME_MS,
    private val maxWrongAttempts: Int = MAX_WRONG_ATTEMPTS,
    /** Called (on the caller's thread) whenever new secrets were issued, e.g. to redraw the QR code. */
    var onRenewed: (Credentials) -> Unit = {},
) {
    class Credentials(val token: ByteArray, val code: String, val expiresAt: Long) {
        val tokenHex: String get() = token.joinToString("") { "%02x".format(it) }
    }

    enum class Result { OK, WRONG, WRONG_RENEWED, EXPIRED, USED }

    private val lock = Any()
    private var current: Credentials = issue()
    private var wrongAttempts = 0
    /** SHA-256 of consumed secrets, so a replayed one is reported as USED. */
    private val consumed = HashSet<String>()

    /** The secrets to show now; renewed first if they have expired. */
    fun credentials(): Credentials = synchronized(lock) {
        if (clock() >= current.expiresAt) renew()
        current
    }

    fun verifyToken(token: ByteArray): Result = verify(token) { it.token }

    fun verifyCode(code: String): Result = verify(normalizeCode(code).toByteArray(Charsets.US_ASCII)) { it.code.toByteArray(Charsets.US_ASCII) }

    /** Issues new secrets now (e.g. when the Runner screen opens again). */
    fun renewNow() = synchronized(lock) { renew() }

    private fun verify(secret: ByteArray, expectedOf: (Credentials) -> ByteArray): Result = synchronized(lock) {
        val hash = sha256Hex(secret)
        if (hash in consumed) return Result.USED
        if (clock() >= current.expiresAt) {
            renew()
            return Result.EXPIRED
        }
        if (MessageDigest.isEqual(secret, expectedOf(current))) {
            consumed += sha256Hex(current.token)
            consumed += sha256Hex(current.code.toByteArray(Charsets.US_ASCII))
            renew()
            return Result.OK
        }
        wrongAttempts++
        if (wrongAttempts >= maxWrongAttempts) {
            renew()
            return Result.WRONG_RENEWED
        }
        Result.WRONG
    }

    private fun renew() {
        current = issue()
        wrongAttempts = 0
        onRenewed(current)
    }

    private fun issue(): Credentials {
        val token = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        val code = CharArray(CODE_LENGTH) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.concatToString()
        return Credentials(token, code, clock() + lifetimeMs)
    }

    companion object {
        const val LIFETIME_MS = 2 * 60 * 1000L
        const val MAX_WRONG_ATTEMPTS = 3
        const val TOKEN_BYTES = 16
        const val CODE_LENGTH = 8

        /** 31 symbols without look-alikes (no 0/O, 1/I/L): about 39.6 bits per 8-character code. */
        const val CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

        /** Upper-cases and drops spaces and dashes, so "ab3k-7mqz" matches "AB3K7MQZ". */
        fun normalizeCode(code: String): String = code.uppercase().filter { it != ' ' && it != '-' }

        private fun sha256Hex(bytes: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
