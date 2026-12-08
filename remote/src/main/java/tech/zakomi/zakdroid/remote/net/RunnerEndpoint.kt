package tech.zakomi.zakdroid.remote.net

import tech.zakomi.zakdroid.remote.pairing.Fingerprints
import tech.zakomi.zakdroid.remote.pairing.PairingAuthority
import tech.zakomi.zakdroid.remote.protocol.AuthMethod
import tech.zakomi.zakdroid.remote.protocol.ErrorCode
import tech.zakomi.zakdroid.remote.protocol.ErrorInfo
import tech.zakomi.zakdroid.remote.protocol.Frame
import tech.zakomi.zakdroid.remote.protocol.FrameType
import tech.zakomi.zakdroid.remote.protocol.Hello
import tech.zakomi.zakdroid.remote.protocol.Limits
import tech.zakomi.zakdroid.remote.protocol.Messages
import tech.zakomi.zakdroid.remote.protocol.Resize
import tech.zakomi.zakdroid.remote.protocol.SwapAnswer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executor
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** What the Runner screen shows. All calls arrive on the endpoint's callback executor. */
interface RunnerListener {
    /** Manual pairing: show these words and ask the user whether the Developer shows the same. */
    fun onCompareWords(words: List<String>) {}
    fun onPaired(coderName: String) {}
    fun onRunStarted(title: String) {}
    fun onOutput(data: ByteArray) {}
    fun onExit(code: Int, millis: Long) {}
    /** The Developer asks to swap roles; answer with [RunnerEndpoint.answerSwap]. */
    fun onSwapRequested() {}
    /** Both agreed; the Developer is starting to listen as the Runner. */
    fun onSwapAgreed() {}
    fun onSwapRefused(answer: SwapAnswer) {}
    /**
     * The old Developer now listens as the Runner at [developer] (host, port; its certificate is
     * the one this connection authenticated). This connection is closed; connect to it as the Developer.
     */
    fun onSwapReady(developer: TrustedPeer) {}
    /** The connection ended; the Runner keeps listening for the next Developer. */
    fun onClosed(reason: CloseReason) {}
}

/**
 * The Runner side: listens on one TCP port (TLS 1.3, client certificate required), lets one
 * Developer in at a time after it proves it holds the QR token, the typed code (plus matching
 * words) or a certificate paired before, then shows the Run session's bytes and sends the
 * keyboard back.
 */
class RunnerEndpoint(
    private val identity: PeerIdentity,
    local: Hello,
    val authority: PairingAuthority,
    private val trust: TrustStore,
    private val listener: RunnerListener,
    callbacks: Executor,
    timeouts: Timeouts = Timeouts(),
    clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) : Link(local, callbacks, timeouts, clock) {

    private enum class Stage { HELLO, AUTH, SAS_NONCE, CONFIRM, PAIRED }

    private var server: SSLServerSocket? = null
    private var stage = Stage.HELLO
    private var peer: Hello? = null
    private var coderFingerprint = ByteArray(0)
    private var runnerNonce = ByteArray(0)
    private var localConfirmed = false
    private var remoteConfirmed = false
    private var size: Resize? = null

    val port: Int get() = server?.localPort ?: 0

    /** Starts listening; returns the port. Call [stop] when the Runner screen leaves the foreground. */
    fun start(bind: InetAddress? = null, port: Int = 0): Int {
        val context = Tls.context(identity, PinningTrustManager(pins = null))
        val socket = context.serverSocketFactory.createServerSocket() as SSLServerSocket
        Tls.configure(socket)
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(bind, port), 4)
        server = socket
        Thread({ acceptLoop(socket) }, "zd-remote-accept").apply { isDaemon = true }.start()
        return socket.localPort
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        disconnect(tech.zakomi.zakdroid.remote.protocol.ByeReason.LEFT_SCREEN)
    }

    /** The terminal on the Runner changed size; the Developer resizes the program's terminal. */
    fun sendResize(columns: Int, rows: Int) {
        val r = Resize(columns.coerceIn(1, Limits.MAX_TERMINAL_SIDE), rows.coerceIn(1, Limits.MAX_TERMINAL_SIDE))
        synchronized(lock) {
            if (size == r) return
            size = r
            if (paired) {
                activity()
                connection?.send(Messages.resize(r))
            }
        }
    }

    /** Keyboard input typed on the Runner. */
    fun sendInput(data: ByteArray) {
        synchronized(lock) {
            if (!paired) return
            activity()
            var offset = 0
            while (offset < data.size) {
                val count = minOf(Limits.MAX_INPUT_CHUNK, data.size - offset)
                connection?.send(Messages.data(FrameType.INPUT, data, offset, count))
                offset += count
            }
        }
    }

    /** The user's answer to "Do both screens show the same words?". */
    fun confirmWords(accepted: Boolean) {
        synchronized(lock) {
            if (stage != Stage.CONFIRM || localConfirmed) return
            if (!accepted) {
                fail(ErrorCode.DECLINED, CloseReason.Declined)
                return
            }
            localConfirmed = true
            connection?.send(Messages.confirm(true))
            if (remoteConfirmed) pairedNow()
        }
    }

    private fun acceptLoop(server: SSLServerSocket) {
        while (!server.isClosed) {
            val socket = try {
                server.accept() as SSLSocket
            } catch (e: Exception) {
                if (server.isClosed) return else continue
            }
            Thread({ admit(socket) }, "zd-remote-admit").apply { isDaemon = true }.start()
        }
    }

    private fun admit(socket: SSLSocket) {
        try {
            socket.soTimeout = 0
            socket.tcpNoDelay = true
            socket.startHandshake()
        } catch (e: Exception) {
            runCatching { socket.close() }
            return
        }
        synchronized(lock) {
            if (connection != null) {
                // One Developer at a time: tell this one and close it.
                val busy = FrameConnection(socket, "busy", onFrame = {}, onClosed = {})
                busy.start()
                busy.sendAndClose(Messages.error(ErrorInfo(ErrorCode.BUSY)))
                return
            }
            stage = Stage.HELLO
            peer = null
            localConfirmed = false
            remoteConfirmed = false
            coderFingerprint = Tls.peerFingerprint(socket)
            lateinit var c: FrameConnection
            c = FrameConnection(socket, "runner", onFrame = ::handle, onClosed = { cause -> connectionClosed(c, cause) })
            attach(c)
            c.send(Messages.hello(local))
            c.start()
        }
    }

    override fun onHandshakeFrame(frame: Frame) {
        when (stage) {
            Stage.HELLO -> {
                val hello = Messages.parseHello(frame)
                peer = hello
                if (checkVersion(hello)) stage = Stage.AUTH
            }
            Stage.AUTH -> authenticate(frame)
            Stage.SAS_NONCE -> {
                val coderNonce = Messages.parseFixed32(frame, FrameType.SAS_NONCE)
                connection?.send(Messages.fixed32(FrameType.SAS_NONCE, runnerNonce))
                stage = Stage.CONFIRM
                val words = Fingerprints.sasWords(identity.fingerprint, coderFingerprint, runnerNonce, coderNonce)
                callbacks.execute { listener.onCompareWords(words) }
            }
            Stage.CONFIRM -> {
                if (!Messages.parseConfirm(frame)) {
                    finish(CloseReason.Declined, sendFirst = null)
                    return
                }
                if (remoteConfirmed) unexpected(frame)
                remoteConfirmed = true
                if (localConfirmed) pairedNow()
            }
            Stage.PAIRED -> unexpected(frame)
        }
    }

    private fun authenticate(frame: Frame) {
        val auth = Messages.parseAuth(frame)
        when (auth.method) {
            AuthMethod.TOKEN -> when (authority.verifyToken(auth.secret)) {
                PairingAuthority.Result.OK -> {
                    connection?.send(Messages.empty(FrameType.AUTH_OK))
                    pairedNow()
                }
                PairingAuthority.Result.EXPIRED, PairingAuthority.Result.USED -> fail(ErrorCode.EXPIRED, CloseReason.Expired)
                else -> fail(ErrorCode.WRONG_SECRET, CloseReason.WrongCode)
            }
            AuthMethod.CODE -> when (authority.verifyCode(String(auth.secret, Charsets.US_ASCII))) {
                PairingAuthority.Result.OK -> {
                    runnerNonce = ByteArray(32).also(random::nextBytes)
                    connection?.send(Messages.empty(FrameType.AUTH_OK))
                    connection?.send(Messages.fixed32(FrameType.SAS_COMMIT, MessageDigest.getInstance("SHA-256").digest(runnerNonce)))
                    stage = Stage.SAS_NONCE
                }
                PairingAuthority.Result.EXPIRED, PairingAuthority.Result.USED -> fail(ErrorCode.EXPIRED, CloseReason.Expired)
                else -> fail(ErrorCode.WRONG_SECRET, CloseReason.WrongCode)
            }
            AuthMethod.TRUSTED -> if (trust.find(Fingerprints.hex(coderFingerprint)) != null) {
                connection?.send(Messages.empty(FrameType.AUTH_OK))
                pairedNow()
            } else {
                fail(ErrorCode.NOT_TRUSTED, CloseReason.NotTrusted)
            }
        }
    }

    private fun pairedNow() {
        stage = Stage.PAIRED
        paired = true
        activity()
        val name = peer?.deviceName.orEmpty()
        trust.remember(TrustedPeer(Fingerprints.hex(coderFingerprint), name))
        size?.let { connection?.send(Messages.resize(it)) }
        callbacks.execute { listener.onPaired(name) }
    }

    override fun onPairedFrame(frame: Frame) {
        when (frame.type) {
            FrameType.RUN_STARTED -> {
                val started = Messages.parseRunStarted(frame)
                activity()
                callbacks.execute { listener.onRunStarted(started.title) }
            }
            FrameType.OUTPUT -> {
                activity()
                val bytes = frame.payload
                callbacks.execute { listener.onOutput(bytes) }
            }
            FrameType.EXIT -> {
                val exit = Messages.parseExit(frame)
                activity()
                callbacks.execute { listener.onExit(exit.code, exit.millis) }
            }
            FrameType.SWAP_READY -> {
                if (!swapAgreed) unexpected(frame)
                val port = Messages.parseSwapReady(frame)
                val host = connection?.remoteHost ?: throw tech.zakomi.zakdroid.remote.protocol.ProtocolException("no peer address")
                val developer = TrustedPeer(Fingerprints.hex(coderFingerprint), peer?.deviceName.orEmpty(), host, port)
                finish(CloseReason.Swapped, Messages.bye(tech.zakomi.zakdroid.remote.protocol.ByeReason.SWAP))
                callbacks.execute { listener.onSwapReady(developer) }
            }
            else -> unexpected(frame)
        }
    }

    override fun deliverSwapRequested() = listener.onSwapRequested()

    override fun deliverSwapAgreed() = listener.onSwapAgreed()

    override fun deliverSwapRefused(answer: SwapAnswer) = listener.onSwapRefused(answer)

    override fun deliverClosed(reason: CloseReason) {
        synchronized(lock) { stage = Stage.HELLO }
        listener.onClosed(reason)
    }
}
