package tech.zakomi.zakdroid.remote.net

import tech.zakomi.zakdroid.remote.protocol.ByeReason
import tech.zakomi.zakdroid.remote.protocol.ErrorCode
import tech.zakomi.zakdroid.remote.protocol.ErrorInfo
import tech.zakomi.zakdroid.remote.protocol.Frame
import tech.zakomi.zakdroid.remote.protocol.FrameType
import tech.zakomi.zakdroid.remote.protocol.Hello
import tech.zakomi.zakdroid.remote.protocol.Messages
import tech.zakomi.zakdroid.remote.protocol.ProtocolException
import tech.zakomi.zakdroid.remote.protocol.SwapAnswer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** Why a connection ended (or never started). Shown to the user on both devices where possible. */
sealed interface CloseReason {
    /** Different app or protocol versions; both devices show both versions. */
    data class VersionMismatch(val localVersion: Int, val remoteVersion: Int) : CloseReason
    data object WrongCode : CloseReason
    data object Expired : CloseReason
    data object Busy : CloseReason
    data object NotTrusted : CloseReason
    data object Declined : CloseReason
    /** TLS failed, e.g. the Runner's certificate is not the one in the QR code. */
    data object Untrusted : CloseReason
    data object NotFound : CloseReason
    data object ConnectionLost : CloseReason
    data object Idle : CloseReason
    data object PeerLeft : CloseReason
    /** Roles were swapped; a new connection in the other direction follows. */
    data object Swapped : CloseReason
    data object Protocol : CloseReason
    /** Closed on this device (Exit, Disconnect, left the screen). */
    data object Local : CloseReason
}

/** Timings, shortened in tests. */
data class Timeouts(
    val connectMs: Int = 5_000,
    /** From TCP connect to "paired", including the user comparing words. */
    val pairingMs: Long = 2 * 60_000L,
    val pingIntervalMs: Long = 15_000,
    /** No frame at all for this long: the connection is lost. */
    val silenceMs: Long = 45_000,
    /** No terminal activity (output, input, run start/end, resize) for this long: close. */
    val idleMs: Long = 10 * 60_000L,
)

/**
 * Token bucket for INPUT frames: a person typing or pasting stays far below it, a flood does not.
 * Frames over the limit are dropped.
 */
class RateLimiter(
    private val bytesPerSecond: Long = 8 * 1024,
    private val burstBytes: Long = 16 * 1024,
    private val framesPerSecond: Long = 100,
    private val clock: () -> Long = System::nanoTime,
) {
    private var byteTokens = burstBytes.toDouble()
    private var frameTokens = framesPerSecond.toDouble()
    private var last = clock()

    @Synchronized
    fun tryAcquire(bytes: Int): Boolean {
        val now = clock()
        val seconds = (now - last) / 1e9
        last = now
        byteTokens = (byteTokens + seconds * bytesPerSecond).coerceAtMost(burstBytes.toDouble())
        frameTokens = (frameTokens + seconds * framesPerSecond).coerceAtMost(framesPerSecond.toDouble())
        if (byteTokens < bytes || frameTokens < 1) return false
        byteTokens -= bytes
        frameTokens -= 1
        return true
    }
}

/**
 * Shared part of both endpoints: one connection at a time, keep-alive, idle and pairing
 * timeouts, and the frames every state understands (ERROR, BYE). Subclasses implement the
 * handshake in [onHandshakeFrame] and the paired traffic in [onPairedFrame]. All protocol
 * state is guarded by [lock]; listener calls go through [callbacks].
 */
abstract class Link(
    protected val local: Hello,
    protected val callbacks: Executor,
    protected val timeouts: Timeouts,
    private val clock: () -> Long,
) {
    protected val lock = Any()
    protected var connection: FrameConnection? = null
    protected var paired = false
    @Volatile private var lastReceived = 0L
    @Volatile private var lastActivity = 0L
    private var startedAt = 0L
    private var closeReason: CloseReason? = null
    private var timer: ScheduledExecutorService? = null

    // Swap roles: we asked and wait for the answer / the peer asked and waits for ours / both agreed.
    private var swapAsked = false
    private var swapOffered = false
    protected var swapAgreed = false
        private set

    /** The peer asks to swap roles; answer with [answerSwap]. On [callbacks]. */
    protected abstract fun deliverSwapRequested()

    /** Both devices agreed to swap. On [callbacks]. */
    protected abstract fun deliverSwapAgreed()

    /** The peer refused our swap request. On [callbacks]. */
    protected abstract fun deliverSwapRefused(answer: SwapAnswer)

    /** Called once per connection, on [callbacks]. */
    protected abstract fun deliverClosed(reason: CloseReason)

    protected abstract fun onHandshakeFrame(frame: Frame)

    protected abstract fun onPairedFrame(frame: Frame)

    protected fun attach(connection: FrameConnection) {
        synchronized(lock) {
            this.connection = connection
            paired = false
            closeReason = null
            swapAsked = false
            swapOffered = false
            swapAgreed = false
            val now = clock()
            lastReceived = now
            lastActivity = now
            startedAt = now
            timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "zd-remote-timer").apply { isDaemon = true } }.also {
                val period = (timeouts.pingIntervalMs / 3).coerceAtLeast(10)
                it.scheduleWithFixedDelay({ tick() }, period, period, TimeUnit.MILLISECONDS)
            }
        }
    }

    /** Called by the connection's reader thread. */
    protected fun handle(frame: Frame) {
        synchronized(lock) {
            if (connection?.isOpen != true) return
            try {
                dispatch(frame)
            } catch (e: ProtocolException) {
                fail(ErrorCode.PROTOCOL, CloseReason.Protocol)
            }
        }
    }

    private fun dispatch(frame: Frame) {
        run {
            lastReceived = clock()
            when (frame.type) {
                FrameType.ERROR -> {
                    val error = Messages.parseError(frame)
                    finish(reasonOf(error), sendFirst = null)
                }
                FrameType.BYE -> finish(
                    when (Messages.parseBye(frame)) {
                        ByeReason.IDLE -> CloseReason.Idle
                        ByeReason.SWAP -> CloseReason.Swapped
                        else -> CloseReason.PeerLeft
                    },
                    sendFirst = null,
                )
                else -> if (paired) {
                    when (frame.type) {
                        FrameType.PING -> connection?.send(Messages.empty(FrameType.PONG))
                        FrameType.PONG -> Unit
                        FrameType.SWAP_REQUEST -> {
                            Messages.parseSwapRequest(frame)
                            activity()
                            when {
                                swapAgreed || swapOffered -> Unit
                                // Both asked at the same time: each request is the other's consent.
                                swapAsked -> {
                                    swapAsked = false
                                    connection?.send(Messages.swapAnswer(SwapAnswer.ACCEPTED))
                                    agreeToSwap()
                                }
                                else -> {
                                    swapOffered = true
                                    callbacks.execute { deliverSwapRequested() }
                                }
                            }
                        }
                        FrameType.SWAP_ANSWER -> {
                            val answer = Messages.parseSwapAnswer(frame)
                            activity()
                            if (!swapAsked) {
                                if (swapAgreed) return@run // the late answer to a simultaneous request
                                unexpected(frame)
                            }
                            swapAsked = false
                            if (answer == SwapAnswer.ACCEPTED) agreeToSwap() else callbacks.execute { deliverSwapRefused(answer) }
                        }
                        else -> onPairedFrame(frame)
                    }
                } else {
                    onHandshakeFrame(frame)
                }
            }
        }
    }

    private fun agreeToSwap() {
        swapAgreed = true
        callbacks.execute { deliverSwapAgreed() }
    }

    /** Asks the peer to swap roles. Returns false if not paired or a swap is already in progress. */
    fun requestSwap(): Boolean = synchronized(lock) {
        if (!paired || swapAsked || swapAgreed) return false
        if (swapOffered) {
            // The peer asked first: asking back means yes.
            answerSwapLocked(SwapAnswer.ACCEPTED)
            return true
        }
        swapAsked = true
        activity()
        connection?.send(Messages.swapRequest())
        true
    }

    /** Answers the peer's swap request. Ignored when there is none. */
    fun answerSwap(answer: SwapAnswer) {
        synchronized(lock) { answerSwapLocked(answer) }
    }

    private fun answerSwapLocked(answer: SwapAnswer) {
        if (!paired || !swapOffered) return
        swapOffered = false
        activity()
        connection?.send(Messages.swapAnswer(answer))
        if (answer == SwapAnswer.ACCEPTED) agreeToSwap()
    }

    /** Marks terminal traffic for the idle timeout. Call with [lock] held or not. */
    protected fun activity() {
        lastActivity = clock()
    }

    /** Checks the peer's HELLO; on a mismatch tells the peer and closes. Returns false then. */
    protected fun checkVersion(peer: Hello): Boolean {
        if (peer.protocolVersion == local.protocolVersion && peer.appVersionCode == local.appVersionCode) return true
        finish(
            CloseReason.VersionMismatch(local.appVersionCode, peer.appVersionCode),
            sendFirst = Messages.error(ErrorInfo(ErrorCode.VERSION, local.appVersionCode, local.protocolVersion)),
        )
        return false
    }

    /** Ends the connection with [reason]; sends [sendFirst] before closing if given. */
    protected fun finish(reason: CloseReason, sendFirst: Frame?) {
        val c = connection ?: return
        if (closeReason == null) closeReason = reason
        if (sendFirst != null) c.sendAndClose(sendFirst) else c.close()
    }

    protected fun fail(code: ErrorCode, reason: CloseReason) =
        finish(reason, Messages.error(ErrorInfo(code)))

    /** FrameConnection's onClosed: maps the cause and tells the listener once. */
    protected fun connectionClosed(source: FrameConnection, cause: Throwable?) {
        val reason: CloseReason
        synchronized(lock) {
            if (connection !== source) return
            connection = null
            paired = false
            timer?.shutdownNow()
            timer = null
            reason = closeReason ?: when (cause) {
                is ProtocolException -> CloseReason.Protocol
                is SSLException -> CloseReason.Untrusted
                else -> CloseReason.ConnectionLost
            }
            closeReason = null
            // A peer that breaks the protocol is told so, best effort (the socket may be gone).
        }
        callbacks.execute { deliverClosed(reason) }
    }

    private fun tick() {
        synchronized(lock) {
            val c = connection ?: return
            val now = clock()
            when {
                !paired && now - startedAt > timeouts.pairingMs -> finish(CloseReason.Expired, Messages.error(ErrorInfo(ErrorCode.EXPIRED)))
                paired && now - lastReceived > timeouts.silenceMs -> finish(CloseReason.ConnectionLost, sendFirst = null)
                paired && now - lastActivity > timeouts.idleMs -> finish(CloseReason.Idle, Messages.bye(ByeReason.IDLE))
                paired && now - lastReceived > timeouts.pingIntervalMs / 2 -> c.send(Messages.empty(FrameType.PING))
            }
        }
    }

    private fun reasonOf(error: ErrorInfo): CloseReason = when (error.code) {
        ErrorCode.VERSION -> CloseReason.VersionMismatch(local.appVersionCode, error.a)
        ErrorCode.WRONG_SECRET -> CloseReason.WrongCode
        ErrorCode.EXPIRED -> CloseReason.Expired
        ErrorCode.BUSY -> CloseReason.Busy
        ErrorCode.NOT_TRUSTED -> CloseReason.NotTrusted
        ErrorCode.DECLINED -> CloseReason.Declined
        ErrorCode.PROTOCOL -> CloseReason.Protocol
    }

    /** Any frame that is not allowed here: close the connection. */
    protected fun unexpected(frame: Frame): Nothing = throw ProtocolException("unexpected ${frame.type}")

    /** Closes the current connection from this device. */
    fun disconnect(reason: ByeReason = ByeReason.CLOSED) {
        synchronized(lock) { finish(CloseReason.Local, Messages.bye(reason)) }
    }

    val isPaired: Boolean get() = synchronized(lock) { paired }
}
