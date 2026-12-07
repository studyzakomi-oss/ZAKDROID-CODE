package tech.zakomi.zakdroid.ui.remote

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.remote.android.RemoteCoder
import tech.zakomi.zakdroid.remote.android.RemoteConfig
import tech.zakomi.zakdroid.remote.android.RemoteDevices
import tech.zakomi.zakdroid.remote.android.RunnerSession
import tech.zakomi.zakdroid.remote.pairing.PairingUri
import tech.zakomi.zakdroid.terminal.ExtraKeysState
import javax.inject.Inject

/** The Runner screen: one [RunnerSession] for as long as the screen exists. */
@HiltViewModel
class RunnerViewModel @Inject constructor(
    application: Application,
    config: RemoteConfig,
    devices: RemoteDevices,
) : AndroidViewModel(application) {
    val keys = ExtraKeysState()

    val session = RunnerSession(application, config, devices.coders) { code, millis ->
        application.getString(R.string.remote_process_exited, code, millis)
    }

    override fun onCleared() {
        session.stop()
    }
}

/** The Coder's "Connect to a Runner" screen. */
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
