package tech.zakomi.zakdroid.remote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import tech.zakomi.zakdroid.remote.pairing.Fingerprints
import tech.zakomi.zakdroid.remote.pairing.PairingUri
import tech.zakomi.zakdroid.remote.protocol.Auth
import tech.zakomi.zakdroid.remote.protocol.AuthMethod
import tech.zakomi.zakdroid.remote.protocol.ErrorCode
import tech.zakomi.zakdroid.remote.protocol.ErrorInfo
import tech.zakomi.zakdroid.remote.protocol.Exit
import tech.zakomi.zakdroid.remote.protocol.Frame
import tech.zakomi.zakdroid.remote.protocol.FrameCodec
import tech.zakomi.zakdroid.remote.protocol.FrameType
import tech.zakomi.zakdroid.remote.protocol.Hello
import tech.zakomi.zakdroid.remote.protocol.Limits
import tech.zakomi.zakdroid.remote.protocol.Messages
import tech.zakomi.zakdroid.remote.protocol.ProtocolException
import tech.zakomi.zakdroid.remote.protocol.Resize
import tech.zakomi.zakdroid.remote.protocol.RunStarted
import tech.zakomi.zakdroid.remote.protocol.ByeReason
import tech.zakomi.zakdroid.remote.protocol.SwapAnswer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class ProtocolTest {
    private fun roundTrip(frame: Frame): Frame =
        FrameCodec.read(DataInputStream(ByteArrayInputStream(FrameCodec.encode(frame))))

    @Test
    fun messagesSurviveEncodeAndDecode() {
        val hello = Hello(Limits.PROTOCOL_VERSION, 42, "Tablet ü 📱")
        assertEquals(hello, Messages.parseHello(roundTrip(Messages.hello(hello))))
        val auth = Auth(AuthMethod.TOKEN, ByteArray(16) { it.toByte() })
        assertEquals(auth, Messages.parseAuth(roundTrip(Messages.auth(auth))))
        assertEquals(Resize(80, 24), Messages.parseResize(roundTrip(Messages.resize(Resize(80, 24)))))
        assertEquals(RunStarted("main.c"), Messages.parseRunStarted(roundTrip(Messages.runStarted(RunStarted("main.c")))))
        assertEquals(Exit(-1, 1234), Messages.parseExit(roundTrip(Messages.exit(Exit(-1, 1234)))))
        assertEquals(ErrorInfo(ErrorCode.VERSION, 7, 1), Messages.parseError(roundTrip(Messages.error(ErrorInfo(ErrorCode.VERSION, 7, 1)))))
        assertEquals(true, Messages.parseConfirm(roundTrip(Messages.confirm(true))))
        val output = ByteArray(Limits.MAX_OUTPUT_CHUNK) { (it % 251).toByte() }
        assertArrayEquals(output, roundTrip(Messages.data(FrameType.OUTPUT, output)).payload)
    }

    @Test
    fun swapMessagesSurviveEncodeAndDecode() {
        Messages.parseSwapRequest(roundTrip(Messages.swapRequest()))
        SwapAnswer.entries.forEach { assertEquals(it, Messages.parseSwapAnswer(roundTrip(Messages.swapAnswer(it)))) }
        assertEquals(1, Messages.parseSwapReady(roundTrip(Messages.swapReady(1))))
        assertEquals(65535, Messages.parseSwapReady(roundTrip(Messages.swapReady(65535))))
        assertEquals(ByeReason.SWAP, Messages.parseBye(roundTrip(Messages.bye(ByeReason.SWAP))))
    }

    @Test
    fun malformedSwapMessagesAreRejected() {
        // SWAP_REQUEST carries nothing.
        assertThrows(ProtocolException::class.java) { Frame(FrameType.SWAP_REQUEST, byteArrayOf(0)) }
        // Unknown answer.
        assertThrows(ProtocolException::class.java) { Messages.parseSwapAnswer(Frame(FrameType.SWAP_ANSWER, byteArrayOf(9))) }
        assertThrows(ProtocolException::class.java) { Messages.parseSwapAnswer(Frame(FrameType.SWAP_ANSWER)) }
        // Port 0 and a truncated port.
        assertThrows(ProtocolException::class.java) { Messages.parseSwapReady(Frame(FrameType.SWAP_READY, byteArrayOf(0, 0))) }
        assertThrows(ProtocolException::class.java) { Messages.parseSwapReady(Frame(FrameType.SWAP_READY, byteArrayOf(1))) }
        assertThrows(IllegalArgumentException::class.java) { Messages.swapReady(0) }
        assertThrows(IllegalArgumentException::class.java) { Messages.swapReady(70000) }
        // Wrong type.
        assertThrows(ProtocolException::class.java) { Messages.parseSwapReady(Messages.swapRequest()) }
    }

    @Test
    fun swapNeedsTheNewProtocolVersion() {
        assertEquals(2, Limits.PROTOCOL_VERSION)
        assertEquals(30, FrameType.SWAP_REQUEST.code)
        assertEquals(31, FrameType.SWAP_ANSWER.code)
        assertEquals(32, FrameType.SWAP_READY.code)
    }

    @Test
    fun oversizedFrameIsRejectedBeforeAllocating() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(Int.MAX_VALUE)
            writeByte(FrameType.OUTPUT.code)
        }
        assertThrows(ProtocolException::class.java) { FrameCodec.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray()))) }
        // Within the global limit but too large for its type.
        val input = ByteArrayOutputStream()
        DataOutputStream(input).apply {
            writeInt(1 + Limits.MAX_INPUT_CHUNK + 1)
            writeByte(FrameType.INPUT.code)
        }
        assertThrows(ProtocolException::class.java) { FrameCodec.read(DataInputStream(ByteArrayInputStream(input.toByteArray()))) }
        assertThrows(ProtocolException::class.java) { Frame(FrameType.OUTPUT, ByteArray(Limits.MAX_OUTPUT_CHUNK + 1)) }
    }

    @Test
    fun malformedPayloadsAreRejected() {
        assertThrows(ProtocolException::class.java) { FrameCodec.read(DataInputStream(ByteArrayInputStream(byteArrayOf(0, 0, 0, 1, 99)))) }
        assertThrows(ProtocolException::class.java) { Messages.parseResize(Frame(FrameType.RESIZE, byteArrayOf(0, 80, 0, 24, 1))) }
        assertThrows(ProtocolException::class.java) { Messages.parseResize(Frame(FrameType.RESIZE, byteArrayOf(0, 0, 0, 24))) }
        assertThrows(ProtocolException::class.java) { Messages.parseHello(Frame(FrameType.HELLO, byteArrayOf(0, 1))) }
        assertThrows(ProtocolException::class.java) { Messages.parseHello(Messages.runStarted(RunStarted("x"))) }
        assertThrows(ProtocolException::class.java) { Messages.parseExit(Messages.exit(Exit(0, 0)).let { Frame(FrameType.EXIT, it.payload.copyOf(11)) }) }
    }

    @Test
    fun longNamesAreCutAtCharacterBoundaries() {
        val name = "é".repeat(100)
        val parsed = Messages.parseHello(Messages.hello(Hello(1, 1, name)))
        assertEquals("é".repeat(Limits.MAX_NAME_BYTES / 2), parsed.deviceName)
    }

    @Test
    fun pairingUriRoundTripsAndRejectsGarbage() {
        val uri = PairingUri("192.168.43.1", 47123, ByteArray(16) { 1 }, ByteArray(32) { 0xAB.toByte() }, 9)
        assertEquals(uri, PairingUri.parse(uri.encode()))
        assertNull(PairingUri.parse("https://example.com"))
        assertNull(PairingUri.parse(uri.encode().replace("192.168.43.1", "evil.example")))
        assertNull(PairingUri.parse(uri.encode().replace("p=47123", "p=70000")))
        assertNull(PairingUri.parse(uri.encode() + "&x=1"))
    }

    @Test
    fun sasWordsDependOnEveryInput() {
        val a = ByteArray(32) { 1 }
        val b = ByteArray(32) { 2 }
        val words = Fingerprints.sasWords(a, b, a, b)
        assertEquals(Fingerprints.SAS_WORD_COUNT, words.size)
        assertEquals(words, Fingerprints.sasWords(a, b, a, b))
        assert(words != Fingerprints.sasWords(b, a, a, b))
        assert(words != Fingerprints.sasWords(a, b, a, a))
    }
}
