package tech.zakomi.zakdroid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.zakomi.zakdroid.BuildConfig
import tech.zakomi.zakdroid.core.designsystem.ZakdroidTheme
import tech.zakomi.zakdroid.core.settings.AppSettings
import tech.zakomi.zakdroid.ui.remote.ConnectRunnerScreen
import tech.zakomi.zakdroid.ui.remote.RunnerScreen
import tech.zakomi.zakdroid.ui.remote.DeveloperSwapViewModel
import tech.zakomi.zakdroid.ui.remote.SwapPrompt
import tech.zakomi.zakdroid.remote.android.RemoteCoder
import tech.zakomi.zakdroid.ui.about.AboutScreen
import tech.zakomi.zakdroid.ui.settings.SettingsScreen
import tech.zakomi.zakdroid.ui.splash.BrandSplash
import tech.zakomi.zakdroid.ui.workbench.WorkbenchScreen

private enum class Screen { Workbench, Settings, About, Remote }

@Composable
fun AppRoot(viewModel: AppViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ready by viewModel.ready.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(Screen.Workbench) }
    // Where Back from "Connect to a Runner" returns to.
    var remoteFrom by rememberSaveable { mutableStateOf(Screen.Workbench) }
    fun openRemote(from: Screen) {
        remoteFrom = from
        screen = Screen.Remote
    }

    ZakdroidTheme {
        val current = settings
        if (!ready || current == null) {
            BrandSplash()
            return@ZakdroidTheme
        }
        // Runner mode replaces the workbench: it needs no project and no toolchain.
        if (BuildConfig.REMOTE_CONTROL && current.runnerMode) {
            RunnerScreen(
                terminalFontSizeSp = current.terminalFontSizeSp,
                onFontScale = { scale ->
                    viewModel.updateSettings {
                        val size = (it.terminalFontSizeSp * scale).toInt().coerceIn(AppSettings.FONT_SIZE_RANGE)
                        it.copy(terminalFontSizeSp = size)
                    }
                },
                onExit = {
                    screen = Screen.Settings
                    viewModel.updateSettings { it.copy(runnerMode = false) }
                },
            )
            return@ZakdroidTheme
        }
        if (BuildConfig.REMOTE_CONTROL) DeveloperSwapPrompt()
        BackHandler(enabled = screen != Screen.Workbench) {
            screen = when (screen) {
                Screen.About -> Screen.Settings
                Screen.Remote -> remoteFrom
                else -> Screen.Workbench
            }
        }
        AnimatedContent(targetState = screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { target ->
            when (target) {
                Screen.Workbench -> WorkbenchScreen(
                    settings = current,
                    onOpenSettings = { screen = Screen.Settings },
                    onOpenRemote = { openRemote(Screen.Workbench) },
                    onUpdateSettings = viewModel::updateSettings,
                )
                Screen.Settings -> SettingsScreen(
                    onBack = { screen = Screen.Workbench },
                    onOpenAbout = { screen = Screen.About },
                    onOpenRemote = { openRemote(Screen.Settings) },
                )
                Screen.Remote -> ConnectRunnerScreen(onBack = { screen = remoteFrom })
                Screen.About -> AboutScreen(onBack = { screen = Screen.Settings })
            }
        }
    }
}

/** "Swap roles" dialogs on the Developer, over whatever screen is shown. */
@Composable
private fun DeveloperSwapPrompt(viewModel: DeveloperSwapViewModel = hiltViewModel()) {
    val swap by viewModel.swap.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    SwapPrompt(
        state = swap,
        peer = (state as? RemoteCoder.State.Connected)?.runnerName.orEmpty(),
        becomesDeveloper = false,
        onAnswer = viewModel.coder::answerSwap,
        onDismiss = viewModel.coder::dismissSwap,
    )
}
