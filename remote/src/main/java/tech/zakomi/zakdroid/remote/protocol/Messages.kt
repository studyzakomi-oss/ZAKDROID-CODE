package tech.zakomi.zakdroid.remote.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException

/** Typed payloads. Every decoder rejects trailing bytes and out-of-range values. */
data class Hello(val protocolVersion: Int, val appVersionCode: Int, val deviceName: String)
data class Auth(val method: AuthMethod, val secret: ByteArray) {
    override fun equals(other: Any?) = other is Auth && other.method == method && other.secret.contentEquals(secret)
    override fun hashCode() = method.hashCode() * 31 + secret.contentHashCode()
}
data class Resize(val columns: Int, val rows: Int)
data class RunStarted(val title: String)
data class Exit(val code: Int, val millis: Long)
data class ErrorInfo(val code: ErrorCode, val a: Int = 0, val b: Int = 0)

enum class AuthMethod(val code: Int) {
    /** The one-time token from the Runner's QR code. */
    TOKEN(1),
    /** The 8-character code typed by hand; followed by the fingerprint-words check. */
    CODE(2),
    /** A Developer whose certificate the Runner already trusts (paired before). */
    TRUSTED(3);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: throw ProtocolException("unknown auth method $code")
    }
}

enum class ErrorCode(val code: Int) {
    /** a = sender's appVersionCode, b = sender's protocolVersion. */
    VERSION(1),
    WRONG_SECRET(2),
    EXPIRED(3),
    BUSY(4),
    NOT_TRUSTED(5),
    DECLINED(6),
    PROTOCOL(7);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: PROTOCOL
    }
}

enum class ByeReason(val code: Int) {
    CLOSED(0), IDLE(1), LEFT_SCREEN(2),

    /** Roles were swapped: the other device connects again in the new direction. */
    SWAP(3);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: CLOSED
    }
}

/** Answer to "Swap roles?". */
enum class SwapAnswer(val code: Int) {
    DECLINED(0),
    ACCEPTED(1),

    /** The device that would become the Developer has no toolchain installed. */
    NO_TOOLCHAIN(2);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: throw ProtocolException("unknown swap answer $code")
    }
}

object Messages {
    fun hello(h: Hello) = frame(FrameType.HELLO) {
        writeShort(h.protocolVersion)
        writeInt(h.appVersionCode)
        writeString(h.deviceName, Limits.MAX_NAME_BYTES)
    }

    fun parseHello(f: Frame) = parse(f, FrameType.HELLO) {
        Hello(readUnsignedShort(), readInt(), readString(Limits.MAX_NAME_BYTES))
    }

    fun auth(a: Auth) = frame(FrameType.AUTH) {
        writeByte(a.method.code)
        writeBytes16(a.secret, Limits.MAX_SECRET_BYTES)
    }

    fun parseAuth(f: Frame) = parse(f, FrameType.AUTH) {
        Auth(AuthMethod.of(readUnsignedByte()), readBytes16(Limits.MAX_SECRET_BYTES))
    }

    fun resize(r: Resize) = frame(FrameType.RESIZE) {
        writeShort(r.columns)
        writeShort(r.rows)
    }

    fun parseResize(f: Frame) = parse(f, FrameType.RESIZE) {
        val r = Resize(readUnsignedShort(), readUnsignedShort())
        if (r.columns !in 1..Limits.MAX_TERMINAL_SIDE || r.rows !in 1..Limits.MAX_TERMINAL_SIDE) throw ProtocolException("bad size $r")
        r
    }

    fun runStarted(r: RunStarted) = frame(FrameType.RUN_STARTED) { writeString(r.title, Limits.MAX_TITLE_BYTES) }

    fun parseRunStarted(f: Frame) = parse(f, FrameType.RUN_STARTED) { RunStarted(readString(Limits.MAX_TITLE_BYTES)) }

    fun exit(e: Exit) = frame(FrameType.EXIT) {
        writeInt(e.code)
        writeLong(e.millis)
    }

    fun parseExit(f: Frame) = parse(f, FrameType.EXIT) {
        val e = Exit(readInt(), readLong())
        if (e.millis < 0) throw ProtocolException("negative duration")
        e
    }

    fun error(e: ErrorInfo) = frame(FrameType.ERROR) {
        writeByte(e.code.code)
        writeInt(e.a)
        writeInt(e.b)
    }

    fun parseError(f: Frame) = parse(f, FrameType.ERROR) { ErrorInfo(ErrorCode.of(readUnsignedByte()), readInt(), readInt()) }

    fun bye(reason: ByeReason) = Frame(FrameType.BYE, byteArrayOf(reason.code.toByte()))

    fun parseBye(f: Frame) = parse(f, FrameType.BYE) { ByeReason.of(readUnsignedByte()) }

    fun swapRequest() = Frame(FrameType.SWAP_REQUEST)

    fun parseSwapRequest(f: Frame) = parse(f, FrameType.SWAP_REQUEST) { }

    fun swapAnswer(answer: SwapAnswer) = Frame(FrameType.SWAP_ANSWER, byteArrayOf(answer.code.toByte()))

    fun parseSwapAnswer(f: Frame) = parse(f, FrameType.SWAP_ANSWER) { SwapAnswer.of(readUnsignedByte()) }

    fun swapReady(port: Int): Frame {
        require(port in 1..65535)
        return frame(FrameType.SWAP_READY) { writeShort(port) }
    }

    fun parseSwapReady(f: Frame) = parse(f, FrameType.SWAP_READY) {
        val port = readUnsignedShort()
        if (port == 0) throw ProtocolException("bad swap port")
        port
    }

    fun confirm(accepted: Boolean) = Frame(FrameType.CONFIRM, byteArrayOf(if (accepted) 1 else 0))

    fun parseConfirm(f: Frame) = parse(f, FrameType.CONFIRM) {
        when (readUnsignedByte()) {
            0 -> false
            1 -> true
            else -> throw ProtocolException("bad confirm value")
        }
    }

    fun fixed32(type: FrameType, bytes: ByteArray): Frame {
        require(bytes.size == 32)
        return Frame(type, bytes.copyOf())
    }

    fun parseFixed32(f: Frame, type: FrameType): ByteArray {
        if (f.type != type || f.payload.size != 32) throw ProtocolException("expected 32-byte $type")
        return f.payload.copyOf()
    }

    fun data(type: FrameType, bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset): Frame {
        require(type == FrameType.OUTPUT || type == FrameType.INPUT)
        return Frame(type, bytes.copyOfRange(offset, offset + count))
    }

    fun empty(type: FrameType) = Frame(type)

    // ---- helpers ----------------------------------------------------------------------------

    private inline fun frame(type: FrameType, body: DataOutputStream.() -> Unit): Frame {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use(body)
        return Frame(type, bytes.toByteArray())
    }

    private inline fun <T> parse(f: Frame, type: FrameType, body: DataInputStream.() -> T): T {
        if (f.type != type) throw ProtocolException("expected $type, got ${f.type}")
        val input = DataInputStream(ByteArrayInputStream(f.payload))
        val value = try {
            input.body()
        } catch (e: EOFException) {
            throw ProtocolException("$type payload truncated")
        }
        if (input.available() != 0) throw ProtocolException("$type payload has trailing bytes")
        return value
    }

    private fun DataOutputStream.writeString(value: String, maxBytes: Int) =
        writeBytes16(truncateUtf8(value, maxBytes), maxBytes)

    private fun DataInputStream.readString(maxBytes: Int): String {
        val bytes = readBytes16(maxBytes)
        val decoder = Charsets.UTF_8.newDecoder()
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw ProtocolException("invalid UTF-8")
        }
    }

    private fun DataOutputStream.writeBytes16(bytes: ByteArray, max: Int) {
        require(bytes.size <= max)
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readBytes16(max: Int): ByteArray {
        val size = readUnsignedShort()
        if (size > max) throw ProtocolException("field too long: $size")
        return ByteArray(size).also { readFully(it) }
    }

    /** UTF-8 bytes of [value], cut at a character boundary so that they fit in [maxBytes]. */
    fun truncateUtf8(value: String, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
            if (out.size() + bytes.size > maxBytes) break
            out.write(bytes)
            i += Character.charCount(cp)
        }
        return out.toByteArray()
    }
}
