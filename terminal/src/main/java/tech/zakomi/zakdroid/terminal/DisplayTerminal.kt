package tech.zakomi.zakdroid.terminal

import android.util.Log
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView

/**
 * A terminal screen without a process (Remote Control's Runner). Bytes from [append] are shown;
 * keys typed into it go to [onInput]; [onSize] is called whenever its view gives it a size.
 * It never starts a shell. Main thread only.
 */
class DisplayTerminal(
    private val onInput: (ByteArray) -> Unit,
    private val onSize: (columns: Int, rows: Int) -> Unit,
) {
    internal var view: TerminalView? = null

    val session: TerminalSession = TerminalSession.createDisplayOnly(
        TRANSCRIPT_ROWS,
        Client(),
        { data, offset, count -> onInput(data.copyOfRange(offset, offset + count)) },
        { columns, rows -> onSize(columns, rows) },
    )

    /** Current size, or null before a view has measured it. */
    val size: Pair<Int, Int>?
        get() = session.emulator?.let { it.mColumns to it.mRows }

    fun append(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset) {
        session.appendDisplayOutput(bytes, offset, count)
    }

    /** Clears the screen and scrollback (full terminal reset, ESC c). */
    fun reset() {
        val ris = byteArrayOf(0x1b, 'c'.code.toByte())
        append(ris)
    }

    private inner class Client : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            view?.onScreenUpdated()
        }
        override fun onTitleChanged(changedSession: TerminalSession) = Unit
        override fun onSessionFinished(finishedSession: TerminalSession) = Unit
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) = Unit
        override fun onPasteTextFromClipboard(session: TerminalSession?) = Unit
        override fun onBell(session: TerminalSession) = Unit
        override fun onColorsChanged(session: TerminalSession) { view?.invalidate() }
        override fun onTerminalCursorStateChange(state: Boolean) = Unit
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) { Log.e(tag ?: TAG, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag ?: TAG, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) = Unit
        override fun logDebug(tag: String?, message: String?) = Unit
        override fun logVerbose(tag: String?, message: String?) = Unit
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag ?: TAG, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag ?: TAG, "display terminal error", e) }
    }

    private companion object {
        const val TAG = "ZdDisplayTerminal"
        const val TRANSCRIPT_ROWS = 3000
    }
}
