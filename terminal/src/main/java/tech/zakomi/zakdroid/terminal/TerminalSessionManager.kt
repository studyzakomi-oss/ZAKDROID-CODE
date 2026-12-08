package tech.zakomi.zakdroid.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import dagger.hilt.android.qualifiers.ApplicationContext
import tech.zakomi.zakdroid.core.process.ProcessTree
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class TerminalTab(
    val id: Int,
    val title: String,
    val kind: ShellSpec.Kind,
    val running: Boolean = true,
    val exitCode: Int? = null,
    /** A Run program has printed nothing for 3 s: the tab says "waiting for input?" ([InputWait]). */
    val waitingForInput: Boolean = false,
)

/**
 * Owns all terminal sessions. Sessions live here, not in the UI, so they survive
 * rotation and theme changes. Must be used from the main thread.
 */
@Singleton
class TerminalSessionManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val sessions = LinkedHashMap<Int, TerminalSession>()
    private var nextId = 1

    private val _tabs = MutableStateFlow<List<TerminalTab>>(emptyList())
    val tabs: StateFlow<List<TerminalTab>> = _tabs.asStateFlow()

    private val _activeId = MutableStateFlow<Int?>(null)
    val activeId: StateFlow<Int?> = _activeId.asStateFlow()

    /** Remote Control: the Run session whose output is mirrored, and who receives it. */
    private var mirrored: Pair<Int, MirrorListener>? = null

    /** When each session last printed (SystemClock.uptimeMillis), for [InputWait]. */
    private val lastOutputAt = HashMap<Int, Long>()
    private val handler = Handler(Looper.getMainLooper())
    private val checkInputWait = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            _tabs.update { list ->
                list.map { tab ->
                    val waiting = InputWait.isWaiting(tab.kind, tab.running, lastOutputAt[tab.id] ?: now, now)
                    if (waiting != tab.waitingForInput) tab.copy(waitingForInput = waiting) else tab
                }
            }
            if (_tabs.value.any { it.kind == ShellSpec.Kind.Run && it.running }) handler.postDelayed(this, CHECK_MS)
        }
    }

    private fun scheduleInputWaitCheck() {
        handler.removeCallbacks(checkInputWait)
        handler.postDelayed(checkInputWait, CHECK_MS)
    }

    /** The view currently showing a session; it receives screen updates. */
    internal var attachedView: TerminalView? = null

    fun open(spec: ShellSpec): Int {
        val id = nextId++
        val session = TerminalSession(
            spec.executable,
            spec.cwd,
            spec.argv.toTypedArray(),
            spec.env.toTypedArray(),
            TRANSCRIPT_ROWS,
            client,
        )
        session.mSessionName = id.toString()
        sessions[id] = session
        _tabs.update { it + TerminalTab(id, spec.title, spec.kind) }
        lastOutputAt[id] = SystemClock.uptimeMillis()
        if (spec.kind == ShellSpec.Kind.Run) scheduleInputWaitCheck()
        _activeId.value = id
        updateKeepAlive()
        return id
    }

    fun select(id: Int) {
        if (sessions.containsKey(id)) _activeId.value = id
    }

    fun close(id: Int) {
        if (mirrored?.first == id) stopMirror()
        sessions.remove(id)?.let(::kill)
        lastOutputAt.remove(id)
        _tabs.update { list -> list.filterNot { it.id == id } }
        if (_activeId.value == id) _activeId.value = _tabs.value.lastOrNull()?.id
        updateKeepAlive()
    }

    /**
     * Kills [session]'s process tree. A session that was never shown has no process yet
     * (pid 0); Termux's finishIfRunning() would then call kill(0, SIGKILL), which signals
     * the app's own process group, so it is only called for a real pid.
     */
    private fun kill(session: TerminalSession) {
        val pid = session.pid
        if (pid <= 0) return
        // Termux only SIGKILLs the shell (PRoot); its guest programs would keep running.
        ProcessTree.current.killTree(pid)
        session.finishIfRunning()
    }

    /** Kills the program of tab [id] (whole process tree) but keeps the tab and its output. */
    fun stop(id: Int) {
        sessions[id]?.let(::kill)
    }

    // ---- Remote Control mirroring (only Run sessions; main thread) ----------------------------

    /** Receives the mirrored session's output and its end. */
    interface MirrorListener {
        fun onOutput(data: ByteArray, offset: Int, count: Int)
        fun onExit(exitCode: Int)
    }

    /**
     * Mirrors Run session [id] at [columns] x [rows]: its output goes to [listener] and its pty
     * takes that size (the other device is the display). Starts the program if no view has
     * shown it yet. Returns false for shells, finished or unknown sessions: an interactive
     * shell is never mirrored. Replaces any previous mirror.
     */
    fun mirror(id: Int, columns: Int, rows: Int, listener: MirrorListener): Boolean {
        val tab = _tabs.value.firstOrNull { it.id == id } ?: return false
        val session = sessions[id] ?: return false
        if (tab.kind != ShellSpec.Kind.Run || !tab.running) return false
        stopMirror()
        mirrored = id to listener
        session.setOutputListener { data, offset, count -> listener.onOutput(data, offset, count) }
        session.setSizeOverride(columns, rows)
        return true
    }

    /** The mirrored display changed size. */
    fun resizeMirror(columns: Int, rows: Int) {
        val id = mirrored?.first ?: return
        sessions[id]?.setSizeOverride(columns, rows)
    }

    /** Sends input typed on the mirroring display to the mirrored program. */
    fun writeToMirror(data: ByteArray) {
        val id = mirrored?.first ?: return
        val session = sessions[id] ?: return
        if (session.isRunning) session.write(data, 0, data.size)
    }

    /** Ends mirroring; the session's local view size applies again. */
    fun stopMirror() {
        val (id, _) = mirrored ?: return
        mirrored = null
        sessions[id]?.let {
            it.setOutputListener(null)
            it.clearSizeOverride()
        }
        attachedView?.let { view -> view.post { view.updateSize(); view.invalidate() } }
    }

    val mirroredId: Int? get() = mirrored?.first

    fun closeAll() {
        sessions.keys.toList().forEach(::close)
    }

    fun session(id: Int): TerminalSession? = sessions[id]

    /** Re-applies the default palette to running sessions after a theme change. */
    fun refreshColors() {
        sessions.values.forEach { it.emulator?.mColors?.reset() }
        attachedView?.invalidate()
    }

    private fun idOf(session: TerminalSession): Int? = session.mSessionName?.toIntOrNull()

    /** Keeps a foreground service while any session is still running (see [TerminalKeepAliveService]). */
    private fun updateKeepAlive() {
        TerminalKeepAliveService.update(context, _tabs.value.count { it.running })
    }

    private val client = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            idOf(changedSession)?.let { id ->
                lastOutputAt[id] = SystemClock.uptimeMillis()
                if (_tabs.value.any { it.id == id && it.waitingForInput }) {
                    _tabs.update { list -> list.map { if (it.id == id) it.copy(waitingForInput = false) else it } }
                }
            }
            val view = attachedView ?: return
            if (view.currentSession === changedSession) view.onScreenUpdated()
        }

        override fun onTitleChanged(changedSession: TerminalSession) = Unit

        override fun onSessionFinished(finishedSession: TerminalSession) {
            val id = idOf(finishedSession) ?: return
            val exit = finishedSession.exitStatus
            _tabs.update { list -> list.map { if (it.id == id) it.copy(running = false, exitCode = exit, waitingForInput = false) else it } }
            mirrored?.takeIf { it.first == id }?.let { (_, listener) ->
                stopMirror()
                listener.onExit(exit)
            }
            updateKeepAlive()
            attachedView?.takeIf { it.currentSession === finishedSession }?.invalidate()
        }

        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
            if (text.isNullOrEmpty()) return
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("zakdroid-code terminal", text))
        }

        override fun onPasteTextFromClipboard(session: TerminalSession?) {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
            if (!text.isNullOrEmpty()) session?.emulator?.paste(text)
        }

        override fun onBell(session: TerminalSession) = Unit
        override fun onColorsChanged(session: TerminalSession) {
            attachedView?.invalidate()
        }

        override fun onTerminalCursorStateChange(state: Boolean) = Unit
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) { Log.e(tag ?: TAG, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag ?: TAG, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag ?: TAG, message.orEmpty()) }
        override fun logDebug(tag: String?, message: String?) = Unit
        override fun logVerbose(tag: String?, message: String?) = Unit
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag ?: TAG, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag ?: TAG, "terminal error", e) }
    }

    private companion object {
        const val CHECK_MS = 500L
        const val TAG = "ZdTerminal"
        const val TRANSCRIPT_ROWS = 3000
    }
}
