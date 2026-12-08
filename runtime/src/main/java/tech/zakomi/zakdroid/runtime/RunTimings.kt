package tech.zakomi.zakdroid.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the time of one Build or Run went, in milliseconds (null = step not done).
 * [cached]: the compiler was skipped because the binary was current.
 */
data class RunTiming(
    val file: String,
    val action: Action,
    val stageMs: Long? = null,
    val prootStartMs: Long? = null,
    val compileMs: Long? = null,
    val linkMs: Long? = null,
    val programStartMs: Long? = null,
    val totalMs: Long? = null,
    val cached: Boolean = false,
    val failed: Boolean = false,
) {
    enum class Action { Build, Run }

    /** One line for the diagnostics report, e.g. "Run main.c: stage 12 ms · PRoot start 410 ms · …". */
    fun describe(): String = buildString {
        append(action.name).append(' ').append(file).append(':')
        val parts = buildList {
            stageMs?.let { add("save+stage $it ms") }
            prootStartMs?.let { add("PRoot start $it ms") }
            if (cached) add("compile+link skipped (cached)")
            compileMs?.let { add("compile $it ms") }
            linkMs?.let { add("link $it ms") }
            programStartMs?.let { add("program start $it ms after tap") }
            totalMs?.let { add("total $it ms") }
            if (failed) add("FAILED")
        }
        append(' ').append(parts.joinToString(" · "))
    }
}

/** The latest Build and Run timings (newest first), shown on the diagnostics screen. */
@Singleton
class RunTimings @Inject constructor() {
    private val _entries = MutableStateFlow<List<RunTiming>>(emptyList())
    val entries: StateFlow<List<RunTiming>> = _entries

    fun add(timing: RunTiming) = _entries.update { (listOf(timing) + it).take(MAX) }

    /** Replaces the newest entry for the same file and action (e.g. once the program has started). */
    fun amendLatest(file: String, action: RunTiming.Action, change: (RunTiming) -> RunTiming) = _entries.update { list ->
        val i = list.indexOfFirst { it.file == file && it.action == action }
        if (i < 0) list else list.toMutableList().also { it[i] = change(it[i]) }
    }

    private companion object {
        const val MAX = 20
    }
}
