package tech.zakomi.zakdroid.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tech.zakomi.zakdroid.core.workspace.SessionRestore
import tech.zakomi.zakdroid.core.workspace.Workspace
import tech.zakomi.zakdroid.core.workspace.WorkspaceRepository
import javax.inject.Inject
import javax.inject.Singleton

/** The workspace open in the workbench, shared by the explorer, editor and terminal. */
@Singleton
class WorkspaceSession @Inject constructor(private val repository: WorkspaceRepository) {
    private val _current = MutableStateFlow<Workspace?>(null)
    val current: StateFlow<Workspace?> = _current.asStateFlow()

    private var startupHandled = false
    // Set when the user opens or closes a folder; a slower start-up restore then leaves it alone.
    private var userChanged = false

    suspend fun open(workspace: Workspace) {
        startupHandled = true
        userChanged = true
        show(workspace)
    }

    private suspend fun show(workspace: Workspace) {
        repository.markOpened(workspace)
        repository.lastWorkspaceKey = workspace.id
        _current.value = workspace
    }

    /** Closed on purpose: the next start shows the Welcome page instead of reopening it. */
    fun close() {
        startupHandled = true
        userChanged = true
        repository.lastWorkspaceKey = null
        _current.value = null
    }

    /**
     * Once per process, on start: reopens the folder that was open last time (its tabs are then
     * restored by the editor). Returns the folder if Android no longer grants access to it.
     */
    suspend fun restoreOnStart(): Workspace? {
        if (startupHandled || _current.value != null) return null
        startupHandled = true
        return when (val decision = repository.startupRestore()) {
            is SessionRestore.Startup.Reopen -> {
                if (!userChanged) show(decision.workspace)
                null
            }
            is SessionRestore.Startup.AccessLost -> decision.workspace.takeUnless { userChanged }
            SessionRestore.Startup.Nothing -> null
        }
    }
}
