package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.viewmodel.WorktreeClose
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The words of closing a worktree: its question, the tab's name for it, and how its folder ended. */
class AgentWorktreeCloseDialogTest {
    private val tree = AgentWorktree("/project-a1b2c3d4", "jetaprog/a1b2c3d4")

    @Test
    fun theQuestionCountsTheFiles() {
        assertEquals(
            "1 file has changes that are not in Main. Removing the worktree loses them.",
            worktreeCloseMessage(files = 1),
        )
        assertEquals(
            "3 files have changes that are not in Main. Removing the worktree loses them.",
            worktreeCloseMessage(files = 3),
        )
    }

    @Test
    fun theWorktreeIsNamedAsItsTabIs() {
        assertEquals("a1b2c3d4", worktreeName(tree))
        assertEquals("a1b2c3d4", worktreeName(AgentWorktree("/elsewhere/a1b2c3d4", branch = "")))
    }

    @Test
    fun aRemovedWorktreeIsAnnounced() {
        val removed = worktreeCloseNotice("a1b2c3d4", WorktreeClose.Removed())
        assertEquals(NotificationSeverity.SUCCESS, removed?.severity)
        assertEquals("Worktree a1b2c3d4 removed", removed?.title)
        assertNull(removed?.message)

        val withBranch = worktreeCloseNotice("a1b2c3d4", WorktreeClose.Removed(branchKept = tree.branch))
        assertEquals("Worktree a1b2c3d4 removed", withBranch?.title)
        assertEquals("Its branch jetaprog/a1b2c3d4 was kept: it has commits Main does not have.", withBranch?.message)
    }

    @Test
    fun aKeptFolderComesWithAPointerAndAFailedRemovalWithAWarning() {
        val kept = worktreeCloseNotice("a1b2c3d4", WorktreeClose.Kept())
        assertEquals(NotificationSeverity.INFO, kept?.severity)
        assertEquals("Worktree a1b2c3d4 kept", kept?.title)
        assertEquals("Its session opens again from the folder button in the strip.", kept?.message)

        val failed = worktreeCloseNotice("a1b2c3d4", WorktreeClose.Kept("it is locked"))
        assertEquals(NotificationSeverity.WARNING, failed?.severity)
        assertEquals("Worktree a1b2c3d4 closed, but its folder stayed", failed?.title)
        assertEquals("it is locked", failed?.message)
    }

    @Test
    fun nothingIsSaidWhileTheUserStillHasToAnswer() {
        assertNull(worktreeCloseNotice("a1b2c3d4", null))
    }
}
