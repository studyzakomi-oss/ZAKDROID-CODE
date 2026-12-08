package tech.zakomi.zakdroid.remote.net

import tech.zakomi.zakdroid.remote.pairing.Fingerprints
import tech.zakomi.zakdroid.remote.protocol.Auth
import tech.zakomi.zakdroid.remote.protocol.AuthMethod
import tech.zakomi.zakdroid.remote.protocol.ErrorCode
import tech.zakomi.zakdroid.remote.protocol.Exit
import tech.zakomi.zakdroid.remote.protocol.Frame
import tech.zakomi.zakdroid.remote.protocol.FrameType
import tech.zakomi.zakdroid.remote.protocol.Hello
import tech.zakomi.zakdroid.remote.protocol.Limits
import tech.zakomi.zakdroid.remote.protocol.Messages
import tech.zakomi.zakdroid.remote.protocol.ProtocolException
import tech.zakomi.zakdroid.remote.protocol.RunStarted
import tech.zakomi.zakdroid.remote.protocol.SwapAnswer
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executor
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** What the Developer shows and does. All calls arrive on the endpoint's callback executor. */
interface CoderListener {
    fun onCompareWords(words: List<String>) {}
    fun onPaired(runner: TrustedPeer) {}
    /** The Runner's terminal size; the program's terminal follows it. */
    fun onResize(columns: Int, rows: Int) {}
    /** Keys typed on the Runner, for the program's stdin. */
    fun onInput(data: ByteArray) {}
    /** The Runner asks to swap roles; answer with [CoderEndpoint.answerSwap]. */
    fun onSwapRequested() {}
    /**
     * Both agreed to swap: start listening as the Runner, then call [CoderEndpoint.sendSwapReady]
     * with the port. [runner] (authenticated by this connection) becomes the Developer.
     */
    fun onSwapAgreed(runner: TrustedPeer) {}
    fun onSwapRefused(answer: SwapAnswer) {}
    fun onClosed(reason: CloseReason) {}
}

/** How the Developer proves it may connect. */
sealed interface Credential {
    /** From the QR code: the Runner's certificate is pinned, the token is single-use. */
    class Token(val token: ByteArray, val fingerprint: ByteArray) : Credential
    /** Typed by hand: any certificate is accepted, then both users compare words. */
    class Code(val code: String) : Credential
    /** A Runner paired before: its certificate is pinned. */
    class Trusted(val fingerprint: ByteArray) : Credential
}

/** The Developer side: connects to one Runner and mirrors the Run session to it. */
class CoderEndpoint(
    private val identity: PeerIdentity,
    local: Hello,
    private val trust: TrustStore,
    private val listener: CoderListener,
    callbacks: Executor,
    timeouts: Timeouts = Timeouts(),
    clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val inputLimiter: RateLimiter = RateLimiter(),
) : Link(local, callbacks, timeouts, clock) {

    private enum class Stage { HELLO, AUTH_OK, SAS_COMMIT, SAS_REVEAL, CONFIRM, PAIRED }

    private var stage = Stage.HELLO
    private var credential: Credential? = null
    private var host = ""
    private var port = 0
    private var runnerHello: Hello? = null
    private var runnerFingerprint = ByteArray(0)
    private var commit = ByteArray(0)
    private var coderNonce = ByteArray(0)
    private var localConfirmed = false
    private var remoteConfirmed = false
    private var connecting = false

    /** Connects in the background; the result arrives as [CoderListener.onPaired] or [CoderListener.onClosed]. */
    fun connect(host: String, port: Int, credential: Credential) {
        synchronized(lock) {
            if (connecting || connection != null) return
            connecting = true
        }
        Thread({ open(host, port, credential) }, "zd-remote-connect").apply { isDaemon = true }.start()
    }

    private fun open(host: String, port: Int, credential: Credential) {
        val pins = when (credential) {
            is Credential.Token -> setOf(Fingerprints.hex(credential.fingerprint))
            is Credential.Trusted -> setOf(Fingerprints.hex(credential.fingerprint))
            is Credential.Code -> null
        }
        val socket = try {
            val context = Tls.context(identity, PinningTrustManager(pins))
            (context.socketFactory.createSocket() as SSLSocket).apply {
                Tls.configure(this)
                connect(InetSocketAddress(host, port), timeouts.connectMs)
                soTimeout = timeouts.connectMs
                tcpNoDelay = true
                startHandshake()
                soTimeout = 0
            }
        } catch (e: Exception) {
            synchronized(lock) { connecting = false }
            val reason = when (e) {
                is SSLException -> CloseReason.Untrusted
                is ConnectException, is NoRouteToHostException, is SocketTimeoutException, is UnknownHostException -> CloseReason.NotFound
                else -> CloseReason.NotFound
            }
            callbacks.execute { listener.onClosed(reason) }
            return
        }
        synchronized(lock) {
            connecting = false
            this.credential = credential
            this.host = host
            this.port = port
            stage = Stage.HELLO
            runnerHello = null
            localConfirmed = false
            remoteConfirmed = false
            runnerFingerprint = Tls.peerFingerprint(socket)
            lateinit var c: FrameConnection
            c = FrameConnection(socket, "coder", onFrame = ::handle, onClosed = { cause -> connectionClosed(c, cause) })
            attach(c)
            c.send(Messages.hello(local))
            c.send(Messages.auth(authOf(credential)))
            c.start()
        }
    }

    private fun authOf(credential: Credential) = when (credential) {
        is Credential.Token -> Auth(AuthMethod.TOKEN, credential.token)
        is Credential.Code -> Auth(AuthMethod.CODE, credential.code.toByteArray(Charsets.US_ASCII))
        is Credential.Trusted -> Auth(AuthMethod.TRUSTED, ByteArray(0))
    }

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

    fun sendRunStarted(title: String) = sendPaired { Messages.runStarted(RunStarted(title)) }

    fun sendOutput(data: ByteArray, offset: Int = 0, count: Int = data.size - offset) {
        synchronized(lock) {
            if (!paired) return
            activity()
            var at = offset
            val end = offset + count
            while (at < end) {
                val n = minOf(Limits.MAX_OUTPUT_CHUNK, end - at)
                connection?.send(Messages.data(FrameType.OUTPUT, data, at, n))
                at += n
            }
        }
    }

    /** After an agreed swap: this device now listens as the Runner on [port]; the peer connects to it. */
    fun sendSwapReady(port: Int) {
        synchronized(lock) {
            if (!paired || !swapAgreed) return
            connection?.send(Messages.swapReady(port))
        }
    }

    fun sendExit(code: Int, millis: Long) = sendPaired { Messages.exit(Exit(code, millis.coerceAtLeast(0))) }

    private inline fun sendPaired(frame: () -> Frame) {
        synchronized(lock) {
            if (!paired) return
            activity()
            connection?.send(frame())
        }
    }

    override fun onHandshakeFrame(frame: Frame) {
        when (stage) {
            Stage.HELLO -> {
                val hello = Messages.parseHello(frame)
                runnerHello = hello
                if (checkVersion(hello)) stage = Stage.AUTH_OK
            }
            Stage.AUTH_OK -> {
                if (frame.type != FrameType.AUTH_OK || frame.payload.isNotEmpty()) unexpected(frame)
                if (credential is Credential.Code) stage = Stage.SAS_COMMIT else pairedNow()
            }
            Stage.SAS_COMMIT -> {
                commit = Messages.parseFixed32(frame, FrameType.SAS_COMMIT)
                coderNonce = ByteArray(32).also(random::nextBytes)
                connection?.send(Messages.fixed32(FrameType.SAS_NONCE, coderNonce))
                stage = Stage.SAS_REVEAL
            }
            Stage.SAS_REVEAL -> {
                val runnerNonce = Messages.parseFixed32(frame, FrameType.SAS_NONCE)
                if (!MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(runnerNonce), commit)) {
                    throw ProtocolException("runner nonce does not match its commitment")
                }
                stage = Stage.CONFIRM
                val words = Fingerprints.sasWords(runnerFingerprint, identity.fingerprint, runnerNonce, coderNonce)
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

    private fun pairedNow() {
        stage = Stage.PAIRED
        paired = true
        activity()
        val peer = TrustedPeer(Fingerprints.hex(runnerFingerprint), runnerHello?.deviceName.orEmpty(), host, port)
        trust.remember(peer)
        callbacks.execute { listener.onPaired(peer) }
    }

    override fun onPairedFrame(frame: Frame) {
        when (frame.type) {
            FrameType.RESIZE -> {
                val r = Messages.parseResize(frame)
                activity()
                callbacks.execute { listener.onResize(r.columns, r.rows) }
            }
            FrameType.INPUT -> {
                if (frame.payload.isEmpty()) return
                activity()
                // A flood of input is dropped rather than queued.
                if (!inputLimiter.tryAcquire(frame.payload.size)) return
                val bytes = frame.payload
                callbacks.execute { listener.onInput(bytes) }
            }
            else -> unexpected(frame)
        }
    }

    override fun deliverSwapRequested() = listener.onSwapRequested()

    override fun deliverSwapAgreed() {
        val peer = synchronized(lock) { TrustedPeer(Fingerprints.hex(runnerFingerprint), runnerHello?.deviceName.orEmpty(), host, port) }
        listener.onSwapAgreed(peer)
    }

    override fun deliverSwapRefused(answer: SwapAnswer) = listener.onSwapRefused(answer)

    override fun deliverClosed(reason: CloseReason) {
        synchronized(lock) { stage = Stage.HELLO }
        listener.onClosed(reason)
    }
}
