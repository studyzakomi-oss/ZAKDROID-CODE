package tech.zakomi.zakdroid.ui.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.core.designsystem.WorkbenchTheme
import tech.zakomi.zakdroid.remote.android.RemoteCoder
import tech.zakomi.zakdroid.remote.net.TrustedPeer
import tech.zakomi.zakdroid.remote.pairing.PairingAuthority
import tech.zakomi.zakdroid.remote.pairing.PairingUri
import tech.zakomi.zakdroid.ui.settings.ScreenScaffold

/**
 * The Developer's "Connect to a Runner": scan the Runner's QR code, enter IP, port and code by
 * hand, or pick a Runner found on the network or paired before.
 */
@Composable
fun ConnectRunnerScreen(onBack: () -> Unit, viewModel: ConnectViewModel = hiltViewModel()) {
    val colors = WorkbenchTheme
    val state by viewModel.state.collectAsStateWithLifecycle()
    val trusted by viewModel.trusted.collectAsStateWithLifecycle()
    val found by viewModel.found.collectAsStateWithLifecycle()
    val (networkGranted, requestNetwork) = rememberLocalNetworkGranted()
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var badQr by rememberSaveable { mutableStateOf(false) }
    val scanPrompt = stringResource(R.string.remote_scan_prompt)

    // zxing-android-embedded asks for the camera permission itself, only when scanning starts.
    val scanner = androidx.activity.compose.rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@rememberLauncherForActivityResult
        badQr = !viewModel.connectScanned(text)
    }

    // Discovery is a convenience: it runs only while this screen is shown.
    DisposableEffect(networkGranted) {
        if (networkGranted) viewModel.coder.discovery.startSearching()
        onDispose { viewModel.coder.discovery.stopSearching() }
    }

    ScreenScaffold(title = stringResource(R.string.remote_connect), onBack = onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!networkGranted) LocalNetworkCard(requestNetwork)
                StatusArea(state, viewModel.coder)
                if (badQr) RemoteError(stringResource(R.string.remote_bad_qr))

                val idle = state is RemoteCoder.State.Idle || state is RemoteCoder.State.Failed
                Text(stringResource(R.string.remote_connect_hint), color = colors.textSecondary)
                Button(
                    enabled = idle && networkGranted,
                    onClick = {
                        badQr = false
                        scanner.launch(
                            ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt(scanPrompt)
                                .setBeepEnabled(false)
                                .setOrientationLocked(false),
                        )
                    },
                ) { Text(stringResource(R.string.remote_scan_qr)) }

                Heading(stringResource(R.string.remote_manual))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text(stringResource(R.string.remote_ip)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.remote_port)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase().take(12) },
                    label = { Text(stringResource(R.string.remote_code)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth(),
                )
                val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 }
                val manualReady = PairingUri.isIpv4Literal(host) && portNumber != null &&
                    PairingAuthority.normalizeCode(code).length == PairingAuthority.CODE_LENGTH
                Button(
                    enabled = idle && networkGranted && manualReady,
                    onClick = { viewModel.coder.connectWithCode(host, portNumber!!, PairingAuthority.normalizeCode(code)) },
                ) { Text(stringResource(R.string.remote_connect_button)) }

                Heading(stringResource(R.string.remote_found))
                if (found.isEmpty()) {
                    Text(stringResource(R.string.remote_searching), color = colors.textSecondary, fontSize = 13.sp)
                }
                found.forEach { runner ->
                    val known = trusted.firstOrNull { it.fingerprintHex == runner.fingerprintHex }
                    DeviceRow(
                        title = runner.name,
                        subtitle = "${runner.host} : ${runner.port}",
                        enabled = idle && networkGranted,
                        onClick = {
                            if (known != null) {
                                viewModel.coder.connectTrusted(known, runner.host, runner.port)
                            } else {
                                // Unknown Runner: fill in its address; the user types the code it shows.
                                host = runner.host
                                port = runner.port.toString()
                            }
                        },
                    )
                }

                Heading(stringResource(R.string.remote_trusted_runners))
                if (trusted.isEmpty()) Text(stringResource(R.string.remote_no_devices), color = colors.textSecondary, fontSize = 13.sp)
                trusted.forEach { peer ->
                    DeviceRow(
                        title = peer.name,
                        subtitle = "${peer.host} : ${peer.port}",
                        enabled = idle && networkGranted && peer.port > 0,
                        onClick = { viewModel.coder.connectTrusted(peer) },
                        onRemove = { viewModel.coder.trusted.forget(peer.fingerprintHex) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusArea(state: RemoteCoder.State, coder: RemoteCoder) {
    val colors = WorkbenchTheme
    when (state) {
        RemoteCoder.State.Idle -> Unit
        RemoteCoder.State.Connecting -> Text(stringResource(R.string.remote_connecting), color = colors.textPrimary)
        is RemoteCoder.State.Compare -> CompareWords(state.words, coder::confirmWords)
        is RemoteCoder.State.Connected -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.remote_runner_connected, state.runnerName),
                style = MaterialTheme.typography.titleMedium,
                color = colors.success,
            )
            Text(stringResource(R.string.remote_connected_hint, state.runnerName), color = colors.textSecondary, fontSize = 13.sp)
            OutlinedButton(onClick = coder::requestSwap) { Text(stringResource(R.string.remote_swap)) }
            OutlinedButton(onClick = coder::disconnect) { Text(stringResource(R.string.remote_disconnect)) }
        }
        is RemoteCoder.State.Failed -> closeReasonText(state.reason)?.let { text ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteError(text)
                FlowRow { OutlinedButton(onClick = coder::dismissError) { Text(stringResource(R.string.remote_dismiss)) } }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = WorkbenchTheme.accentText,
        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
    )
}

@Composable
private fun DeviceRow(title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    val colors = WorkbenchTheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(title, color = if (enabled) colors.textPrimary else colors.textSecondary)
            Text(subtitle, color = colors.textSecondary, fontSize = 13.sp)
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(Icons.Outlined.Delete, stringResource(R.string.remote_forget, title), tint = colors.textSecondary)
            }
        }
    }
}

/** Trusted devices of one role, removable (Settings → Remote Control). */
@Composable
fun TrustedDeviceList(peers: List<TrustedPeer>, onRemove: (TrustedPeer) -> Unit) {
    val colors = WorkbenchTheme
    if (peers.isEmpty()) Text(stringResource(R.string.remote_no_devices), color = colors.textSecondary, fontSize = 13.sp)
    peers.forEach { peer ->
        DeviceRow(
            title = peer.name,
            subtitle = peer.fingerprintHex.take(16).chunked(4).joinToString(" ").uppercase(),
            enabled = false,
            onClick = {},
            onRemove = { onRemove(peer) },
        )
    }
}
