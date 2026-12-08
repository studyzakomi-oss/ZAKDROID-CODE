package tech.zakomi.zakdroid.remote.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

/**
 * Wire format of Remote Control (inside TLS 1.3):
 *
 *     u32 length   (big-endian; length of type + payload, 1 .. MAX_FRAME_LENGTH)
 *     u8  type     (FrameType.code)
 *     ... payload  (length - 1 bytes; each type has its own cap)
 *
 * Anything else (unknown type, oversized or empty frame, payload over the type's cap) is a
 * [ProtocolException] and closes the connection.
 */
enum class FrameType(val code: Int, val maxPayload: Int) {
    HELLO(1, 2 + 4 + 2 + Limits.MAX_NAME_BYTES),
    AUTH(2, 1 + 2 + Limits.MAX_SECRET_BYTES),
    AUTH_OK(3, 0),
    SAS_COMMIT(4, 32),
    SAS_NONCE(5, 32),
    CONFIRM(6, 1),
    RESIZE(10, 4),
    OUTPUT(11, Limits.MAX_OUTPUT_CHUNK),
    INPUT(12, Limits.MAX_INPUT_CHUNK),
    RUN_STARTED(13, 2 + Limits.MAX_TITLE_BYTES),
    EXIT(14, 4 + 8),
    PING(20, 0),
    PONG(21, 0),
    BYE(22, 1),
    ERROR(23, 1 + 4 + 4),

    /** Either side: "Swap roles?" Empty. */
    SWAP_REQUEST(30, 0),
    /** The answer to SWAP_REQUEST: one [tech.zakomi.zakdroid.remote.protocol.SwapAnswer] byte. */
    SWAP_ANSWER(31, 1),
    /** Developer → Runner after an accepted swap: u16 port where the Developer now listens as the Runner. */
    SWAP_READY(32, 2);

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun of(code: Int): FrameType = byCode[code] ?: throw ProtocolException("unknown frame type $code")
    }
}

object Limits {
    /** Bump when the wire format or the handshake changes; both devices must match. */
    const val PROTOCOL_VERSION = 2
    const val MAX_OUTPUT_CHUNK = 16 * 1024
    const val MAX_INPUT_CHUNK = 4 * 1024
    const val MAX_NAME_BYTES = 64
    const val MAX_SECRET_BYTES = 64
    const val MAX_TITLE_BYTES = 256
    const val MAX_TERMINAL_SIDE = 1000

    /** Largest legal frame (type byte + biggest payload). */
    val MAX_FRAME_LENGTH = 1 + FrameType.entries.maxOf { it.maxPayload }
}

class ProtocolException(message: String) : IOException(message)

class Frame(val type: FrameType, val payload: ByteArray = EMPTY) {
    init {
        if (payload.size > type.maxPayload) throw ProtocolException("$type payload too large: ${payload.size}")
    }

    override fun toString() = "Frame($type, ${payload.size} bytes)"

    companion object {
        val EMPTY = ByteArray(0)
    }
}

object FrameCodec {
    fun write(out: DataOutputStream, frame: Frame) {
        out.writeInt(1 + frame.payload.size)
        out.writeByte(frame.type.code)
        out.write(frame.payload)
    }

    fun encode(frame: Frame): ByteArray {
        val bytes = java.io.ByteArrayOutputStream(5 + frame.payload.size)
        DataOutputStream(bytes).use { write(it, frame) }
        return bytes.toByteArray()
    }

    /** Reads one frame; the length is checked before any payload is allocated. */
    fun read(input: DataInputStream): Frame {
        val length = try {
            input.readInt()
        } catch (e: EOFException) {
            throw e
        }
        if (length < 1 || length > Limits.MAX_FRAME_LENGTH) throw ProtocolException("bad frame length $length")
        val type = FrameType.of(input.readUnsignedByte())
        val payloadSize = length - 1
        if (payloadSize > type.maxPayload) throw ProtocolException("$type payload too large: $payloadSize")
        val payload = if (payloadSize == 0) Frame.EMPTY else ByteArray(payloadSize).also { input.readFully(it) }
        return Frame(type, payload)
    }
}
