package tech.zakomi.zakdroid.remote.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.zakomi.zakdroid.remote.net.CloseReason
import tech.zakomi.zakdroid.remote.net.PeerIdentity
import tech.zakomi.zakdroid.remote.net.RunnerEndpoint
import tech.zakomi.zakdroid.remote.net.RunnerListener
import tech.zakomi.zakdroid.remote.pairing.Fingerprints
import tech.zakomi.zakdroid.remote.pairing.PairingAuthority
import tech.zakomi.zakdroid.remote.pairing.PairingUri
import tech.zakomi.zakdroid.remote.protocol.Hello
import tech.zakomi.zakdroid.remote.protocol.Limits
import tech.zakomi.zakdroid.terminal.DisplayTerminal
import java.util.concurrent.Executor

/**
 * The Runner screen's logic: listens only between [start] and [stop] (the screen's ON_START /
 * ON_STOP, so a locked screen or another app closes the port), shows the pairing secrets,
 * and feeds the received bytes to [terminal]. Main thread.
 *
 * @param exitLine the localized "Process exited with code X in Y ms" line.
 */
class RunnerSession(
    private val context: Context,
    private val config: RemoteConfig,
    /** Coders paired before; removable in Settings. */
    val trusted: PrefsTrustStore,
    private val exitLine: (code: Int, millis: Long) -> String,
) : RunnerListener {

    sealed interface State {
        /** Creating the key or opening the port. */
        data object Starting : State
        data class Waiting(
            val pairing: PairingUri?,
            val code: String,
            val address: String?,
            val port: Int,
            val fingerprint: String,
            val expiresAt: Long,
            val lastError: CloseReason?,
        ) : State
        data class Compare(val words: List<String>) : State
        data class Connected(val coderName: String, val title: String?, val running: Boolean) : State
        data object Stopped : State
    }

    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }
    private val authority = PairingAuthority()
    private val discovery = Discovery(context)
    private var endpoint: RunnerEndpoint? = null
    private var identity: PeerIdentity? = null
    private var scope: CoroutineScope? = null
    private var ticker: Job? = null
    private var lastError: CloseReason? = null

    val terminal = DisplayTerminal(
        onInput = { endpoint?.sendInput(it) },
        onSize = { columns, rows -> endpoint?.sendResize(columns, rows) },
    )

    private val _state = MutableStateFlow<State>(State.Starting)
    val state: StateFlow<State> = _state.asStateFlow()

    fun start() {
        if (scope != null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { this.scope = it }
        _state.value = State.Starting
        scope.launch {
            val id = identity ?: runCatching { withContext(Dispatchers.IO) { KeystoreIdentity.get() } }.getOrNull()
            if (id == null) {
                _state.value = State.Stopped
                return@launch
            }
            identity = id
            authority.renewNow()
            val runner = RunnerEndpoint(
                id,
                Hello(Limits.PROTOCOL_VERSION, config.appVersionCode, DeviceName.of(context)),
                authority,
                trusted,
                this@RunnerSession,
                mainExecutor,
            )
            val port = runCatching { withContext(Dispatchers.IO) { runner.start() } }.getOrNull()
            if (port == null) {
                _state.value = State.Stopped
                return@launch
            }
            endpoint = runner
            terminal.size?.let { (columns, rows) -> runner.sendResize(columns, rows) }
            discovery.advertise(DeviceName.of(context), port, Fingerprints.hex(id.fingerprint))
            showWaiting()
            ticker = scope.launch {
                while (isActive) {
                    delay(1_000)
                    if (_state.value is State.Waiting) showWaiting()
                }
            }
        }
    }

    fun stop() {
        discovery.stopAdvertising()
        endpoint?.stop()
        endpoint = null
        scope?.cancel()
        scope = null
        ticker = null
        _state.value = State.Stopped
    }

    fun confirmWords(accepted: Boolean) {
        endpoint?.confirmWords(accepted)
    }

    /** Ends the current Coder's connection; the Runner keeps waiting for the next one. */
    fun disconnect() {
        endpoint?.disconnect()
    }

    private fun showWaiting() {
        val runner = endpoint ?: return
        val id = identity ?: return
        val credentials = authority.credentials()
        val address = LocalAddress.ipv4()
        val pairing = address?.let { PairingUri(it, runner.port, credentials.token, id.fingerprint, config.appVersionCode) }
        _state.value = State.Waiting(pairing, credentials.code, address, runner.port, Fingerprints.short(id.fingerprint), credentials.expiresAt, lastError)
    }

    override fun onCompareWords(words: List<String>) {
        _state.value = State.Compare(words)
    }

    override fun onPaired(coderName: String) {
        lastError = null
        _state.value = State.Connected(coderName, title = null, running = false)
    }

    override fun onRunStarted(title: String) {
        terminal.reset()
        val current = _state.value as? State.Connected ?: return
        _state.value = current.copy(title = title, running = true)
    }

    override fun onOutput(data: ByteArray) {
        terminal.append(data)
    }

    override fun onExit(code: Int, millis: Long) {
        terminal.append(("\r\n\u001b[0m" + exitLine(code, millis) + "\r\n").toByteArray())
        val current = _state.value as? State.Connected ?: return
        _state.value = current.copy(running = false)
    }

    override fun onClosed(reason: CloseReason) {
        if (scope == null) return
        lastError = reason.takeUnless { it == CloseReason.Local || it == CloseReason.PeerLeft }
        authority.renewNow()
        showWaiting()
    }
}
