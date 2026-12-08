package tech.zakomi.zakdroid.runtime

import kotlinx.coroutines.flow.StateFlow
import tech.zakomi.zakdroid.terminal.ShellSpec

/**
 * The toolchain environment. The `full` flavor provides a local PRoot + Alpine
 * runtime; Phase 4's `play` flavor provides a remote (SSH) one behind the same API.
 */
interface RuntimeManager {
    val state: StateFlow<RuntimeState>

    /** Human-readable description, e.g. "Alpine Linux 3.24.3 (aarch64) · PRoot 5.1.107.101". */
    val description: String

    /** Packages installed by [install]. */
    val packages: List<String>

    /** Installer log of the latest and previous run (for diagnostics), or null if none. */
    fun installLog(): String?

    /**
     * Starts the install, or resumes a cancelled/failed one from its last completed step.
     * Ignored while a run is active or stopping (see [acceptsInstallRequest]).
     */
    fun install()

    fun cancel()

    /** Re-applies configuration and reinstalls missing or broken packages. Keeps user files. */
    fun repair()

    /** Deletes the Linux system and installs it again. Projects in /home/user are kept. */
    fun reinstall()

    /** An interactive login shell. Requires [RuntimeState.Ready]. */
    fun shell(title: String, guestWorkDir: String): ShellSpec

    /**
     * Compiles and links (C/C++) or syntax-checks (Python) [target] without running it.
     * The compiler is skipped when the last successful build of the same inputs is current
     * (see [BuildCache]). Requires [RuntimeState.Ready].
     */
    suspend fun build(target: RunTarget): BuildResult

    /** True if Run can start [target] without building it first. */
    suspend fun isBuilt(target: RunTarget): Boolean

    /**
     * Starts [target] in a terminal: the built binary (C/C++, see [build]) or `python3 -u`.
     * Prints the exit code and execution time. Requires [RuntimeState.Ready].
     */
    fun run(target: RunTarget): RunLaunch
}

/** Result of [RuntimeManager.build]. [output] is the compiler output without timing markers. */
data class BuildResult(
    val success: Boolean,
    val cached: Boolean,
    val problems: List<Problem>,
    val output: String,
    val timing: RunTiming,
)

/**
 * A program started by [RuntimeManager.run]. [programStarted] waits until the program is about
 * to start and returns the device uptime (ms, as SystemClock.elapsedRealtime) at that moment,
 * or null if it did not start within a minute.
 */
class RunLaunch(val spec: ShellSpec, val programStarted: suspend () -> Long?)
