package tech.zakomi.zakdroid.ui.workbench

import android.content.res.Resources
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import tech.zakomi.zakdroid.ui.explorer.SafTree
import tech.zakomi.zakdroid.ui.common.NameDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import tech.zakomi.zakdroid.MainActivity
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.core.designsystem.WorkbenchTheme
import tech.zakomi.zakdroid.core.designsystem.ZakomiLogo
import tech.zakomi.zakdroid.core.fs.FileRef
import com.termux.view.TerminalView
import tech.zakomi.zakdroid.core.settings.AppSettings
import tech.zakomi.zakdroid.core.settings.AutoSave
import tech.zakomi.zakdroid.editor.ui.LineCommand
import tech.zakomi.zakdroid.ui.editor.EditorActions
import tech.zakomi.zakdroid.ui.palette.QuickPick
import tech.zakomi.zakdroid.ui.palette.QuickPickMode
import tech.zakomi.zakdroid.ui.palette.WorkbenchCommand
import tech.zakomi.zakdroid.ui.search.SearchPane
import tech.zakomi.zakdroid.ui.search.SearchViewModel
import tech.zakomi.zakdroid.editor.document.DocumentLoader
import tech.zakomi.zakdroid.editor.document.LoadResult
import tech.zakomi.zakdroid.editor.ui.rememberEditorController
import tech.zakomi.zakdroid.state.OpenTab
import tech.zakomi.zakdroid.ui.editor.EditorArea
import tech.zakomi.zakdroid.ui.editor.EditorEvent
import tech.zakomi.zakdroid.ui.editor.EditorViewModel
import tech.zakomi.zakdroid.ui.editor.RunButtonState
import tech.zakomi.zakdroid.ui.editor.RunPlace
import tech.zakomi.zakdroid.remote.android.RemoteCoder
import tech.zakomi.zakdroid.ui.remote.closeReasonText
import tech.zakomi.zakdroid.BuildConfig
import tech.zakomi.zakdroid.terminal.ShellSpec
import tech.zakomi.zakdroid.ui.explorer.ExplorerMessage
import tech.zakomi.zakdroid.ui.explorer.ExplorerPane
import tech.zakomi.zakdroid.ui.explorer.ExplorerViewModel
import tech.zakomi.zakdroid.ui.explorer.NewProjectDialog
import tech.zakomi.zakdroid.ui.explorer.WelcomePane
import tech.zakomi.zakdroid.ui.runtime.RuntimeSheet
import tech.zakomi.zakdroid.ui.runtime.RuntimeViewModel
import tech.zakomi.zakdroid.ui.terminal.TerminalPanel
import tech.zakomi.zakdroid.ui.terminal.TerminalViewModel
import java.io.File
import kotlin.math.roundToInt

/** The views of the Side Bar, chosen in the Activity Bar. */
enum class SideView { Explorer, Search }

/**
 * The VS Code-style workbench. Tablets (>= 600dp) show the Side Bar next to the
 * editor; phones show one pane and open the Explorer as a drawer.
 */
@Composable
fun WorkbenchScreen(
    settings: AppSettings,
    onOpenSettings: () -> Unit,
    onOpenRemote: () -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    explorerVm: ExplorerViewModel = hiltViewModel(),
    searchVm: SearchViewModel = hiltViewModel(),
    editorVm: EditorViewModel = hiltViewModel(),
    terminalVm: TerminalViewModel = hiltViewModel(),
    runtimeVm: RuntimeViewModel = hiltViewModel(),
) {
    val colors = WorkbenchTheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val isTablet = windowWidth >= 600.dp
    val snackbar = remember { SnackbarHostState() }
    val controller = rememberEditorController()

    val explorer by explorerVm.state.collectAsStateWithLifecycle()
    val search by searchVm.state.collectAsStateWithLifecycle()
    val recent by explorerVm.recent.collectAsStateWithLifecycle()
    val projects by explorerVm.projects.collectAsStateWithLifecycle()
    val tabs by editorVm.tabs.collectAsStateWithLifecycle()
    val activeKey by editorVm.activeKey.collectAsStateWithLifecycle()
    val loading by editorVm.loading.collectAsStateWithLifecycle()
    val running by editorVm.running.collectAsStateWithLifecycle()
    val building by editorVm.building.collectAsStateWithLifecycle()
    val problems by editorVm.problems.collectAsStateWithLifecycle()
    val remote by editorVm.remoteState.collectAsStateWithLifecycle()
    val runner = (remote as? RemoteCoder.State.Connected)?.runnerName
    // A lost Runner connection is reported here too, not only on the Connect screen.
    val remoteError = (remote as? RemoteCoder.State.Failed)?.let { closeReasonText(it.reason) }
    val runtime by runtimeVm.state.collectAsStateWithLifecycle()
    val cursor by controller.cursor.collectAsState()
    val terminalTabs by terminalVm.tabs.collectAsStateWithLifecycle()

    var sideBarVisible by rememberSaveable { mutableStateOf(true) }
    var sideView by rememberSaveable { mutableStateOf(SideView.Explorer) }
    var searchFocusRequest by remember { mutableIntStateOf(0) }
    var quickPick by remember { mutableStateOf<QuickPickMode?>(null) }
    val recentRuns by editorVm.recentRuns.collectAsStateWithLifecycle()
    var panelVisible by rememberSaveable { mutableStateOf(false) }
    // Focus Run: the Panel fills the editor area (VS Code's "Maximize Panel Size"). The program keeps running on restore.
    var panelMaximized by rememberSaveable { mutableStateOf(false) }
    // The panel shows Problems instead of the terminal (after a failed build, or when chosen).
    var panelProblems by rememberSaveable { mutableStateOf(false) }
    // Panel height while the splitter is dragged; stored per orientation when the drag ends.
    var draggedPanelHeight by remember { mutableStateOf<Float?>(null) }
    var terminalFocusRequest by remember { mutableIntStateOf(0) }
    val containerSize = LocalWindowInfo.current.containerSize
    val landscape = containerSize.width > containerSize.height
    val storedPanelHeight = (if (landscape) settings.panelHeightLandscapeDp else settings.panelHeightPortraitDp).toFloat()
    var runtimeSheet by rememberSaveable { mutableStateOf<Boolean?>(null) } // null = hidden, true = opened for a run
    var newProject by rememberSaveable { mutableStateOf(false) }
    var newFileDialog by rememberSaveable { mutableStateOf(false) }
    // Closing several unsaved tabs at once asks about them one after another.
    val confirmClose = remember { mutableStateListOf<OpenTab>() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val name = DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment ?: "folder"
            explorerVm.openSafFolder(uri, name)
        }
    }

    // ---- Events ---------------------------------------------------------------------------
    val messages = rememberEventTexts()
    LaunchedEffect(Unit) {
        // A snackbar stays up for seconds: show it without holding back the next event (for
        // example RunStarted, which maximizes the terminal). SnackbarHostState queues them.
        val showMessage = { text: String -> launch { snackbar.showSnackbar(text) }; Unit }
        editorVm.events.collect { event ->
            when (event) {
                is EditorEvent.FileMissing -> showMessage(messages.fileMissing(event.name))
                is EditorEvent.OpenFailed -> showMessage(messages.openFailed(event.name, event.reason, event.detail))
                is EditorEvent.SaveFailed -> showMessage(messages.saveFailed(event.name, event.detail))
                is EditorEvent.RunFailed -> showMessage(messages.runFailed(event.name, event.detail))
                is EditorEvent.ConfirmClose -> if (confirmClose.none { it.key == event.tab.key }) confirmClose += event.tab
                is EditorEvent.Reveal -> editorVm.tabs.value.firstOrNull { it.key == event.key }?.let { tab ->
                    controller.reveal(tab.document, event.line, event.startColumn, event.endColumn)
                }
                EditorEvent.RuntimeNotReady -> runtimeSheet = true
                EditorEvent.NothingToRun -> showMessage(messages.runNothing)
                is EditorEvent.UnsupportedRun -> showMessage(messages.runNotSupported(event.language.displayName))
                is EditorEvent.BuildSucceeded -> showMessage(messages.buildSucceeded(event))
                is EditorEvent.BuildFailed -> {
                    panelVisible = true
                    panelMaximized = false
                    panelProblems = true
                    showMessage(messages.buildFailed(event))
                }
                EditorEvent.RunStarted -> {
                    panelVisible = true
                    panelProblems = false
                    if (settings.maximizeTerminalOnRun) panelMaximized = true
                }
                // The terminal is on the second screen; the editor stays in view here.
                is EditorEvent.RunStartedOnRunner -> {
                    panelVisible = true
                    panelProblems = false
                    showMessage(messages.runStartedOnRunner(event.runnerName))
                }
            }
        }
    }
    // New build results: underline them in the shown file.
    val markersVersion by editorVm.markersVersion.collectAsStateWithLifecycle()
    LaunchedEffect(markersVersion) {
        editorVm.tabs.value.firstOrNull { it.key == editorVm.activeKey.value }?.let { controller.refreshMarkers(it.document) }
    }
    // Closing the folder shows the Welcome page: a maximized panel would hide it.
    LaunchedEffect(explorer.workspace == null) {
        if (explorer.workspace == null) panelMaximized = false
    }
    // Remember each file's cursor and scroll (saved with the tabs), and save at once when the app is left.
    LaunchedEffect(controller) {
        controller.viewStateChanges.collect { editorVm.onViewStateChanged() }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) editorVm.persistNow()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(remoteError) {
        if (remoteError != null) snackbar.showSnackbar(remoteError)
    }
    LaunchedEffect(Unit) {
        explorerVm.messages.collect { message ->
            when (message) {
                is ExplorerMessage.Error -> snackbar.showSnackbar(messages.explorerError(message.text))
                ExplorerMessage.SaveFolderFilesFirst -> snackbar.showSnackbar(messages.saveFolderFirst)
                // One message with a button that opens the folder picker at that folder to grant access again.
                is ExplorerMessage.AccessLost -> {
                    val result = snackbar.showSnackbar(
                        messages.accessLost(message.workspace.name),
                        actionLabel = messages.regrant,
                        duration = SnackbarDuration.Indefinite,
                        withDismissAction = true,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        runCatching { folderPicker.launch(SafTree.treeUriOf(message.workspace.root.key)) }
                    }
                }
            }
        }
    }

    // ---- Actions --------------------------------------------------------------------------
    val sideOpen = if (isTablet) sideBarVisible else drawerState.isOpen
    // Tapping the shown view's icon hides the Side Bar; tapping the other one switches to it.
    val toggleSide = { view: SideView ->
        val hide = sideOpen && sideView == view
        sideView = view
        if (isTablet) sideBarVisible = !hide else scope.launch { if (hide) drawerState.close() else drawerState.open() }
        Unit
    }
    val toggleExplorer = { toggleSide(SideView.Explorer) }
    val findInFiles = {
        controller.selectedTextOnOneLine()?.let(searchVm::setText)
        sideView = SideView.Search
        if (isTablet) sideBarVisible = true else scope.launch { drawerState.open() }
        searchFocusRequest++
    }
    val closeDrawer = { if (!isTablet) scope.launch { drawerState.close() } }
    val activeTab = tabs.firstOrNull { it.key == activeKey }
    val lineCommand = { command: LineCommand -> controller.run(command, activeTab?.document?.language?.lineComment); Unit }
    val zoom = { delta: Int ->
        onUpdateSettings { it.copy(editorFontSizeSp = if (delta == 0) AppSettings.DEFAULT_EDITOR_FONT_SIZE else it.editorFontSizeSp + delta) }
    }
    val toggleTerminal = {
        panelVisible = !panelVisible
        if (!panelVisible) panelMaximized = false
        if (panelVisible && terminalVm.tabs.value.isEmpty()) terminalVm.newShell()
    }
    val focusEditor = {
        panelMaximized = false
        controller.requestFocus()
    }
    val focusTerminal = {
        panelVisible = true
        if (terminalVm.tabs.value.isEmpty()) terminalVm.newShell()
        terminalFocusRequest++
    }
    val toggleMaximizedPanel = {
        if (panelMaximized) {
            focusEditor()
        } else {
            panelMaximized = true
            focusTerminal()
        }
    }
    // Ctrl+J: VS Code's "Toggle Panel". While the terminal is maximized it returns to the editor
    // instead (the panel stays open and the program keeps running).
    val ctrlJ = {
        when {
            panelMaximized -> focusEditor()
            panelVisible -> { panelVisible = false; controller.requestFocus() }
            else -> focusTerminal()
        }
    }
    val openFile = { ref: FileRef, name: String, relative: String ->
        editorVm.open(ref, name, relative)
        if (!isTablet) scope.launch { drawerState.close() }
    }

    // ---- Hardware keyboard shortcuts (VS Code keymap subset for Phase 1) -------------------
    val activity = LocalActivity.current as? MainActivity
    val shortcutState = rememberUpdatedState { event: KeyEvent ->
        val ctrl = event.isCtrlPressed
        val shift = event.isShiftPressed
        val alt = event.isAltPressed
        val inEditor = controller.hasFocus
        // Ctrl+P, Ctrl+G and Ctrl+H belong to the shell while the terminal has focus.
        val inTerminal = activity?.currentFocus is TerminalView
        when {
            ctrl && shift && event.keyCode == KeyEvent.KEYCODE_P || event.keyCode == KeyEvent.KEYCODE_F1 -> { quickPick = QuickPickMode.Commands; true }
            ctrl && shift && event.keyCode == KeyEvent.KEYCODE_O -> { quickPick = QuickPickMode.Symbols; true }
            ctrl && shift && event.keyCode == KeyEvent.KEYCODE_F -> { findInFiles(); true }
            ctrl && shift && event.keyCode == KeyEvent.KEYCODE_E -> { if (!(sideOpen && sideView == SideView.Explorer)) toggleExplorer(); true }
            ctrl && shift && event.keyCode == KeyEvent.KEYCODE_T -> { editorVm.reopenClosed(); true }
            ctrl && shift && event.keyCode == KeyEvent.KEYCODE_K && inEditor -> { lineCommand(LineCommand.Delete); true }
            ctrl && !shift && event.keyCode == KeyEvent.KEYCODE_P && !inTerminal -> { quickPick = QuickPickMode.Files; true }
            ctrl && !shift && event.keyCode == KeyEvent.KEYCODE_G && !inTerminal -> { quickPick = QuickPickMode.Line; true }
            ctrl && !shift && event.keyCode == KeyEvent.KEYCODE_H && !inTerminal -> { controller.openSearch(withReplace = true); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_SLASH && inEditor -> { lineCommand(LineCommand.ToggleComment); true }
            alt && !ctrl && event.keyCode == KeyEvent.KEYCODE_DPAD_UP && inEditor -> { lineCommand(if (shift) LineCommand.DuplicateUp else LineCommand.MoveUp); true }
            alt && !ctrl && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && inEditor -> { lineCommand(if (shift) LineCommand.DuplicateDown else LineCommand.MoveDown); true }
            ctrl && (event.keyCode == KeyEvent.KEYCODE_EQUALS || event.keyCode == KeyEvent.KEYCODE_PLUS || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ADD) -> { zoom(1); true }
            ctrl && (event.keyCode == KeyEvent.KEYCODE_MINUS || event.keyCode == KeyEvent.KEYCODE_NUMPAD_SUBTRACT) && !inTerminal -> { zoom(-1); true }
            ctrl && (event.keyCode == KeyEvent.KEYCODE_0 || event.keyCode == KeyEvent.KEYCODE_NUMPAD_0) && !inTerminal -> { zoom(0); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_S -> { if (shift) editorVm.saveAll() else editorVm.saveActive(); true }
            // Clipboard, select all, undo and redo go to the code editor only when it has focus:
            // in the terminal Ctrl+C must still reach the program as an interrupt (^C).
            ctrl && !alt && inEditor && event.keyCode == KeyEvent.KEYCODE_C -> { controller.copy(); true }
            ctrl && !alt && inEditor && event.keyCode == KeyEvent.KEYCODE_X -> { controller.cut(); true }
            ctrl && !alt && inEditor && event.keyCode == KeyEvent.KEYCODE_V -> { controller.paste(); true }
            ctrl && !alt && inEditor && event.keyCode == KeyEvent.KEYCODE_A -> { controller.selectAll(); true }
            ctrl && !alt && inEditor && event.keyCode == KeyEvent.KEYCODE_Z -> { if (shift) controller.redo() else controller.undo(); true }
            ctrl && !alt && inEditor && event.keyCode == KeyEvent.KEYCODE_Y -> { controller.redo(); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_F -> { controller.openSearch(); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_W -> { activeKey?.let(editorVm::requestClose); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_TAB -> { if (shift) editorVm.previousTab() else editorVm.nextTab(); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_GRAVE -> { toggleTerminal(); true }
            ctrl && !shift && !alt && event.keyCode == KeyEvent.KEYCODE_J -> { ctrlJ(); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_B -> { toggleExplorer(); true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_COMMA -> { onOpenSettings(); true }
            // Code::Blocks keys: Ctrl+F9 Build, Ctrl+F10 Run; F5 Build and Run.
            ctrl && event.keyCode == KeyEvent.KEYCODE_F9 -> { editorVm.buildActive(); true }
            // Run Recent, like the "zc" Termux helper: the last files that were run.
            ctrl && !shift && !alt && event.keyCode == KeyEvent.KEYCODE_R && !inTerminal -> { quickPick = QuickPickMode.RecentRuns; true }
            ctrl && event.keyCode == KeyEvent.KEYCODE_F10 -> { editorVm.runActive(); true }
            event.keyCode == KeyEvent.KEYCODE_F5 -> { editorVm.runActive(); true }
            else -> false
        }
    }
    DisposableEffect(activity) {
        activity?.shortcutHandler = { shortcutState.value(it) }
        onDispose { activity?.shortcutHandler = null }
    }

    // ---- Menu bar (File, Edit) -------------------------------------------------------------
    val hasWorkspace = explorer.workspace != null
    val hasEditor = activeTab != null
    val canRun = activeTab?.let(editorVm::canRun) == true
    val fileMenu = listOf(
        MenuEntry(stringResource(R.string.explorer_new_file), enabled = hasWorkspace) { newFileDialog = true },
        MenuEntry(stringResource(R.string.welcome_open_folder)) { folderPicker.launch(null) },
        MenuEntry.Divider,
        MenuEntry(stringResource(R.string.command_save), "Ctrl+S", activeTab?.dirty == true) { editorVm.saveActive() },
        MenuEntry(stringResource(R.string.command_save_all), "Ctrl+Shift+S", tabs.any { it.dirty }) { editorVm.saveAll() },
        MenuEntry.Divider,
        MenuEntry(stringResource(R.string.command_close_editor), "Ctrl+W", hasEditor) { activeKey?.let(editorVm::requestClose) },
    )
    val editMenu = listOf(
        MenuEntry(stringResource(R.string.command_undo), "Ctrl+Z", hasEditor) { controller.undo() },
        MenuEntry(stringResource(R.string.command_redo), "Ctrl+Y", hasEditor) { controller.redo() },
        MenuEntry.Divider,
        MenuEntry(stringResource(R.string.menu_cut), "Ctrl+X", hasEditor) { controller.cut() },
        MenuEntry(stringResource(R.string.menu_copy), "Ctrl+C", hasEditor) { controller.copy() },
        MenuEntry(stringResource(R.string.menu_paste), "Ctrl+V", hasEditor) { controller.paste() },
        MenuEntry.Divider,
        MenuEntry(stringResource(R.string.command_find), "Ctrl+F", hasEditor) { controller.openSearch() },
        MenuEntry(stringResource(R.string.command_replace), "Ctrl+H", hasEditor) { controller.openSearch(withReplace = true) },
    )

    val buildMenu = listOf(
        MenuEntry(stringResource(R.string.command_build), "Ctrl+F9", canRun) { editorVm.buildActive() },
        MenuEntry(stringResource(R.string.command_run), "Ctrl+F10", canRun) { editorVm.runActive() },
        MenuEntry(stringResource(R.string.command_build_and_run), "F5", canRun) { editorVm.runActive() },
        MenuEntry(stringResource(R.string.command_run_recent), "Ctrl+R") { quickPick = QuickPickMode.RecentRuns },
        MenuEntry.Divider,
        MenuEntry(stringResource(R.string.command_show_problems)) { panelVisible = true; panelProblems = true },
    )

    // ---- Layout ---------------------------------------------------------------------------
    val explorerPane = @Composable { modifier: Modifier ->
        if (sideView == SideView.Search) {
            SearchPane(
                state = search,
                viewModel = searchVm,
                focusRequest = searchFocusRequest,
                onOpenMatch = { file, match ->
                    editorVm.openAt(file.entry.ref, file.entry.name, file.relativePath, match.line, match.startColumn, match.endColumn)
                    closeDrawer()
                },
                modifier = modifier,
            )
        } else ExplorerPane(
            state = explorer,
            activeFileKey = activeKey,
            viewModel = explorerVm,
            onOpenFile = { row -> openFile(row.entry.ref, row.entry.name, row.relativePath) },
            onOpenFolder = { folderPicker.launch(null) },
            onNewProject = { newProject = true },
            onCloseFolder = explorerVm::closeWorkspace,
            modifier = modifier,
        )
    }

    val workbench = @Composable {
        Column(Modifier.fillMaxSize()) {
            MenuBar(file = fileMenu, edit = editMenu, build = buildMenu)
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
            Row(Modifier.weight(1f)) {
                ActivityBar(
                    explorerSelected = sideOpen && sideView == SideView.Explorer,
                    searchSelected = sideOpen && sideView == SideView.Search,
                    terminalSelected = panelVisible,
                    onExplorer = { toggleExplorer() },
                    onSearch = { toggleSide(SideView.Search) },
                    onTerminal = { toggleTerminal() },
                    onSettings = onOpenSettings,
                )
                if (isTablet && sideBarVisible) {
                    explorerPane(Modifier.width(280.dp).fillMaxHeight())
                    Box(Modifier.width(1.dp).fillMaxHeight().background(colors.border))
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val minPanel = AppSettings.MIN_PANEL_HEIGHT.toFloat()
                    val maxPanel = (maxHeight.value * 0.8f).coerceAtLeast(minPanel)
                    val panelHeight = (draggedPanelHeight ?: storedPanelHeight).coerceIn(minPanel, maxPanel)
                    val maximized = panelVisible && panelMaximized
                    Column(Modifier.fillMaxSize()) {
                        EditorArea(
                            tabs = tabs,
                            activeKey = activeKey,
                            loading = loading,
                            settings = settings,
                            controller = controller,
                            viewModel = editorVm,
                            swipeToSwitchTabs = !isTablet,
                            run = RunButtonState(
                                visible = activeTab?.let(editorVm::canRun) == true,
                                busy = (running && !building) || terminalTabs.any { it.kind == ShellSpec.Kind.Run && it.running },
                                building = building,
                                onBuild = editorVm::buildActive,
                                onRun = { editorVm.runActive() },
                                onStop = editorVm::stopRunning,
                                onRunHere = { editorVm.runActive(RunPlace.ThisDevice) },
                                onRunOnSecondScreen = if (BuildConfig.REMOTE_CONTROL && runner != null) {
                                    { editorVm.runActive(RunPlace.SecondScreen) }
                                } else {
                                    null
                                },
                            ),
                            actions = EditorActions(
                                onGoToLine = { quickPick = QuickPickMode.Line },
                                onGoToSymbol = { quickPick = QuickPickMode.Symbols },
                                onCommandPalette = { quickPick = QuickPickMode.Commands },
                                onLineCommand = lineCommand,
                            ),
                            emptyContent = {
                                if (explorer.workspace == null) {
                                    WelcomePane(
                                        projects = projects,
                                        recent = recent,
                                        onOpenFolder = { folderPicker.launch(null) },
                                        onNewProject = { newProject = true },
                                        onOpen = explorerVm::openWorkspace,
                                        onForget = explorerVm::forget,
                                    )
                                } else {
                                    EmptyEditorHint()
                                }
                            },
                            // Maximized: the editor stays composed (zero height) so its view and state survive.
                            modifier = if (maximized) Modifier.height(0.dp) else Modifier.weight(1f),
                        )
                        if (panelVisible) {
                            if (!maximized) {
                                PanelResizeHandle(
                                    onDrag = { deltaDp -> draggedPanelHeight = (panelHeight - deltaDp).coerceIn(minPanel, maxPanel) },
                                    onDragStopped = {
                                        draggedPanelHeight?.let { height ->
                                            val dp = height.roundToInt()
                                            onUpdateSettings { if (landscape) it.copy(panelHeightLandscapeDp = dp) else it.copy(panelHeightPortraitDp = dp) }
                                        }
                                    },
                                )
                            }
                            TerminalPanel(
                                viewModel = terminalVm,
                                fontSizeSp = settings.terminalFontSizeSp,
                                maximized = maximized,
                                focusRequest = terminalFocusRequest,
                                onToggleMaximized = { toggleMaximizedPanel() },
                                problems = problems,
                                showProblems = panelProblems,
                                onShowProblems = { panelProblems = it },
                                onOpenProblem = editorVm::openProblem,
                                onHide = { panelVisible = false; panelMaximized = false; controller.requestFocus() },
                                onInstallRuntime = { runtimeSheet = false },
                                modifier = if (maximized) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(panelHeight.dp),
                            )
                        }
                    }
                }
            }
            StatusBar(
                runtime = runtime,
                workspaceName = explorer.workspace?.name,
                document = activeTab?.let {
                    StatusDocumentInfo(cursor, it.document.language.displayName, it.document.lineEnding.label, settings.tabSize)
                },
                onRuntimeClick = { runtimeSheet = false },
                onPositionClick = { quickPick = QuickPickMode.Line },
            )
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.activityBar)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Box(Modifier.fillMaxSize().background(colors.editor)) {
            if (isTablet) {
                workbench()
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = drawerState.isOpen,
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerContainerColor = colors.sideBar,
                            drawerShape = RoundedCornerShape(0.dp),
                            modifier = Modifier.width(300.dp),
                        ) { explorerPane(Modifier.fillMaxSize()) }
                    },
                ) { workbench() }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    LaunchedEffect(storedPanelHeight) { draggedPanelHeight = null }
    // Opening or switching a file, or another folder, brings the editor back (as in VS Code).
    LaunchedEffect(Unit) {
        snapshotFlow { activeKey to explorer.workspace?.root }.drop(1).collect { panelMaximized = false }
    }
    // Back returns from the maximized terminal to the editor; the program keeps running.
    BackHandler(enabled = panelVisible && panelMaximized) { focusEditor() }

    // ---- Dialogs --------------------------------------------------------------------------
    runtimeSheet?.let { forRun -> RuntimeSheet(onDismiss = { runtimeSheet = null }, reasonIsRun = forRun) }
    if (newFileDialog) {
        val root = explorer.workspace?.root
        NameDialog(
            title = stringResource(R.string.explorer_new_file),
            confirmLabel = stringResource(R.string.dialog_create),
            onDismiss = { newFileDialog = false },
            onConfirm = { name ->
                newFileDialog = false
                if (root != null) explorerVm.createFile(root, "", name) { row -> openFile(row.entry.ref, row.entry.name, row.relativePath) }
            },
        )
    }
    if (newProject) {
        NewProjectDialog(
            onDismiss = { newProject = false },
            onCreate = { name, template ->
                newProject = false
                explorerVm.createProject(name, template) { ws ->
                    val main = template?.mainFile ?: return@createProject
                    val root = (ws.root as FileRef.Local).path
                    editorVm.open(FileRef.Local(File(root, main).path), main, main)
                }
            },
        )
    }
    confirmClose.firstOrNull()?.let { tab ->
        UnsavedChangesDialog(
            tab = tab,
            onSave = { confirmClose.remove(tab); editorVm.saveAndClose(tab.key) },
            onDiscard = { confirmClose.remove(tab); editorVm.closeDiscarding(tab.key) },
            // Cancel stops the whole "close several tabs" request, as in VS Code.
            onCancel = { confirmClose.clear() },
        )
    }
    quickPick?.let { mode ->
        val hasFile = activeTab != null
        val canComment = activeTab?.document?.language?.lineComment != null
        @Composable
        fun command(title: Int, shortcut: String? = null, enabled: Boolean = true, run: () -> Unit) =
            WorkbenchCommand(stringResource(title), shortcut, enabled, run)
        val commands = listOf(
            command(R.string.command_go_to_file, "Ctrl+P") { quickPick = QuickPickMode.Files },
            command(R.string.command_go_to_line, "Ctrl+G", hasFile) { quickPick = QuickPickMode.Line },
            command(R.string.command_go_to_symbol, "Ctrl+Shift+O", hasFile) { quickPick = QuickPickMode.Symbols },
            command(R.string.command_find_in_files, "Ctrl+Shift+F") { findInFiles() },
            command(R.string.command_find, "Ctrl+F", hasFile) { controller.openSearch() },
            command(R.string.command_replace, "Ctrl+H", hasFile) { controller.openSearch(withReplace = true) },
            command(R.string.command_save, "Ctrl+S", activeTab?.dirty == true) { editorVm.saveActive() },
            command(R.string.command_save_all, "Ctrl+Shift+S", tabs.any { it.dirty }) { editorVm.saveAll() },
            command(R.string.command_build, "Ctrl+F9", canRun) { editorVm.buildActive() },
            command(R.string.command_run, "Ctrl+F10", canRun) { editorVm.runActive() },
            command(R.string.command_build_and_run, "F5", canRun) { editorVm.runActive() },
            command(R.string.command_run_recent, "Ctrl+R") { quickPick = QuickPickMode.RecentRuns },
            command(R.string.command_show_problems) { panelVisible = true; panelProblems = true },
            command(R.string.command_run_on_second_screen, enabled = runner != null) { editorVm.runActive(RunPlace.SecondScreen) },
            command(R.string.command_stop_run, enabled = terminalTabs.any { it.kind == ShellSpec.Kind.Run && it.running }) { editorVm.stopRunning() },
            command(R.string.command_toggle_comment, "Ctrl+/", canComment) { lineCommand(LineCommand.ToggleComment) },
            command(R.string.command_duplicate_line, "Shift+Alt+↓", hasFile) { lineCommand(LineCommand.DuplicateDown) },
            command(R.string.command_move_line_up, "Alt+↑", hasFile) { lineCommand(LineCommand.MoveUp) },
            command(R.string.command_move_line_down, "Alt+↓", hasFile) { lineCommand(LineCommand.MoveDown) },
            command(R.string.command_delete_line, "Ctrl+Shift+K", hasFile) { lineCommand(LineCommand.Delete) },
            command(R.string.command_select_all, "Ctrl+A", hasFile) { controller.selectAll() },
            command(R.string.command_undo, "Ctrl+Z", hasFile) { controller.undo() },
            command(R.string.command_redo, "Ctrl+Y", hasFile) { controller.redo() },
            command(R.string.command_close_editor, "Ctrl+W", hasFile) { activeKey?.let(editorVm::requestClose) },
            command(R.string.command_close_other_editors, enabled = tabs.size > 1) { activeKey?.let(editorVm::closeOthers) },
            command(R.string.command_close_saved_editors, enabled = tabs.isNotEmpty()) { editorVm.closeSaved() },
            command(R.string.command_close_all_editors, enabled = tabs.isNotEmpty()) { editorVm.closeAll() },
            command(R.string.command_reopen_closed, "Ctrl+Shift+T") { editorVm.reopenClosed() },
            command(R.string.command_next_editor, "Ctrl+Tab", tabs.size > 1) { editorVm.nextTab() },
            command(R.string.command_previous_editor, "Ctrl+Shift+Tab", tabs.size > 1) { editorVm.previousTab() },
            command(R.string.command_toggle_explorer, "Ctrl+B") { toggleExplorer() },
            command(R.string.command_toggle_terminal, "Ctrl+`") { toggleTerminal() },
            command(R.string.command_new_terminal) { panelVisible = true; terminalVm.newShell() },
            command(R.string.command_toggle_maximized_panel) { toggleMaximizedPanel() },
            command(R.string.command_focus_terminal) { focusTerminal() },
            command(R.string.command_focus_editor, enabled = hasFile) { focusEditor() },
            command(R.string.command_toggle_maximize_on_run) { onUpdateSettings { it.copy(maximizeTerminalOnRun = !it.maximizeTerminalOnRun) } },
            command(R.string.command_toggle_word_wrap) { onUpdateSettings { it.copy(wordWrap = !it.wordWrap) } },
            command(R.string.command_toggle_line_numbers) { onUpdateSettings { it.copy(lineNumbers = !it.lineNumbers) } },
            command(R.string.command_toggle_whitespace) { onUpdateSettings { it.copy(showWhitespace = !it.showWhitespace) } },
            command(R.string.command_toggle_sticky_scroll) { onUpdateSettings { it.copy(stickyScroll = !it.stickyScroll) } },
            command(R.string.command_toggle_auto_save) {
                onUpdateSettings { it.copy(autoSave = if (it.autoSave == AutoSave.Off) AutoSave.AfterDelay else AutoSave.Off) }
            },
            command(R.string.command_zoom_in, "Ctrl+=") { zoom(1) },
            command(R.string.command_zoom_out, "Ctrl+-") { zoom(-1) },
            command(R.string.command_zoom_reset, "Ctrl+0") { zoom(0) },
            command(R.string.welcome_open_folder) { folderPicker.launch(null) },
            command(R.string.welcome_new_project) { newProject = true },
            command(R.string.explorer_close_folder, enabled = explorer.workspace != null) { explorerVm.closeWorkspace() },
            command(R.string.command_toolchain) { runtimeSheet = false },
            command(R.string.command_open_settings, "Ctrl+,") { onOpenSettings() },
            command(R.string.command_connect_runner) { onOpenRemote() },
            command(R.string.command_disconnect_runner, enabled = runner != null) { editorVm.disconnectRunner() },
            command(R.string.command_swap_roles, enabled = runner != null) { editorVm.swapRoles() },
        )
        // key: reopening in another mode (a command such as "Go to line") starts with that mode's prefix.
        androidx.compose.runtime.key(mode) {
            QuickPick(
                initialMode = mode,
                commands = commands,
                lineCount = if (hasFile) controller.lineCount else 0,
                loadSymbols = editorVm::symbolsOfActive,
                onOpenFile = { file -> openFile(file.entry.ref, file.entry.name, file.relativePath) },
                onGotoLine = { line, column -> controller.gotoLine(line, column) },
                onGotoSymbol = { symbol -> activeTab?.let { controller.reveal(it.document, symbol.line) } },
                onDismiss = { quickPick = null },
                recentRuns = recentRuns,
                onRunRecent = editorVm::runRecent,
            )
        }
    }
}

@Composable
private fun PanelResizeHandle(onDrag: (Float) -> Unit, onDragStopped: () -> Unit) {
    val colors = WorkbenchTheme
    val density = LocalDensity.current
    val label = stringResource(R.string.panel_resize)
    Box(
        Modifier
            .fillMaxWidth()
            .height(12.dp)
            .background(colors.tabBar)
            .semantics { contentDescription = label }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta -> onDrag(with(density) { delta.toDp().value }) },
                onDragStopped = { onDragStopped() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).background(colors.border, RoundedCornerShape(2.dp)))
    }
}

@Composable
private fun EmptyEditorHint() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        ZakomiLogo(size = 72.dp, contentDescription = null)
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.editor_open_hint), color = WorkbenchTheme.textSecondary)
    }
}

@Composable
private fun UnsavedChangesDialog(tab: OpenTab, onSave: () -> Unit, onDiscard: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.editor_unsaved_title, tab.name)) },
        text = { Text(stringResource(R.string.editor_unsaved_message)) },
        confirmButton = {
            TextButton(onClick = onSave) { Text(stringResource(R.string.dialog_save), color = WorkbenchTheme.accentText) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDiscard) { Text(stringResource(R.string.dialog_dont_save), color = WorkbenchTheme.error) }
                TextButton(onClick = onCancel) { Text(stringResource(R.string.dialog_cancel)) }
            }
        },
    )
}

/** Localized snackbar texts. Uses the composition's [Resources] so a language switch applies at once. */
private class EventTexts(private val res: Resources) {
    val runNothing: String get() = res.getString(R.string.run_nothing)
    val saveFolderFirst: String get() = res.getString(R.string.explorer_save_folder_first)
    fun accessLost(folder: String) = res.getString(R.string.explorer_access_lost, folder)
    val regrant: String get() = res.getString(R.string.explorer_regrant)
    fun runNotSupported(language: String) = res.getString(R.string.run_not_supported, language)
    fun fileMissing(name: String) = res.getString(R.string.editor_file_missing, name)
    fun saveFailed(name: String, detail: String) = res.getString(R.string.editor_save_failed, name, detail)
    fun runFailed(name: String, detail: String) = res.getString(R.string.run_failed, name, detail)
    fun runStartedOnRunner(runner: String) = res.getString(R.string.run_started_on_runner, runner)
    fun buildSucceeded(event: EditorEvent.BuildSucceeded) = when {
        event.cached -> res.getString(R.string.build_up_to_date, event.name)
        event.warnings > 0 -> res.getString(R.string.build_succeeded_warnings, event.name, event.warnings, event.seconds)
        else -> res.getString(R.string.build_succeeded, event.name, event.seconds)
    }
    fun buildFailed(event: EditorEvent.BuildFailed) = res.getString(R.string.build_failed, event.name, event.errors)
    fun explorerError(detail: String) = res.getString(R.string.explorer_error, detail)
    fun openFailed(name: String, reason: LoadResult.Reason, detail: String) = when (reason) {
        LoadResult.Reason.TooLarge -> res.getString(R.string.editor_open_too_large, name, (DocumentLoader.MAX_FILE_BYTES / (1024 * 1024)).toInt())
        LoadResult.Reason.Binary -> res.getString(R.string.editor_open_binary, name)
        LoadResult.Reason.NotUtf8 -> res.getString(R.string.editor_open_not_utf8, name)
        LoadResult.Reason.IoError -> res.getString(R.string.editor_open_failed, name, detail)
    }
}

@Composable
private fun rememberEventTexts(): EventTexts {
    val res = LocalResources.current
    return remember(res) { EventTexts(res) }
}
