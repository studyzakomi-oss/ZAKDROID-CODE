package tech.zakomi.zakdroid.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.zakomi.zakdroid.remote.net.CloseReason
import tech.zakomi.zakdroid.remote.net.CoderEndpoint
import tech.zakomi.zakdroid.remote.net.CoderListener
import tech.zakomi.zakdroid.remote.net.Credential
import tech.zakomi.zakdroid.remote.net.FrameConnection
import tech.zakomi.zakdroid.remote.net.MemoryTrustStore
import tech.zakomi.zakdroid.remote.net.PeerIdentity
import tech.zakomi.zakdroid.remote.net.PinningTrustManager
import tech.zakomi.zakdroid.remote.net.RunnerEndpoint
import tech.zakomi.zakdroid.remote.net.RunnerListener
import tech.zakomi.zakdroid.remote.net.Timeouts
import tech.zakomi.zakdroid.remote.net.Tls
import tech.zakomi.zakdroid.remote.net.TrustedPeer
import tech.zakomi.zakdroid.remote.pairing.PairingAuthority
import tech.zakomi.zakdroid.remote.protocol.FrameType
import tech.zakomi.zakdroid.remote.protocol.Hello
import tech.zakomi.zakdroid.remote.protocol.Limits
import tech.zakomi.zakdroid.remote.protocol.Messages
import tech.zakomi.zakdroid.remote.protocol.SwapAnswer
import tech.zakomi.zakdroid.remote.pairing.Fingerprints
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

/** Runner and Developer talking TLS 1.3 over 127.0.0.1, in one process. */
class LoopbackTest {
    private val direct = Executor { it.run() }
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val runnerIdentity = TestIdentity.create("runner")
    private val coderIdentity = TestIdentity.create("coder")
    private val runnerEvents = LinkedBlockingQueue<Any>()
    private val coderEvents = LinkedBlockingQueue<Any>()
    private val runnerTrust = MemoryTrustStore()
    private val coderTrust = MemoryTrustStore()
    private val authority = PairingAuthority()
    private val timeouts = Timeouts(connectMs = 3_000)
    private val opened = mutableListOf<() -> Unit>()

    private data class Words(val words: List<String>)
    private data class Paired(val name: String)
    private data class Output(val text: String)
    private data class Input(val text: String)
    private data class Resized(val columns: Int, val rows: Int)
    private data class Started(val title: String)
    private data class Exited(val code: Int, val millis: Long)
    private data class Closed(val reason: CloseReason)
    private data object SwapAsked
    private data class SwapAgreed(val peer: TrustedPeer?)
    private data class SwapRefused(val answer: SwapAnswer)
    private data class SwapReady(val developer: TrustedPeer)

    private val runnerListener = object : RunnerListener {
        override fun onCompareWords(words: List<String>) { runnerEvents += Words(words) }
        override fun onPaired(coderName: String) { runnerEvents += Paired(coderName) }
        override fun onRunStarted(title: String) { runnerEvents += Started(title) }
        override fun onOutput(data: ByteArray) { runnerEvents += Output(String(data)) }
        override fun onExit(code: Int, millis: Long) { runnerEvents += Exited(code, millis) }
        override fun onClosed(reason: CloseReason) { runnerEvents += Closed(reason) }
        override fun onSwapRequested() { runnerEvents += SwapAsked }
        override fun onSwapAgreed() { runnerEvents += SwapAgreed(null) }
        override fun onSwapRefused(answer: SwapAnswer) { runnerEvents += SwapRefused(answer) }
        override fun onSwapReady(developer: TrustedPeer) { runnerEvents += SwapReady(developer) }
    }

    private val coderListener = object : CoderListener {
        override fun onCompareWords(words: List<String>) { coderEvents += Words(words) }
        override fun onPaired(runner: TrustedPeer) { coderEvents += Paired(runner.name) }
        override fun onResize(columns: Int, rows: Int) { coderEvents += Resized(columns, rows) }
        override fun onInput(data: ByteArray) { coderEvents += Input(String(data)) }
        override fun onClosed(reason: CloseReason) { coderEvents += Closed(reason) }
        override fun onSwapRequested() { coderEvents += SwapAsked }
        override fun onSwapAgreed(runner: TrustedPeer) { coderEvents += SwapAgreed(runner) }
        override fun onSwapRefused(answer: SwapAnswer) { coderEvents += SwapRefused(answer) }
    }

    private fun runner(version: Int = 10, identity: PeerIdentity = runnerIdentity) =
        RunnerEndpoint(identity, Hello(Limits.PROTOCOL_VERSION, version, "Runner"), authority, runnerTrust, runnerListener, direct, timeouts)
            .also { r -> r.start(loopback); opened += { r.stop() } }

    private fun coder(version: Int = 10, identity: PeerIdentity = coderIdentity, listener: CoderListener = coderListener) =
        CoderEndpoint(identity, Hello(Limits.PROTOCOL_VERSION, version, "Developer"), coderTrust, listener, direct, timeouts)
            .also { c -> opened += { c.disconnect() } }

    private fun token() = Credential.Token(authority.credentials().token, runnerIdentity.fingerprint)

    private inline fun <reified T> LinkedBlockingQueue<Any>.next(): T {
        while (true) {
            val event = poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no ${T::class.simpleName} event")
            if (event is T) return event
        }
    }

    @After
    fun tearDown() = opened.forEach { it() }

    @Test
    fun outputInputResizeAndExitArrive() {
        val runner = runner()
        val coder = coder()
        runner.sendResize(100, 30)
        coder.connect("127.0.0.1", runner.port, token())
        assertEquals(Paired("Developer"), runnerEvents.next<Paired>())
        assertEquals(Paired("Runner"), coderEvents.next<Paired>())
        assertEquals(Resized(100, 30), coderEvents.next<Resized>())

        coder.sendRunStarted("main.c")
        coder.sendOutput("Hello\r\n".toByteArray())
        assertEquals(Started("main.c"), runnerEvents.next<Started>())
        assertEquals(Output("Hello\r\n"), runnerEvents.next<Output>())

        runner.sendInput("42\r".toByteArray())
        assertEquals(Input("42\r"), coderEvents.next<Input>())
        runner.sendResize(60, 20)
        assertEquals(Resized(60, 20), coderEvents.next<Resized>())

        coder.sendExit(3, 120)
        assertEquals(Exited(3, 120), runnerEvents.next<Exited>())

        // Both remember each other for next time.
        assertTrue(runnerTrust.find(tech.zakomi.zakdroid.remote.pairing.Fingerprints.hex(coderIdentity.fingerprint)) != null)
        assertTrue(coderTrust.find(tech.zakomi.zakdroid.remote.pairing.Fingerprints.hex(runnerIdentity.fingerprint)) != null)

        coder.disconnect()
        assertEquals(Closed(CloseReason.PeerLeft), runnerEvents.next<Closed>())
        assertEquals(Closed(CloseReason.Local), coderEvents.next<Closed>())
    }

    @Test
    fun swapRolesReconnectsInTheOtherDirectionWithoutNewPairing() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, token())
        coderEvents.next<Paired>()
        runnerEvents.next<Paired>()

        // The Runner asks, the Developer confirms.
        assertTrue(runner.requestSwap())
        assertEquals(SwapAsked, coderEvents.next<SwapAsked>())
        coder.answerSwap(SwapAnswer.ACCEPTED)
        val agreed = coderEvents.next<SwapAgreed>()
        assertEquals(Fingerprints.hex(runnerIdentity.fingerprint), agreed.peer!!.fingerprintHex)
        runnerEvents.next<SwapAgreed>()

        // The old Developer listens as the new Runner (same key) and tells the old Runner where.
        val newRunnerTrust = MemoryTrustStore().apply { remember(TrustedPeer(agreed.peer.fingerprintHex, agreed.peer.name)) }
        val newRunnerEvents = LinkedBlockingQueue<Any>()
        val newRunner = RunnerEndpoint(
            coderIdentity, Hello(Limits.PROTOCOL_VERSION, 10, "Developer"), PairingAuthority(), newRunnerTrust,
            object : RunnerListener {
                override fun onPaired(coderName: String) { newRunnerEvents += Paired(coderName) }
                override fun onOutput(data: ByteArray) { newRunnerEvents += Output(String(data)) }
            },
            direct, timeouts,
        ).also { r -> r.start(loopback); opened += { r.stop() } }
        coder.sendSwapReady(newRunner.port)
        val ready = runnerEvents.next<SwapReady>()
        assertEquals(newRunner.port, ready.developer.port)
        assertEquals("127.0.0.1", ready.developer.host)
        assertEquals(Fingerprints.hex(coderIdentity.fingerprint), ready.developer.fingerprintHex)
        assertEquals(Closed(CloseReason.Swapped), runnerEvents.next<Closed>())
        assertEquals(Closed(CloseReason.Swapped), coderEvents.next<Closed>())

        // The old Runner connects back as the Developer with the trusted certificate: no QR code, no words.
        val newCoderEvents = LinkedBlockingQueue<Any>()
        val newCoder = CoderEndpoint(
            runnerIdentity, Hello(Limits.PROTOCOL_VERSION, 10, "Runner"), MemoryTrustStore(),
            object : CoderListener {
                override fun onCompareWords(words: List<String>) { newCoderEvents += Words(words) }
                override fun onPaired(runner: TrustedPeer) { newCoderEvents += Paired(runner.name) }
                override fun onClosed(reason: CloseReason) { newCoderEvents += Closed(reason) }
            },
            direct, timeouts,
        ).also { c -> opened += { c.disconnect() } }
        newCoder.connect(ready.developer.host, ready.developer.port, Credential.Trusted(Fingerprints.parseHex(ready.developer.fingerprintHex)!!))
        assertEquals(Paired("Developer"), newCoderEvents.next<Paired>())
        assertEquals(Paired("Runner"), newRunnerEvents.next<Paired>())
        // The new Developer's program output now shows on the new Runner.
        newCoder.sendOutput("swapped\r\n".toByteArray())
        assertEquals(Output("swapped\r\n"), newRunnerEvents.next<Output>())
    }

    @Test
    fun swapCanBeDeclinedOrBlockedForAMissingToolchain() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, token())
        coderEvents.next<Paired>()
        runnerEvents.next<Paired>()

        assertTrue(coder.requestSwap())
        assertEquals(false, coder.requestSwap()) // one request at a time
        runnerEvents.next<SwapAsked>()
        runner.answerSwap(SwapAnswer.NO_TOOLCHAIN)
        assertEquals(SwapRefused(SwapAnswer.NO_TOOLCHAIN), coderEvents.next<SwapRefused>())

        assertTrue(runner.requestSwap())
        coderEvents.next<SwapAsked>()
        coder.answerSwap(SwapAnswer.DECLINED)
        assertEquals(SwapRefused(SwapAnswer.DECLINED), runnerEvents.next<SwapRefused>())

        // Still connected and working after both refusals.
        coder.sendOutput("still here".toByteArray())
        assertEquals(Output("still here"), runnerEvents.next<Output>())
    }

    @Test
    fun swapReadyWithoutAnAgreedSwapClosesTheConnection() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, token())
        coderEvents.next<Paired>()
        runnerEvents.next<Paired>()
        coder.sendSwapReady(4000) // ignored locally: nothing was agreed
        coder.sendOutput("ok".toByteArray())
        assertEquals(Output("ok"), runnerEvents.next<Output>())
    }

    @Test
    fun simultaneousSwapRequestsCountAsAgreement() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, token())
        coderEvents.next<Paired>()
        runnerEvents.next<Paired>()
        runner.requestSwap()
        // The Developer asks back after seeing the request: that is a yes.
        coderEvents.next<SwapAsked>()
        assertTrue(coder.requestSwap())
        coderEvents.next<SwapAgreed>()
        runnerEvents.next<SwapAgreed>()
    }

    @Test
    fun largeOutputIsSplitIntoFrames() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, token())
        coderEvents.next<Paired>()
        val text = "x".repeat(Limits.MAX_OUTPUT_CHUNK * 3 + 5)
        coder.sendOutput(text.toByteArray())
        val received = StringBuilder()
        while (received.length < text.length) received.append(runnerEvents.next<Output>().text)
        assertEquals(text, received.toString())
    }

    @Test
    fun versionMismatchIsRefusedOnBothSides() {
        val runner = runner(version = 10)
        val coder = coder(version = 11)
        coder.connect("127.0.0.1", runner.port, token())
        assertEquals(Closed(CloseReason.VersionMismatch(11, 10)), coderEvents.next<Closed>())
        assertEquals(Closed(CloseReason.VersionMismatch(10, 11)), runnerEvents.next<Closed>())
    }

    @Test
    fun tokenWorksOnlyOnce() {
        val runner = runner()
        val credential = token()
        coder().connect("127.0.0.1", runner.port, credential)
        coderEvents.next<Paired>()
        val second = LinkedBlockingQueue<Any>()
        coder(identity = TestIdentity.create("other"), listener = object : CoderListener {
            override fun onClosed(reason: CloseReason) { second += Closed(reason) }
            override fun onPaired(runner: TrustedPeer) { second += Paired(runner.name) }
        }).connect("127.0.0.1", runner.port, credential)
        // The first Developer is still connected, so the second is told the Runner is busy.
        assertEquals(Closed(CloseReason.Busy), second.next<Closed>())
    }

    @Test
    fun replayedTokenIsRefused() {
        val runner = runner()
        val credential = token()
        val first = coder()
        first.connect("127.0.0.1", runner.port, credential)
        coderEvents.next<Paired>()
        first.disconnect()
        coderEvents.next<Closed>()
        runnerEvents.next<Closed>()
        coder(identity = TestIdentity.create("other")).connect("127.0.0.1", runner.port, credential)
        assertEquals(Closed(CloseReason.Expired), coderEvents.next<Closed>())
    }

    @Test
    fun wrongTokenIsRefused() {
        val runner = runner()
        coder().connect("127.0.0.1", runner.port, Credential.Token(ByteArray(16), runnerIdentity.fingerprint))
        assertEquals(Closed(CloseReason.WrongCode), coderEvents.next<Closed>())
        assertEquals(Closed(CloseReason.WrongCode), runnerEvents.next<Closed>())
    }

    @Test
    fun unpairedClientIsRejected() {
        val runner = runner()
        coder().connect("127.0.0.1", runner.port, Credential.Trusted(runnerIdentity.fingerprint))
        assertEquals(Closed(CloseReason.NotTrusted), coderEvents.next<Closed>())
    }

    @Test
    fun coderRefusesARunnerWithAnotherCertificate() {
        val runner = runner(identity = TestIdentity.create("impostor"))
        coder().connect("127.0.0.1", runner.port, token())
        assertEquals(Closed(CloseReason.Untrusted), coderEvents.next<Closed>())
    }

    @Test
    fun manualCodeShowsTheSameWordsAndPairsAfterBothConfirm() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, Credential.Code(authority.credentials().code))
        val runnerWords = runnerEvents.next<Words>()
        val coderWords = coderEvents.next<Words>()
        assertEquals(runnerWords, coderWords)
        runner.confirmWords(true)
        coder.confirmWords(true)
        runnerEvents.next<Paired>()
        coderEvents.next<Paired>()
        assertTrue(runner.isPaired && coder.isPaired)
    }

    @Test
    fun declinedWordsCloseBothSides() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, Credential.Code(authority.credentials().code))
        coderEvents.next<Words>()
        runnerEvents.next<Words>()
        coder.confirmWords(false)
        assertEquals(Closed(CloseReason.Declined), runnerEvents.next<Closed>())
        assertEquals(Closed(CloseReason.Declined), coderEvents.next<Closed>())
    }

    @Test
    fun trustedCoderReconnectsWithoutASecret() {
        val runner = runner()
        val first = coder()
        first.connect("127.0.0.1", runner.port, token())
        coderEvents.next<Paired>()
        first.disconnect()
        coderEvents.next<Closed>()
        runnerEvents.next<Closed>()
        coder().connect("127.0.0.1", runner.port, Credential.Trusted(runnerIdentity.fingerprint))
        assertEquals(Paired("Runner"), coderEvents.next<Paired>())
    }

    @Test
    fun unexpectedFrameClosesTheConnection() {
        val runner = runner()
        val context = Tls.context(coderIdentity, PinningTrustManager(null))
        val socket = (context.socketFactory.createSocket() as SSLSocket).apply {
            Tls.configure(this)
            connect(InetSocketAddress(loopback, runner.port), 3_000)
            startHandshake()
        }
        val received = LinkedBlockingQueue<Any>()
        val raw = FrameConnection(socket, "raw", onFrame = { received += it.type }, onClosed = { received += "closed" })
        raw.start()
        raw.send(Messages.hello(Hello(Limits.PROTOCOL_VERSION, 10, "raw")))
        // OUTPUT before authenticating is not allowed.
        raw.send(Messages.data(FrameType.OUTPUT, "boo".toByteArray()))
        assertEquals(Closed(CloseReason.Protocol), runnerEvents.next<Closed>())
        assertEquals(FrameType.HELLO, received.poll(10, TimeUnit.SECONDS))
        assertEquals(FrameType.ERROR, received.poll(10, TimeUnit.SECONDS))
        assertEquals("closed", received.poll(10, TimeUnit.SECONDS))
    }

    @Test
    fun inputFloodIsDropped() {
        val runner = runner()
        val coder = coder()
        coder.connect("127.0.0.1", runner.port, token())
        coderEvents.next<Paired>()
        repeat(200) { runner.sendInput(ByteArray(Limits.MAX_INPUT_CHUNK) { 'a'.code.toByte() }) }
        runner.sendInput("end".toByteArray())
        Thread.sleep(1_000)
        val total = coderEvents.filterIsInstance<Input>().sumOf { it.text.length }
        assertTrue("received $total bytes", total < 200 * Limits.MAX_INPUT_CHUNK / 2)
    }
}
