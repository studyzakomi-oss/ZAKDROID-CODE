package tech.zakomi.zakdroid.ui.editor

import tech.zakomi.zakdroid.core.workspace.RecentRun
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.NonCancellable
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tech.zakomi.zakdroid.core.settings.AppSettings
import tech.zakomi.zakdroid.core.settings.AutoSave
import tech.zakomi.zakdroid.core.settings.SettingsRepository
import tech.zakomi.zakdroid.editor.commands.DocumentCleanup
import tech.zakomi.zakdroid.editor.outline.DocumentSymbol
import tech.zakomi.zakdroid.editor.outline.SymbolOutline
import tech.zakomi.zakdroid.core.data.OpenTabEntity
import tech.zakomi.zakdroid.core.fs.FileRef
import tech.zakomi.zakdroid.core.fs.FileSystem
import tech.zakomi.zakdroid.core.workspace.Workspace
import tech.zakomi.zakdroid.core.workspace.WorkspaceRepository
import tech.zakomi.zakdroid.editor.EditorLanguage
import tech.zakomi.zakdroid.editor.document.DocumentLoader
import tech.zakomi.zakdroid.editor.document.LoadResult
import tech.zakomi.zakdroid.editor.textmate.TextMateSetup
import tech.zakomi.zakdroid.editor.document.LineMarker
import tech.zakomi.zakdroid.runtime.BuildResult
import tech.zakomi.zakdroid.runtime.Problem
import tech.zakomi.zakdroid.runtime.ProblemSeverity
import tech.zakomi.zakdroid.runtime.RunLanguage
import tech.zakomi.zakdroid.runtime.RunTiming
import tech.zakomi.zakdroid.runtime.RunTimings
import tech.zakomi.zakdroid.runtime.RunTarget
import tech.zakomi.zakdroid.runtime.RuntimeManager
import tech.zakomi.zakdroid.runtime.RuntimeState
import tech.zakomi.zakdroid.runtime.WorkspaceStager
import tech.zakomi.zakdroid.state.OpenDocumentsStore
import tech.zakomi.zakdroid.state.OpenTab
import tech.zakomi.zakdroid.state.WorkspaceSession
import tech.zakomi.zakdroid.terminal.ShellSpec
import tech.zakomi.zakdroid.terminal.TerminalSessionManager
import tech.zakomi.zakdroid.core.workspace.SessionRestore
import tech.zakomi.zakdroid.editor.document.EditorViewState
import tech.zakomi.zakdroid.remote.android.RemoteCoder
import javax.inject.Inject

sealed interface EditorEvent {
    data class FileMissing(val name: String) : EditorEvent
    data class OpenFailed(val name: String, val reason: LoadResult.Reason, val detail: String) : EditorEvent
    data class SaveFailed(val name: String, val detail: String) : EditorEvent
    data class RunFailed(val name: String, val detail: String) : EditorEvent
    data class ConfirmClose(val tab: OpenTab) : EditorEvent
    data object RuntimeNotReady : EditorEvent
    data object NothingToRun : EditorEvent
    data class UnsupportedRun(val language: EditorLanguage) : EditorEvent
    data object RunStarted : EditorEvent

    /** Build finished without errors. [seconds] is formatted ("1.4"); [cached]: nothing needed compiling. */
    data class BuildSucceeded(val name: String, val cached: Boolean, val warnings: Int, val seconds: String) : EditorEvent

    /** Build failed: nothing runs. The Problems list shows why. */
    data class BuildFailed(val name: String, val errors: Int) : EditorEvent

    /** The program runs here and its terminal is shown on the connected Runner (Remote Control). */
    data class RunStartedOnRunner(val runnerName: String) : EditorEvent

    /** Show a 0-based position of an open file (Quick Open, search result, symbol). */
    data class Reveal(val key: String, val line: Int, val startColumn: Int, val endColumn: Int) : EditorEvent
}

/** One line of the Problems list. [relativePath] is null when the message has no file in the workspace. */
data class ProblemItem(val problem: Problem, val relativePath: String?) {
    val fileName: String? get() = (relativePath ?: problem.guestFile)?.substringAfterLast('/')
}

/** Result of the latest Build of [file] (null: nothing built yet). */
data class ProblemsState(val file: String? = null, val items: List<ProblemItem> = emptyList(), val failed: Boolean = false) {
    val errors: Int get() = items.count { it.problem.severity == ProblemSeverity.Error }
    val warnings: Int get() = items.count { it.problem.severity == ProblemSeverity.Warning }
}

/** A closed tab that "Reopen closed editor" can bring back. */
private data class ClosedTab(val ref: FileRef, val name: String, val relativePath: String)

/** Where Run shows the program's terminal. */
enum class RunPlace { Default, ThisDevice, SecondScreen }

@HiltViewModel
class EditorViewModel @Inject constructor(
    private val documents: OpenDocumentsStore,
    private val loader: DocumentLoader,
    private val fs: FileSystem,
    private val session: WorkspaceSession,
    private val repository: WorkspaceRepository,
    private val runtime: RuntimeManager,
    private val stager: WorkspaceStager,
    private val terminals: TerminalSessionManager,
    private val remote: RemoteCoder,
    private val timings: RunTimings,
    settingsRepository: SettingsRepository,
    val textMate: TextMateSetup,
) : ViewModel() {

    private val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val tabs: StateFlow<List<OpenTab>> = documents.tabs
    val activeKey: StateFlow<String?> = documents.activeKey

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** A build is running (the hammer shows progress); [running] covers the whole Build or Run. */
    private val _building = MutableStateFlow(false)
    val building: StateFlow<Boolean> = _building.asStateFlow()

    private val _problems = MutableStateFlow(ProblemsState())
    val problems: StateFlow<ProblemsState> = _problems.asStateFlow()

    /** Increases when the underlined errors of open files changed (the editor redraws them). */
    private val _markersVersion = MutableStateFlow(0)
    val markersVersion: StateFlow<Int> = _markersVersion.asStateFlow()

    private val _events = Channel<EditorEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var restoredFor: String? = null
    // While tabs are being reopened, nothing is saved: a partial list would overwrite the saved one.
    private var restoring = false
    /** The workspace whose tabs have been restored (for Run Recent in another folder). */
    private val restoredWorkspace = MutableStateFlow<String?>(null)

    /** "Run Recent" (Ctrl+R): the last 20 files that were saved and run, newest first. */
    val recentRuns: StateFlow<List<RecentRun>> = repository.recentRuns
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var persistJob: Job? = null
    private val saveMutex = Mutex()
    private val recentlyClosed = ArrayDeque<ClosedTab>()

    init {
        viewModelScope.launch {
            session.current.collect { ws ->
                if (ws == null || ws.id != restoredFor) {
                    persistJob?.cancel()
                    restoring = true
                    try {
                        documents.clear()
                        recentlyClosed.clear()
                        restoredFor = ws?.id
                        if (ws != null) restoreTabs(ws)
                    } finally {
                        restoring = false
                        restoredWorkspace.value = ws?.id
                    }
                }
            }
        }
        viewModelScope.launch {
            combine(documents.tabs, documents.activeKey) { _, _ -> }.drop(1).collect { schedulePersist() }
        }
        viewModelScope.launch { autoSaveLoop() }
    }

    /**
     * Auto save "after delay": while a file is unsaved, write it once typing has paused.
     * A failed write stops the loop until the next change, so one error is reported once.
     */
    private suspend fun autoSaveLoop() {
        combine(settings.map { it.autoSave }, documents.tabs.map { tabs -> tabs.any { it.dirty } }) { mode, dirty ->
            mode == AutoSave.AfterDelay && dirty
        }.distinctUntilChanged().collectLatest { pending ->
            if (!pending) return@collectLatest
            while (documents.tabs.value.any { it.dirty }) {
                val before = documents.tabs.value.filter { it.dirty }.associate { it.key to it.document.content.documentVersion }
                delay(AppSettings.AUTO_SAVE_DELAY_MS)
                // Save only files that were not edited during the delay; the others wait for the next round.
                val idle = documents.tabs.value.filter { it.dirty && before[it.key] == it.document.content.documentVersion }
                if (idle.any { !save(it.key, cleanUp = false) }) return@collectLatest
            }
        }
    }

    fun open(ref: FileRef, name: String, relativePath: String, activate: Boolean = true) {
        viewModelScope.launch { openInternal(ref, name, relativePath, activate) }
    }

    /**
     * Run Recent: opens [run]'s folder if another one is open, then the file, and runs it.
     * A file that no longer exists is removed from the list.
     */
    fun runRecent(run: RecentRun) {
        viewModelScope.launch {
            if (session.current.value?.id != run.workspace.id) {
                if (!repository.hasAccess(run.workspace)) {
                    _events.send(EditorEvent.FileMissing(run.name))
                    return@launch
                }
                session.open(run.workspace)
                // Wait until that folder's own tabs are back, so they do not replace this one.
                withTimeoutOrNull(10_000) { restoredWorkspace.first { it == run.workspace.id } } ?: return@launch
            }
            if (fs.stat(run.file) == null) {
                runCatching { repository.forgetRun(run.file) }
                _events.send(EditorEvent.FileMissing(run.name))
                return@launch
            }
            openInternal(run.file, run.name, run.relativePath, activate = true)
            if (documents.active?.key == run.file.key) runActive()
        }
    }

    /** Opens the file (or switches to its tab) and jumps to a 0-based position, selecting up to [endColumn]. */
    fun openAt(ref: FileRef, name: String, relativePath: String, line: Int, startColumn: Int = 0, endColumn: Int = startColumn) {
        viewModelScope.launch {
            openInternal(ref, name, relativePath, activate = true)
            if (documents.find(ref.key) != null) _events.send(EditorEvent.Reveal(ref.key, line, startColumn, endColumn))
        }
    }

    /** Definitions in the active file, for "Go to Symbol in File". */
    suspend fun symbolsOfActive(): List<DocumentSymbol> {
        val tab = documents.active ?: return emptyList()
        val text = tab.document.content.toString()
        return withContext(Dispatchers.Default) { SymbolOutline.of(tab.document.language, text) }
    }

    private suspend fun openInternal(
        ref: FileRef,
        name: String,
        relativePath: String,
        activate: Boolean,
        viewState: EditorViewState? = null,
    ) {
        if (documents.find(ref.key) != null) {
            if (activate) documents.activate(ref.key)
            return
        }
        _loading.value = true
        try {
            val entry = fs.stat(ref)
            if (entry == null) {
                _events.send(EditorEvent.FileMissing(name))
                return
            }
            when (val result = loader.load(entry)) {
                is LoadResult.Loaded -> {
                    viewState?.let { result.document.viewState = it }
                    result.document.markers = markersFor(relativePath)
                    documents.add(result.document, relativePath, activate)
                }
                is LoadResult.Failed -> _events.send(EditorEvent.OpenFailed(name, result.reason, result.message))
            }
        } finally {
            _loading.value = false
        }
    }

    fun activate(key: String) = documents.activate(key)

    fun nextTab() = documents.activateOffset(1)

    fun previousTab() = documents.activateOffset(-1)

    fun requestClose(key: String) {
        val tab = documents.find(key) ?: return
        if (tab.dirty) {
            viewModelScope.launch { _events.send(EditorEvent.ConfirmClose(tab)) }
        } else {
            close(key)
        }
    }

    /** Closes several tabs; each unsaved one asks first, like closing it by hand. */
    private fun requestCloseAll(tabs: List<OpenTab>) = tabs.forEach { requestClose(it.key) }

    fun closeOthers(key: String) = requestCloseAll(documents.tabs.value.filter { it.key != key })

    fun closeToTheRight(key: String) {
        val list = documents.tabs.value
        val index = list.indexOfFirst { it.key == key }
        if (index >= 0) requestCloseAll(list.drop(index + 1))
    }

    fun closeSaved() = requestCloseAll(documents.tabs.value.filter { !it.dirty })

    fun closeAll() = requestCloseAll(documents.tabs.value)

    fun closeDiscarding(key: String) = close(key)

    fun saveAndClose(key: String) {
        viewModelScope.launch {
            if (save(key)) close(key)
        }
    }

    private fun close(key: String) {
        val tab = documents.find(key) ?: return
        recentlyClosed.remove(ClosedTab(tab.document.ref, tab.name, tab.relativePath))
        recentlyClosed.addLast(ClosedTab(tab.document.ref, tab.name, tab.relativePath))
        while (recentlyClosed.size > MAX_RECENTLY_CLOSED) recentlyClosed.removeFirst()
        documents.remove(key)
    }

    /** Ctrl+Shift+T: reopens the tab closed last, skipping files that are open again. */
    fun reopenClosed() {
        while (recentlyClosed.isNotEmpty()) {
            val closed = recentlyClosed.removeLast()
            if (documents.find(closed.ref.key) != null) continue
            open(closed.ref, closed.name, closed.relativePath)
            return
        }
    }

    fun saveActive() {
        val key = documents.activeKey.value ?: return
        viewModelScope.launch { save(key) }
    }

    fun saveAll() {
        viewModelScope.launch { saveAllInternal() }
    }

    private suspend fun saveAllInternal(): Boolean {
        var ok = true
        documents.tabs.value.filter { it.dirty }.forEach { ok = save(it.key) && ok }
        return ok
    }

    /**
     * Writes one file. [cleanUp] applies the save-time settings (trim trailing whitespace,
     * final newline); auto save skips them so text does not change under the cursor.
     */
    private suspend fun save(key: String, cleanUp: Boolean = true): Boolean = saveMutex.withLock {
        val tab = documents.find(key) ?: return false
        try {
            if (cleanUp) {
                val current = settings.value
                if (current.trimTrailingWhitespace) DocumentCleanup.trimTrailingWhitespace(tab.document.content)
                if (current.insertFinalNewline) DocumentCleanup.ensureFinalNewline(tab.document.content)
            }
            loader.save(tab.document)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _events.send(EditorEvent.SaveFailed(tab.name, e.detail()))
            false
        }
    }

    /** True if [tab] is a file Run can build and run (C, C++ or Python; not a header). */
    fun canRun(tab: OpenTab): Boolean = runLanguageOf(tab) != null

    private fun runLanguageOf(tab: OpenTab): RunLanguage? {
        val language = when (tab.document.language) {
            EditorLanguage.C -> RunLanguage.C
            EditorLanguage.Cpp -> RunLanguage.Cpp
            EditorLanguage.Python -> RunLanguage.Python
            EditorLanguage.PlainText -> null
        }
        if (language != RunLanguage.Python && tab.name.substringAfterLast('.').lowercase() in HEADER_EXTENSIONS) return null
        return language
    }

    /** Stops every running program started by Run. Their terminal tabs stay open with the output. */
    fun stopRunning() {
        terminals.tabs.value.filter { it.kind == ShellSpec.Kind.Run && it.running }.forEach { terminals.stop(it.id) }
    }

    /** Connected Runner (Remote Control), if any. */
    val remoteState: StateFlow<RemoteCoder.State> = remote.state

    fun disconnectRunner() = remote.disconnect()

    /** Asks the connected Runner to swap roles (it confirms there). */
    fun swapRoles() = remote.requestSwap()

    /** The active file, saved and staged for the runtime: what Build and Run work on. */
    private class Prepared(val tab: OpenTab, val workspace: Workspace, val target: RunTarget, val stageMs: Long)

    /** Validates and saves everything, then stages the active file. Sends the reason and returns null if it cannot be built. */
    private suspend fun prepare(): Prepared? {
        val tab = documents.active
        val workspace = session.current.value
        if (tab == null || workspace == null) {
            _events.send(EditorEvent.NothingToRun)
            return null
        }
        val language = runLanguageOf(tab)
        if (language == null) {
            _events.send(EditorEvent.UnsupportedRun(tab.document.language))
            return null
        }
        if (runtime.state.value != RuntimeState.Ready) {
            _events.send(EditorEvent.RuntimeNotReady)
            return null
        }
        val begin = SystemClock.elapsedRealtime()
        if (!saveAllInternal()) return null
        val guestFile = stager.prepare(workspace, tab.document.ref, tab.relativePath)
        val target = RunTarget(
            language,
            tab.name,
            guestFile,
            guestFile.substringBeforeLast('/'),
            unbufferedStdout = settings.value.unbufferedOutput,
        )
        return Prepared(tab, workspace, target, SystemClock.elapsedRealtime() - begin)
    }

    /** Compiles (or syntax-checks) [prepared] and shows the result in Problems. Returns the build result. */
    private suspend fun buildPrepared(prepared: Prepared): BuildResult {
        _building.value = true
        val result = try {
            runtime.build(prepared.target)
        } finally {
            _building.value = false
        }
        publishProblems(prepared, result)
        return result
    }

    /** Build (Ctrl+F9): compiles the active file, or checks a Python file's syntax. Runs nothing. */
    fun buildActive() {
        if (_running.value) return
        viewModelScope.launch {
            _running.value = true
            val name = documents.active?.name.orEmpty()
            try {
                val prepared = prepare() ?: return@launch
                val result = buildPrepared(prepared)
                timings.add(result.timing.copy(stageMs = prepared.stageMs))
                if (result.success) {
                    val warnings = result.problems.count { it.severity == ProblemSeverity.Warning }
                    _events.send(EditorEvent.BuildSucceeded(prepared.tab.name, result.cached, warnings, seconds(result.timing.totalMs ?: 0)))
                } else {
                    _events.send(EditorEvent.BuildFailed(prepared.tab.name, result.problems.count { it.severity == ProblemSeverity.Error }))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(EditorEvent.RunFailed(name, e.detail()))
            } finally {
                _running.value = false
            }
        }
    }

    /**
     * Run (Ctrl+F10) and Build and Run (F5): saves all files, builds the active file if its
     * program is missing or out of date, and starts it in a new terminal tab. A failed build
     * runs nothing. With [RunPlace.Default] the terminal goes to the connected Runner if there is one.
     */
    fun runActive(place: RunPlace = RunPlace.Default) {
        // A second tap while the first run is still saving and building would start the program twice.
        if (_running.value) return
        val tappedAt = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            _running.value = true
            val name = documents.active?.name.orEmpty()
            try {
                val prepared = prepare() ?: return@launch
                var timing = RunTiming(prepared.tab.name, RunTiming.Action.Run, stageMs = prepared.stageMs)
                if (prepared.target.language != RunLanguage.Python) {
                    val result = buildPrepared(prepared)
                    timing = timing.copy(
                        prootStartMs = result.timing.prootStartMs,
                        compileMs = result.timing.compileMs,
                        linkMs = result.timing.linkMs,
                        cached = result.cached,
                    )
                    if (!result.success) {
                        timings.add(timing.copy(failed = true, totalMs = SystemClock.elapsedRealtime() - tappedAt))
                        _events.send(EditorEvent.BuildFailed(prepared.tab.name, result.problems.count { it.severity == ProblemSeverity.Error }))
                        return@launch
                    }
                }
                val launch = runtime.run(prepared.target)
                val id = terminals.open(launch.spec)
                timings.add(timing)
                // "Run Recent" (Ctrl+R) lists it first from now on.
                viewModelScope.launch(NonCancellable) {
                    runCatching {
                        repository.markRun(prepared.workspace, prepared.tab.document.ref, prepared.tab.name, prepared.tab.relativePath)
                    }
                }
                // The time until the program starts includes PRoot's start in the new terminal.
                viewModelScope.launch {
                    launch.programStarted()?.let { startedAt ->
                        val ms = (startedAt - tappedAt).coerceAtLeast(0)
                        timings.amendLatest(prepared.tab.name, RunTiming.Action.Run) { it.copy(programStartMs = ms, totalMs = ms) }
                    }
                }
                val runner = remote.state.value as? RemoteCoder.State.Connected
                val toRunner = runner != null && place != RunPlace.ThisDevice
                if (toRunner && remote.mirror(id, prepared.tab.name)) {
                    _events.send(EditorEvent.RunStartedOnRunner(runner.runnerName))
                } else {
                    _events.send(EditorEvent.RunStarted)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(EditorEvent.RunFailed(name, e.detail()))
            } finally {
                _running.value = false
            }
        }
    }

    private fun seconds(ms: Long): String = "%d.%d".format(ms / 1000, ms % 1000 / 100)

    /** Shows [result] in Problems and underlines it in the open files. A cached build keeps the previous list. */
    private fun publishProblems(prepared: Prepared, result: BuildResult) {
        if (result.cached) {
            if (_problems.value.file != prepared.tab.name) _problems.value = ProblemsState(prepared.tab.name)
            return
        }
        val items = result.problems.map { problem ->
            val guest = problem.guestFile?.let { if (it.startsWith("/")) it else prepared.target.guestWorkDir + "/" + it }
            ProblemItem(problem, guest?.let { stager.relativePath(prepared.workspace, it) })
        }
        _problems.value = ProblemsState(prepared.tab.name, items, failed = !result.success)
        documents.tabs.value.forEach { it.document.markers = markersFor(it.relativePath) }
        _markersVersion.value++
    }

    private fun markersFor(relativePath: String): List<LineMarker> =
        _problems.value.items.filter { it.relativePath == relativePath && it.problem.line > 0 }.map {
            LineMarker(it.problem.line - 1, it.problem.column - 1, it.problem.severity == ProblemSeverity.Error, it.problem.message)
        }

    /** Opens the file of a Problems entry at its line. */
    fun openProblem(item: ProblemItem) {
        val relative = item.relativePath ?: return
        val workspace = session.current.value ?: return
        viewModelScope.launch {
            val ref = documents.tabs.value.firstOrNull { it.relativePath == relative }?.document?.ref
                ?: resolve(workspace, relative)
                ?: return@launch _events.send(EditorEvent.FileMissing(relative.substringAfterLast('/')))
            val line = (item.problem.line - 1).coerceAtLeast(0)
            val column = (item.problem.column - 1).coerceAtLeast(0)
            openAt(ref, relative.substringAfterLast('/'), relative, line, column)
        }
    }

    /** The file at [relative] (a/b/c.h) inside [workspace], or null if it does not exist. */
    private suspend fun resolve(workspace: Workspace, relative: String): FileRef? {
        var dir = workspace.root
        val parts = relative.split('/').filter { it.isNotEmpty() }
        for ((i, part) in parts.withIndex()) {
            val entry = runCatching { fs.list(dir) }.getOrNull()?.firstOrNull { it.name == part } ?: return null
            if (i == parts.lastIndex) return entry.ref.takeIf { !entry.isDirectory }
            dir = entry.ref
        }
        return null
    }

    private suspend fun restoreTabs(workspace: Workspace) {
        val plan = SessionRestore.planTabs(runCatching { repository.savedTabs(workspace) }.getOrDefault(emptyList()))
        // Same order as before; each file opens at its saved cursor and scroll position.
        plan.tabs.forEach {
            runCatching {
                openInternal(
                    FileRef.fromKey(it.fileKey), it.name, it.relativePath, activate = false,
                    viewState = EditorViewState(it.cursorLine, it.cursorColumn, it.scrollY),
                )
            }
        }
        val active = plan.activeKey?.takeIf { documents.find(it) != null } ?: documents.tabs.value.firstOrNull()?.key
        active?.let { documents.activate(it) }
    }

    /** The shown file's cursor or scroll moved: save it with the tabs (debounced). */
    fun onViewStateChanged() = schedulePersist()

    /** Saves the open tabs now (the app goes to the background and may be stopped). */
    fun persistNow() {
        if (restoring) return
        val ws = session.current.value ?: return
        persistJob?.cancel()
        val entities = tabEntities(ws.id)
        viewModelScope.launch { runCatching { repository.saveTabs(ws, entities) } }
    }

    private fun tabEntities(workspaceId: String): List<OpenTabEntity> {
        val active = documents.activeKey.value
        return documents.tabs.value.mapIndexed { i, tab ->
            val state = tab.document.viewState
            OpenTabEntity(workspaceId, tab.key, tab.name, tab.relativePath, i, tab.key == active, state.line, state.column, state.scrollY)
        }
    }

    private fun schedulePersist() {
        if (restoring) return
        val ws = session.current.value ?: return
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(500)
            if (restoring || session.current.value?.id != ws.id) return@launch
            runCatching { repository.saveTabs(ws, tabEntities(ws.id)) }
        }
    }

    private companion object {
        const val MAX_RECENTLY_CLOSED = 20
        val HEADER_EXTENSIONS = setOf("h", "hh", "hpp", "hxx", "h++", "inl", "ipp", "tpp", "txx")
    }
}

/** The exception's own text (from the system, not translated), for after a localized prefix. */
internal fun Exception.detail(): String = message ?: javaClass.simpleName
