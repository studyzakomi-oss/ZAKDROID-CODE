package tech.zakomi.zakdroid.ui.remote

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.remote.android.RemoteCoder
import tech.zakomi.zakdroid.remote.android.RemoteConfig
import tech.zakomi.zakdroid.remote.android.RemoteDevices
import kotlinx.coroutines.flow.StateFlow
import tech.zakomi.zakdroid.remote.android.RoleSwap
import tech.zakomi.zakdroid.remote.android.RunnerSession
import tech.zakomi.zakdroid.runtime.RuntimeManager
import tech.zakomi.zakdroid.runtime.RuntimeState
import tech.zakomi.zakdroid.remote.pairing.PairingUri
import tech.zakomi.zakdroid.terminal.ExtraKeysState
import javax.inject.Inject

/** The Runner screen: one [RunnerSession] for as long as the screen exists. */
@HiltViewModel
class RunnerViewModel @Inject constructor(
    application: Application,
    config: RemoteConfig,
    devices: RemoteDevices,
    coder: RemoteCoder,
    roleSwap: RoleSwap,
    private val runtime: RuntimeManager,
) : AndroidViewModel(application) {
    val keys = ExtraKeysState()

    val session = RunnerSession(
        application,
        config,
        devices.coders,
        exitLine = { code, millis -> application.getString(R.string.remote_process_exited, code, millis) },
        runners = devices.runners,
        // The new Developer runs programs with its own toolchain: a swap needs it installed here.
        hasToolchain = { runtime.state.value == RuntimeState.Ready },
        roleSwap = roleSwap,
        onBecomeDeveloper = { developer -> coder.connectTrusted(developer) },
    )

    /** Toolchain state, for "Install toolchain" when a swap needs it. */
    val runtimeState: StateFlow<RuntimeState> = runtime.state

    fun installToolchain() = runtime.install()

    override fun onCleared() {
        session.stop()
    }
}

/** The Developer's "Connect to a Runner" screen. */
@HiltViewModel
class ConnectViewModel @Inject constructor(
    val coder: RemoteCoder,
) : androidx.lifecycle.ViewModel() {
    val state = coder.state
    val trusted = coder.trusted.peers
    val found = coder.discovery.found

    /** Returns false if [text] is not a pairing QR code. */
    fun connectScanned(text: String): Boolean {
        val uri = PairingUri.parse(text.trim()) ?: return false
        coder.connect(uri)
        return true
    }
}

/** "Swap roles" on the Developer side, shown over the workbench. */
@HiltViewModel
class DeveloperSwapViewModel @Inject constructor(
    val coder: RemoteCoder,
) : androidx.lifecycle.ViewModel() {
    val swap = coder.swap
    val state = coder.state
}
