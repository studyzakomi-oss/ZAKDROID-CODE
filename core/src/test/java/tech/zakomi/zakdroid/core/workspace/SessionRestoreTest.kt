package tech.zakomi.zakdroid.core.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.zakomi.zakdroid.core.data.OpenTabEntity
import tech.zakomi.zakdroid.core.fs.FileRef

class SessionRestoreTest {
    private fun tab(key: String, position: Int, active: Boolean = false, line: Int = 0, scroll: Int = 0) =
        OpenTabEntity("ws", key, key, key, position, active, line, 0, scroll)

    private val docs = Workspace("Docs", FileRef.Saf("content://p/tree/primary%3ADocs/document/primary%3ADocs"), WorkspaceKind.Saf)
    private val project = Workspace("hello", FileRef.Local("/data/projects/hello"), WorkspaceKind.Internal)

    @Test
    fun tabsComeBackInSavedOrderWithTheActiveOne() {
        val plan = SessionRestore.planTabs(listOf(tab("c", 2), tab("a", 0), tab("b", 1, active = true, line = 41, scroll = 900)))
        assertEquals(listOf("a", "b", "c"), plan.tabs.map { it.fileKey })
        assertEquals("b", plan.activeKey)
        assertEquals(41, plan.tabs[1].cursorLine)
        assertEquals(900, plan.tabs[1].scrollY)
    }

    @Test
    fun withoutAnActiveTabTheFirstIsShown() {
        assertEquals("a", SessionRestore.planTabs(listOf(tab("b", 1), tab("a", 0))).activeKey)
        assertNull(SessionRestore.planTabs(emptyList()).activeKey)
    }

    @Test
    fun duplicateTabsAreOpenedOnce() {
        val plan = SessionRestore.planTabs(listOf(tab("a", 0), tab("a", 3), tab("b", 1)))
        assertEquals(listOf("a", "b"), plan.tabs.map { it.fileKey })
    }

    @Test
    fun lastFolderIsReopenedWhenAccessIsStillGranted() {
        val decision = SessionRestore.startup(docs.id, listOf(project, docs)) { true }
        assertEquals(SessionRestore.Startup.Reopen(docs), decision)
    }

    @Test
    fun revokedFolderIsReportedNotReopened() {
        val decision = SessionRestore.startup(docs.id, listOf(docs)) { false }
        assertEquals(SessionRestore.Startup.AccessLost(docs), decision)
    }

    @Test
    fun nothingIsReopenedAfterTheFolderWasClosedOrForgotten() {
        assertEquals(SessionRestore.Startup.Nothing, SessionRestore.startup(null, listOf(docs)) { true })
        assertEquals(SessionRestore.Startup.Nothing, SessionRestore.startup("", listOf(docs)) { true })
        assertEquals(SessionRestore.Startup.Nothing, SessionRestore.startup(docs.id, listOf(project)) { true })
    }

    @Test
    fun safGrantCoversDocumentsOfItsTreeOnly() {
        val grants = listOf("content://p/tree/primary%3ADocs")
        assertTrue(SessionRestore.safGrantCovers(grants, docs.root.key))
        assertTrue(SessionRestore.safGrantCovers(grants, "content://p/tree/primary%3ADocs/document/primary%3ADocs%2Fmain.c"))
        assertFalse(SessionRestore.safGrantCovers(grants, "content://p/tree/primary%3ADocs2/document/primary%3ADocs2"))
        assertFalse(SessionRestore.safGrantCovers(emptyList(), docs.root.key))
    }
}
