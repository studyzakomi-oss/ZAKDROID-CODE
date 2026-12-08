package tech.zakomi.zakdroid.remote.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.zakomi.zakdroid.remote.net.CloseReason
import tech.zakomi.zakdroid.remote.net.CoderEndpoint
import tech.zakomi.zakdroid.remote.net.CoderListener
import tech.zakomi.zakdroid.remote.net.Credential
import tech.zakomi.zakdroid.remote.net.TrustedPeer
import tech.zakomi.zakdroid.remote.pairing.Fingerprints
import tech.zakomi.zakdroid.remote.pairing.PairingUri
import tech.zakomi.zakdroid.remote.protocol.Hello
import tech.zakomi.zakdroid.remote.protocol.Limits
import tech.zakomi.zakdroid.remote.protocol.SwapAnswer
import tech.zakomi.zakdroid.terminal.TerminalSessionManager
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Developer side of Remote Control, for the whole app: connects to one Runner and, when a
 * program is run on the second screen, mirrors that Run session's terminal to it. The
 * program runs here; only its terminal bytes travel. Main thread.
 */
@Singleton
class RemoteCoder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val terminals: TerminalSessionManager,
    private val config: RemoteConfig,
    private val devices: RemoteDevices,
    private val roleSwap: RoleSwap,
) : CoderListener {

    sealed interface State {
        data object Idle : State
        data object Connecting : State
        data class Compare(val words: List<String>) : State
        data class Connected(val runnerName: String) : State
        data class Failed(val reason: CloseReason) : State
    }

    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var endpoint: CoderEndpoint? = null
    private var runnerSize = DEFAULT_COLUMNS to DEFAULT_ROWS

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Runners paired before; removable in Settings. */
    val trusted = devices.runners
    val discovery = Discovery(context)

    val isConnected: Boolean get() = _state.value is State.Connected

    private val _swap = MutableStateFlow<SwapState>(SwapState.None)

    /** Swap roles with the connected Runner: this device becomes the Runner, the Runner the Developer. */
    val swap: StateFlow<SwapState> = _swap.asStateFlow()

    /** Asks the connected Runner to swap roles; it must confirm there. */
    fun requestSwap() {
        if (!isConnected || _swap.value != SwapState.None && _swap.value !is SwapState.Refused) return
        if (endpoint?.requestSwap() == true) _swap.value = SwapState.Asking
    }

    /** The answer to the Runner's request. */
    fun answerSwap(accept: Boolean) {
        if (_swap.value != SwapState.Incoming) return
        _swap.value = SwapState.None
        endpoint?.answerSwap(if (accept) SwapAnswer.ACCEPTED else SwapAnswer.DECLINED)
    }

    fun dismissSwap() {
        if (_swap.value is SwapState.Refused) _swap.value = SwapState.None
    }

    override fun onSwapRequested() {
        _swap.value = SwapState.Incoming
    }

    override fun onSwapRefused(answer: SwapAnswer) {
        _swap.value = SwapState.Refused(toolchainMissing = answer == SwapAnswer.NO_TOOLCHAIN)
    }

    /**
     * Agreed: this device becomes the Runner. The Runner it was connected to (authenticated by
     * this connection) may now connect here as the Developer without a new QR code.
     */
    override fun onSwapAgreed(runner: TrustedPeer) {
        _swap.value = SwapState.Switching
        devices.coders.remember(TrustedPeer(runner.fingerprintHex, runner.name))
        roleSwap.onListening = { port -> endpoint?.sendSwapReady(port) }
        roleSwap.onListenFailed = { disconnect() }
        roleSwap.switchTo(runner = true)
    }

    fun connect(uri: PairingUri) = connect(uri.host, uri.port, Credential.Token(uri.token, uri.fingerprint))

    fun connectWithCode(host: String, port: Int, code: String) = connect(host, port, Credential.Code(code))

    fun connectTrusted(peer: TrustedPeer, host: String = peer.host, port: Int = peer.port) {
        val fingerprint = Fingerprints.parseHex(peer.fingerprintHex) ?: return
        connect(host, port, Credential.Trusted(fingerprint))
    }

    private fun connect(host: String, port: Int, credential: Credential) {
        if (!config.enabled || _state.value is State.Connecting || _state.value is State.Connected) return
        _state.value = State.Connecting
        scope.launch {
            val identity = runCatching { withContext(Dispatchers.IO) { KeystoreIdentity.get() } }.getOrElse {
                _state.value = State.Failed(CloseReason.Untrusted)
                return@launch
            }
            val coder = endpoint ?: CoderEndpoint(
                identity,
                Hello(Limits.PROTOCOL_VERSION, config.appVersionCode, DeviceName.of(context)),
                trusted,
                this@RemoteCoder,
                mainExecutor,
            ).also { endpoint = it }
            coder.connect(host, port, credential)
        }
    }

    fun confirmWords(accepted: Boolean) {
        endpoint?.confirmWords(accepted)
    }

    fun disconnect() {
        endpoint?.disconnect()
        terminals.stopMirror()
        if (_state.value !is State.Connected) _state.value = State.Idle
    }

    /** Clears a shown error. */
    fun dismissError() {
        if (_state.value is State.Failed) _state.value = State.Idle
    }

    /**
     * Shows Run session [sessionId] on the Runner. Call right after opening the session, before
     * its program has produced output. Returns false when no Runner is connected.
     */
    fun mirror(sessionId: Int, title: String): Boolean {
        val coder = endpoint ?: return false
        if (!isConnected) return false
        val (columns, rows) = runnerSize
        val started = SystemClock.elapsedRealtime()
        val ok = terminals.mirror(sessionId, columns, rows, object : TerminalSessionManager.MirrorListener {
            override fun onOutput(data: ByteArray, offset: Int, count: Int) = coder.sendOutput(data, offset, count)
            override fun onExit(exitCode: Int) = coder.sendExit(exitCode, SystemClock.elapsedRealtime() - started)
        })
        // The program's output is delivered later on this thread, so RUN_STARTED goes first.
        if (ok) coder.sendRunStarted(title)
        return ok
    }

    override fun onCompareWords(words: List<String>) {
        _state.value = State.Compare(words)
    }

    override fun onPaired(runner: TrustedPeer) {
        _state.value = State.Connected(runner.name)
    }

    override fun onResize(columns: Int, rows: Int) {
        runnerSize = columns to rows
        terminals.resizeMirror(columns, rows)
    }

    override fun onInput(data: ByteArray) {
        terminals.writeToMirror(data)
    }

    override fun onClosed(reason: CloseReason) {
        terminals.stopMirror()
        _swap.value = SwapState.None
        _state.value = if (reason == CloseReason.Local || reason == CloseReason.Swapped) State.Idle else State.Failed(reason)
    }

    private companion object {
        const val DEFAULT_COLUMNS = 80
        const val DEFAULT_ROWS = 24
    }
}
