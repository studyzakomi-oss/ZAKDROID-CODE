package tech.zakomi.zakdroid.ui.remote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.core.designsystem.WorkbenchTheme
import tech.zakomi.zakdroid.remote.android.QrCode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import tech.zakomi.zakdroid.remote.android.RunnerSession
import tech.zakomi.zakdroid.remote.android.SwapState
import tech.zakomi.zakdroid.runtime.RuntimeState
import tech.zakomi.zakdroid.terminal.DisplayTerminalPane
import tech.zakomi.zakdroid.terminal.ExtraKeysRow

/**
 * Runner mode: a full-screen terminal fed by the Developer, with a small top bar (connection
 * state, the Developer's name, Exit). While no Developer is connected it shows the pairing QR code
 * and code. Listens only while this screen is started; nothing here needs the toolchain.
 */
@Composable
fun RunnerScreen(
    terminalFontSizeSp: Int,
    onFontScale: (Float) -> Unit,
    onExit: () -> Unit,
    viewModel: RunnerViewModel = hiltViewModel(),
) {
    val session = viewModel.session
    val state by session.state.collectAsStateWithLifecycle()
    val swap by session.swap.collectAsStateWithLifecycle()
    val runtime by viewModel.runtimeState.collectAsStateWithLifecycle()
    // Installed while the dialog was open: nothing blocks the swap any more.
    LaunchedEffect(runtime, swap) {
        if (swap == SwapState.NeedsToolchain && runtime == RuntimeState.Ready) session.dismissSwap()
    }
    SwapPrompt(
        state = swap,
        peer = (state as? RunnerSession.State.Connected)?.coderName.orEmpty(),
        becomesDeveloper = true,
        onAnswer = session::answerSwap,
        onDismiss = session::dismissSwap,
        onInstallToolchain = viewModel::installToolchain,
        toolchainProgress = (runtime as? RuntimeState.Installing)?.let { stringResource(R.string.remote_swap_installing, it.percent) },
    )
    val (networkGranted, requestNetwork) = rememberLocalNetworkGranted()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current

    // Listen only while visible: leaving the screen, another app or a locked screen closes the port.
    DisposableEffect(lifecycle, networkGranted) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (networkGranted) session.start()
                Lifecycle.Event.ON_STOP -> session.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (networkGranted && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) session.start()
        onDispose {
            lifecycle.removeObserver(observer)
            session.stop()
        }
    }
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(onBack = onExit)

    val colors = WorkbenchTheme
    Column(Modifier.fillMaxSize().background(colors.terminalBackground).safeDrawingPadding().imePadding()) {
        RunnerTopBar(state, onExit, onSwap = session::requestSwap.takeIf { state is RunnerSession.State.Connected && swap == SwapState.None })
        swapStatusText(swap)?.let { SwapStatusLine(it) }
        when (val s = state) {
            is RunnerSession.State.Connected -> {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    DisplayTerminalPane(
                        terminal = session.terminal,
                        fontSizeSp = terminalFontSizeSp,
                        keys = viewModel.keys,
                        onFontScale = onFontScale,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
                    )
                    if (s.title == null) {
                        Text(
                            stringResource(R.string.remote_waiting_for_program),
                            color = colors.textSecondary,
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        )
                    }
                }
                ExtraKeysRow(viewModel.keys)
            }
            is RunnerSession.State.Compare -> Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp)) {
                CompareWords(s.words, session::confirmWords, Modifier.widthIn(max = 560.dp).align(Alignment.TopCenter))
            }
            is RunnerSession.State.Waiting -> PairingPanel(s, Modifier.weight(1f))
            RunnerSession.State.Starting -> Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp)) {
                if (!networkGranted) {
                    LocalNetworkCard(requestNetwork, Modifier.widthIn(max = 560.dp).align(Alignment.TopCenter))
                } else {
                    Text(stringResource(R.string.remote_runner_starting), color = colors.textSecondary)
                }
            }
            RunnerSession.State.Stopped -> Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp)) {
                if (!networkGranted) {
                    LocalNetworkCard(requestNetwork, Modifier.widthIn(max = 560.dp).align(Alignment.TopCenter))
                } else {
                    RemoteError(stringResource(R.string.remote_runner_stopped))
                }
            }
        }
    }
}

@Composable
private fun RunnerTopBar(state: RunnerSession.State, onExit: () -> Unit, onSwap: (() -> Unit)?) {
    val colors = WorkbenchTheme
    val connected = state as? RunnerSession.State.Connected
    val label = when {
        connected?.running == true && connected.title != null -> stringResource(R.string.remote_runner_running, connected.title!!)
        connected != null -> stringResource(R.string.remote_runner_connected, connected.coderName)
        state is RunnerSession.State.Starting -> stringResource(R.string.remote_runner_starting)
        else -> stringResource(R.string.remote_runner_waiting)
    }
    Row(
        Modifier.fillMaxWidth().background(colors.statusBar).heightIn(min = 48.dp).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(if (connected != null) colors.success else colors.warning, CircleShape))
        Spacer(Modifier.size(10.dp))
        Text(
            label,
            color = colors.statusBarText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (onSwap != null) {
            TextButton(onClick = onSwap) {
                Icon(Icons.Outlined.SwapHoriz, contentDescription = null, tint = colors.statusBarText, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.remote_swap), color = colors.statusBarText)
            }
        }
        TextButton(onClick = onExit) { Text(stringResource(R.string.remote_exit), color = colors.statusBarText) }
    }
}

@Composable
internal fun SwapStatusLine(text: String) {
    val colors = WorkbenchTheme
    Text(
        text,
        color = colors.textPrimary,
        fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().background(colors.panel).padding(horizontal = 12.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun PairingPanel(state: RunnerSession.State.Waiting, modifier: Modifier) {
    val colors = WorkbenchTheme
    val containerSize = LocalWindowInfo.current.containerSize
    val landscape = containerSize.width > containerSize.height
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.expiresAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val secondsLeft = ((state.expiresAt - now) / 1000).coerceAtLeast(0).toInt()

    val qr: @Composable () -> Unit = {
        val text = state.pairing?.encode()
        if (text != null) {
            val bitmap = remember(text) { QrCode.render(text, 512).asImageBitmap() }
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.remote_qr_description),
                filterQuality = FilterQuality.None,
                modifier = Modifier.sizeIn(maxWidth = 280.dp, maxHeight = 280.dp).size(if (landscape) 220.dp else 280.dp),
            )
        }
    }
    val details: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.lastError?.let { reason -> closeReasonText(reason)?.let { RemoteError(it) } }
            if (state.address == null) RemoteError(stringResource(R.string.remote_no_network))
            Text(stringResource(R.string.remote_runner_scan_hint), color = colors.textPrimary)
            Field(stringResource(R.string.remote_pairing_code), state.code.chunked(4).joinToString(" "), large = true)
            Field(stringResource(R.string.remote_address), "${state.address ?: "—"} : ${state.port}")
            Field(stringResource(R.string.remote_fingerprint), state.fingerprint)
            Text(stringResource(R.string.remote_expires, secondsLeft), color = colors.textSecondary, fontSize = 13.sp)
        }
    }
    Box(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (landscape) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                qr()
                Box(Modifier.weight(1f)) { details() }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 560.dp).align(Alignment.TopCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                qr()
                details()
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, large: Boolean = false) {
    val colors = WorkbenchTheme
    Column {
        Text(label, color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
        Text(
            value,
            color = colors.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (large) FontWeight.Bold else FontWeight.Normal,
            fontSize = if (large) 26.sp else 15.sp,
        )
    }
}
