package tech.zakomi.zakdroid.smoke

import android.Manifest
import android.os.Build
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import android.view.KeyEvent
import androidx.compose.ui.test.printToString
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.termux.view.TerminalView
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import tech.zakomi.zakdroid.MainActivity
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.runtime.RunTiming
import tech.zakomi.zakdroid.runtime.RuntimeState
import tech.zakomi.zakdroid.smoke.Smoke.hooks
import tech.zakomi.zakdroid.smoke.Smoke.onMain
import tech.zakomi.zakdroid.smoke.Smoke.str

/**
 * Heavier test: installs the real toolchain (Alpine + PRoot, about 300 MB from the Alpine
 * mirror), then uses the terminal and runs a C and a Python program. Needs network.
 * CI runs it after [SmokeTest] in the same emulator.
 */
@RunWith(AndroidJUnit4::class)
class ToolchainTest {

    private val compose = createAndroidComposeRule<MainActivity>()
    private val ui = Ui(compose)

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ScreenshotOnFailure()).around(compose)

    @Before
    fun setUp() {
        if (Build.VERSION.SDK_INT >= 33) {
            Smoke.instrumentation.uiAutomation.grantRuntimePermission(Smoke.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        ui.goToWelcome()
    }

    @After
    fun noCrash() = Smoke.assertNoCrashLog()

    @Test
    fun installToolchainUseTerminalAndRunPrograms() {
        ui.createProject("tc_c", R.string.template_c)
        waitFor("main.c open") { onMain { hooks().documents().active?.name } == "main.c" }

        // 1. Install the toolchain through the UI (status bar → sheet → Install).
        if (onMain { hooks().runtime().state.value } !is RuntimeState.Ready) {
            ui.clickText(str(R.string.runtime_not_installed, "en"))
            ui.clickText(str(R.string.runtime_install, "en"))
            var last: RuntimeState? = null
            Smoke.waitFor("toolchain installed", timeoutMs = 30 * 60_000L, pollMs = 5_000) {
                val state = onMain { hooks().runtime().state.value }
                if (state != last) Log.i(Smoke.TAG, "Runtime state: $state").also { last = state }
                if (state is RuntimeState.Error) throw AssertionError("Toolchain install failed: ${state.kind} at ${state.step}: ${state.message}")
                state is RuntimeState.Ready
            }
            if (ui.hasText(str(R.string.dialog_close, "en"))) ui.clickText(str(R.string.dialog_close, "en"))
        }

        // 2. Terminal: open a shell, type a command, read the result from the screen buffer.
        // The Terminal button toggles the panel: press it only if the panel is not already open.
        if (!ui.hasText(str(R.string.terminal_title, "en"))) ui.clickDescription(str(R.string.action_terminal, "en"))
        ui.waitForText(str(R.string.terminal_title, "en"))
        if (onMain { hooks().terminals().tabs.value.none { it.running } }) {
            ui.clickDescription(str(R.string.terminal_new, "en"))
        }
        waitFor("a running shell") { onMain { hooks().terminals().tabs.value.any { it.running } } }
        Smoke.tapAndFocus(Smoke.findView(compose.activity, TerminalView::class.java))
        Smoke.instrumentation.sendStringSync("echo zak\$((6*7))\n")
        waitForTranscript("shell output zak42", 60_000) { it.contains("zak42") }

        // 3. Run main.c (clang inside Alpine): it is built first, then runs; output and exit code 0.
        runActiveFile()
        waitForTranscript("C program output and exit code", 5 * 60_000L) {
            it.contains("Hello from zakdroid-code!") && it.contains("exited with code 0")
        }
        val cold = waitForRunTiming("main.c")
        Log.i(Smoke.TAG, "TIMING cold run (compile+link every time, as before 0.1.8): ${cold.describe()}")
        if (cold.cached || cold.compileMs == null) throw AssertionError("The first Run must compile: ${cold.describe()}")

        // 4. Run again without changes: the cached binary starts at once, no compiler.
        showEditor()
        runActiveFile()
        waitForTranscript("second run output", 2 * 60_000L) { it.contains("Hello from zakdroid-code!") && it.contains("exited with code 0") }
        val warm = waitForRunTiming("main.c")
        Log.i(Smoke.TAG, "TIMING cached run (0.1.8): ${warm.describe()}")
        if (!warm.cached) throw AssertionError("An unchanged file must not be compiled again: ${warm.describe()}")

        // 5. Build only: up to date, nothing runs.
        showEditor()
        val terminalsBefore = onMain { hooks().terminals().tabs.value.size }
        ui.clickDescription(str(R.string.command_build, "en"))
        Smoke.waitFor("build timing", 60_000) {
            onMain { hooks().runTimings().entries.value.firstOrNull()?.action == RunTiming.Action.Build }
        }
        Log.i(Smoke.TAG, "TIMING build when up to date: ${onMain { hooks().runTimings().entries.value.first().describe() }}")
        if (onMain { hooks().terminals().tabs.value.size } != terminalsBefore) throw AssertionError("Build must not start the program")

        // 6. Python: the template asks for a name on stdin.
        ui.goToWelcome()
        ui.createProject("tc_py", R.string.template_python)
        waitFor("main.py open") { onMain { hooks().documents().active?.name } == "main.py" }
        runActiveFile()
        waitForTranscript("Python prompt", 2 * 60_000L) { it.contains("Your name:") }
        Smoke.tapAndFocus(Smoke.findView(compose.activity, TerminalView::class.java))
        Smoke.instrumentation.sendStringSync("Zakomi\n")
        waitForTranscript("Python output and exit code", 60_000) {
            it.contains("Hello, Zakomi! Welcome to zakdroid-code.") && it.contains("exited with code 0")
        }

        // The Python run left the terminal maximized: return to the editor before leaving the project.
        showEditor()

        // 7. A prompt without a newline, then reading stdin: the prompt must show BEFORE any input
        // (0.1.9 fix: musl does not flush line-buffered stdout before reading stdin).
        promptShowsBeforeInput("tc_prompt_c", R.string.template_c, "main.c", PROMPT_C)
        promptShowsBeforeInput("tc_prompt_cpp", R.string.template_cpp, "main.cpp", PROMPT_CPP)

        // 8. Verify the cause: with the setting off the same C program is linked without the fix.
        val settings = hooks().settings()
        kotlinx.coroutines.runBlocking { settings.update { it.copy(unbufferedOutput = false) } }
        try {
            leaveProject()
            ui.createProject("tc_prompt_off", R.string.template_c)
            waitFor("main.c open") { onMain { hooks().documents().active?.name } == "main.c" }
            replaceActiveText(PROMPT_C)
            runActiveFile()
            // Give the program time to print; it is now waiting in scanf either way.
            Thread.sleep(8_000)
            val visible = activeTranscript().contains("Enter:")
            Log.i(Smoke.TAG, "VERIFY cause (unbuffered stdout OFF, musl): prompt visible before input = $visible")
            Log.i(Smoke.TAG, "TIMING verify: with the fix OFF the prompt ${if (visible) "still shows (cause is not musl buffering)" else "stays hidden (musl buffering confirmed)"}")
            Smoke.tapAndFocus(Smoke.findView(compose.activity, TerminalView::class.java))
            Smoke.instrumentation.sendStringSync("5\n")
            waitForTranscript("program ends after input (fix off)", 60_000) { it.contains("got 5") && it.contains("exited with code 0") }
        } finally {
            kotlinx.coroutines.runBlocking { settings.update { it.copy(unbufferedOutput = true) } }
        }
    }

    /** Creates a [template] project, replaces [file] with [source], runs it and checks the prompt shows before input. */
    private fun promptShowsBeforeInput(prefix: String, template: Int, file: String, source: String) {
        leaveProject()
        ui.createProject(prefix, template)
        waitFor("$file open") { onMain { hooks().documents().active?.name } == file }
        replaceActiveText(source)
        runActiveFile()
        // No input has been sent: "Enter: " (no newline) must already be on screen.
        // (The transcript trims trailing spaces, so on screen it reads "Enter:".)
        waitForTranscript("$file prompt before any input", 3 * 60_000L) { it.contains("Enter:") }
        if (activeTranscript().contains("got ")) throw AssertionError("$file: output after input appeared before input was sent")
        Log.i(Smoke.TAG, "VERIFY $file: prompt visible before input = true")
        val timing = waitForRunTiming(file)
        Log.i(Smoke.TAG, "TIMING $file prompt run: ${timing.describe()}")
        Smoke.tapAndFocus(Smoke.findView(compose.activity, TerminalView::class.java))
        Smoke.instrumentation.sendStringSync("42\n")
        waitForTranscript("$file output after input", 60_000) { it.contains("got 42") && it.contains("exited with code 0") }
        showEditor()
    }

    /**
     * Closes the project and waits for the Welcome pane. After a run the terminal can still be
     * maximized (or settling) and cover it: restore the panel and close the keyboard until it shows.
     */
    private fun leaveProject() {
        val welcome = str(R.string.welcome_new_project, "en")
        val restore = str(R.string.panel_restore, "en")
        onMain { hooks().session().close() }
        for (attempt in 1..20) {
            compose.waitForIdle()
            if (ui.hasText(welcome)) return
            Log.w(Smoke.TAG, "leaveProject attempt $attempt: Welcome not shown yet")
            onMain {
                val window = compose.activity.window
                WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
            }
            if (ui.hasDescription(restore)) runCatching {
                val nodes = compose.onAllNodesWithContentDescription(restore)
                nodes[0].performClick()
            }
            Thread.sleep(1_000)
        }
        Log.e(Smoke.TAG, compose.onRoot(useUnmergedTree = true).printToString())
        ui.waitForText(welcome)
    }

    /** Replaces the whole text of the active editor tab (the Run saves it first). */
    private fun replaceActiveText(source: String) = onMain {
        val content = hooks().documents().active!!.document.content
        val last = content.lineCount - 1
        content.replace(0, 0, last, content.getColumnCount(last), source)
    }

    private fun activeTranscript(): String = onMain {
        val terminals = hooks().terminals()
        terminals.activeId.value?.let { terminals.session(it)?.emulator?.screen?.transcriptText }
    }.orEmpty()

    // ---- helpers ---------------------------------------------------------------------------

    /** Waits until Run of [file] recorded when its program started; returns that timing. */
    private fun waitForRunTiming(file: String): RunTiming {
        var timing: RunTiming? = null
        Smoke.waitFor("run timing of $file", 60_000) {
            timing = onMain { hooks().runTimings().entries.value.firstOrNull { it.file == file && it.action == RunTiming.Action.Run } }
            timing?.programStartMs != null
        }
        return timing!!
    }

    /** Run maximizes the terminal (Focus Run); restore it so the editor's buttons are on screen again. */
    private fun showEditor() {
        // Typing into the terminal opened the soft keyboard; on a phone it leaves no room for the
        // editor's title bar. Close it, as a user would, before looking for the editor's buttons.
        onMain {
            val window = compose.activity.window
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
        compose.waitForIdle()
        // The panel can still be settling after the keyboard closed: tap Restore (or press Back,
        // which also returns to the editor) until the editor's Run button is on screen.
        val restore = str(R.string.panel_restore, "en")
        val run = str(R.string.action_run, "en")
        try {
            for (attempt in 1..15) {
                compose.waitForIdle()
                if (ui.hasDescription(run)) return
                // Back only while maximized: there it returns to the editor (it would leave the app otherwise).
                val action = when {
                    !ui.hasDescription(restore) -> "wait"
                    attempt % 2 == 1 -> "tap Restore"
                    else -> "press Back"
                }
                Log.w(Smoke.TAG, "showEditor attempt $attempt: $action")
                val result = runCatching {
                    if (action == "tap Restore") {
                        val nodes = compose.onAllNodesWithContentDescription(restore)
                        nodes[0].performClick()
                    } else if (action == "press Back") {
                        Smoke.sendKey(KeyEvent.KEYCODE_BACK)
                    }
                }
                result.exceptionOrNull()?.let { Log.w(Smoke.TAG, "showEditor: $action failed", it) }
                Thread.sleep(1_000)
            }
            throw AssertionError("still not visible")
        } catch (e: Throwable) {
            val tree = runCatching { compose.onRoot(useUnmergedTree = false).printToString(maxDepth = 40) }.getOrElse { "(no tree: ${it.message})" }
            throw AssertionError("Run button not on screen after restoring the panel; focused window: ${Smoke.focusedWindow()}\n$tree", e)
        }
    }

    /** Taps Run and waits for the new terminal tab it opens (after the build, which can take minutes on an emulator). */
    private fun runActiveFile() {
        val before = onMain { hooks().terminals().tabs.value.map { it.id }.toSet() }
        ui.clickDescription(str(R.string.action_run, "en"))
        Smoke.waitFor("a new run terminal (build first)", 5 * 60_000L) { onMain { hooks().terminals().tabs.value.any { it.id !in before } } }
        // The process starts only once a TerminalView gives the session a size (emulator created).
        try {
            waitFor("the run terminal to start (emulator created)") {
                onMain { hooks().terminals().let { t -> t.activeId.value?.let { t.session(it)?.emulator } != null } }
            }
        } catch (e: AssertionError) {
            throw AssertionError("${e.message}\n${terminalReport()}")
        }
    }

    /** Waits until the active terminal's text satisfies [condition]; logs the text on timeout. */
    private fun waitForTranscript(what: String, timeoutMs: Long, condition: (String) -> Boolean) {
        var text = ""
        try {
            Smoke.waitFor(what, timeoutMs, pollMs = 1_000) {
                text = onMain {
                    val terminals = hooks().terminals()
                    terminals.activeId.value?.let { terminals.session(it)?.emulator?.screen?.transcriptText }
                }.orEmpty()
                condition(text)
            }
        } catch (e: AssertionError) {
            val report = terminalReport()
            Log.e(Smoke.TAG, report)
            throw AssertionError("${e.message}\n$report")
        }
    }

    /** State and text of every terminal tab, for failure messages. */
    private fun terminalReport(): String = onMain {
        val terminals = hooks().terminals()
        buildString {
            appendLine("--- terminals (active=${terminals.activeId.value}) ---")
            for (tab in terminals.tabs.value) {
                val session = terminals.session(tab.id)
                appendLine("tab ${tab.id} '${tab.title}' kind=${tab.kind} running=${tab.running} exit=${tab.exitCode} emulator=${session?.emulator != null}")
                session?.emulator?.screen?.transcriptText?.takeLast(1500)?.let { appendLine(it) }
            }
            for (view in terminalViews()) {
                appendLine("TerminalView ${view.width}x${view.height} shown=${view.isShown} session=${view.currentSession?.mSessionName}")
            }
        }
    }

    private fun terminalViews(): List<TerminalView> {
        fun all(v: View): List<TerminalView> = (if (v is TerminalView) listOf(v) else emptyList()) +
            ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
        return all(compose.activity.window.decorView)
    }

    private fun waitFor(what: String, condition: () -> Boolean) = Smoke.waitFor(what, 20_000, condition = condition)

    private companion object {
        val PROMPT_C = """
            |#include <stdio.h>
            |
            |int main(void) {
            |    int x = 0;
            |    printf("Enter: ");
            |    if (scanf("%d", &x) != 1) return 1;
            |    printf("got %d\n", x);
            |    return 0;
            |}
            |""".trimMargin()

        val PROMPT_CPP = """
            |#include <iostream>
            |
            |int main() {
            |    int x = 0;
            |    std::cout << "Enter: ";
            |    if (!(std::cin >> x)) return 1;
            |    std::cout << "got " << x << std::endl;
            |    return 0;
            |}
            |""".trimMargin()
    }
}
