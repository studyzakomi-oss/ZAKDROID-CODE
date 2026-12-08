package tech.zakomi.zakdroid.core.workspace

import tech.zakomi.zakdroid.core.fs.FileRef

/** A file that was saved and run, for "Run Recent" (Ctrl+R): newest first, at most [LIMIT]. */
data class RecentRun(
    val file: FileRef,
    val name: String,
    val relativePath: String,
    val workspace: Workspace,
    val lastRun: Long,
) {
    companion object {
        const val LIMIT = 20
    }
}
