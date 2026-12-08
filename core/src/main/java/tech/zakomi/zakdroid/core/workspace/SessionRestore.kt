package tech.zakomi.zakdroid.core.workspace

import tech.zakomi.zakdroid.core.data.OpenTabEntity

/**
 * What to reopen after a restart. Pure functions, so they are unit tested on the JVM.
 */
object SessionRestore {

    /** The tabs to reopen, in the saved order, and the one to show. */
    data class TabPlan(val tabs: List<OpenTabEntity>, val activeKey: String?)

    /** Saved tabs ordered by position, without duplicates; the active one, else the first. */
    fun planTabs(saved: List<OpenTabEntity>): TabPlan {
        val tabs = saved.sortedBy { it.position }.distinctBy { it.fileKey }
        val active = tabs.firstOrNull { it.isActive }?.fileKey ?: tabs.firstOrNull()?.fileKey
        return TabPlan(tabs, active)
    }

    /** What the app does on start with the folder that was open when it was last closed. */
    sealed interface Startup {
        /** No folder was open (or it was closed on purpose): show the Welcome page. */
        data object Nothing : Startup
        data class Reopen(val workspace: Workspace) : Startup
        /** The folder still exists in the list, but Android no longer grants access to it. */
        data class AccessLost(val workspace: Workspace) : Startup
    }

    fun startup(lastKey: String?, recent: List<Workspace>, hasAccess: (Workspace) -> Boolean): Startup {
        if (lastKey.isNullOrEmpty()) return Startup.Nothing
        val workspace = recent.firstOrNull { it.id == lastKey } ?: return Startup.Nothing
        return if (hasAccess(workspace)) Startup.Reopen(workspace) else Startup.AccessLost(workspace)
    }

    /**
     * True if one of the persisted SAF grants [grantedTrees] (tree URIs, e.g.
     * `content://…/tree/primary%3ADocs`) covers the document [documentKey]
     * (`content://…/tree/primary%3ADocs/document/…`). A grant for `…/tree/A` does not cover `…/tree/AB`.
     */
    fun safGrantCovers(grantedTrees: List<String>, documentKey: String): Boolean =
        grantedTrees.any { tree ->
            val t = tree.trimEnd('/')
            documentKey == t || documentKey.startsWith("$t/")
        }
}
