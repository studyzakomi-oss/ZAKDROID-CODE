package tech.zakomi.zakdroid.terminal

/**
 * "Running… (waiting for input?)": a program started by Run that is still running and has
 * printed nothing for [QUIET_MS] is probably waiting for the user to type.
 */
object InputWait {
    const val QUIET_MS = 3_000L

    /** Whether the tab of a [kind] session should show the hint at [now] (ms, any one clock). */
    fun isWaiting(kind: ShellSpec.Kind, running: Boolean, lastOutputAt: Long, now: Long): Boolean =
        kind == ShellSpec.Kind.Run && running && now - lastOutputAt >= QUIET_MS
}
