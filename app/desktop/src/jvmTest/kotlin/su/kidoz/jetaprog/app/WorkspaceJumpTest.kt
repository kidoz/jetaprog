package su.kidoz.jetaprog.app

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceJumpTest {
    private val file = fileJump("/first", "/first/src/SessionRegistry.kt")
    private val peer = fileJump("/second", "/second/src/SessionRegistry.kt")
    private val shell =
        JumpItem(JumpTarget("/first", JumpKind.TERMINAL, "id"), "Build", status = "Running", active = true)
    private val tree =
        JumpItem(
            JumpTarget("/first", JumpKind.WORKTREE, "/review"),
            "Work",
            "fix/prompt",
            "Needs you",
            attention = true,
        )
    private val items = listOf(file, peer, shell, tree, file)

    @Test
    fun fuzzyWordsIncludeBranchStatusAndProjectWithoutDuplicateTargets() {
        val history = JumpHistory()
        assertEquals(listOf(peer), rankJumps(items, "second srK", history))
        assertEquals(listOf(tree), rankJumps(items, "fix/p Needs", history))
        assertEquals(listOf(shell), rankJumps(items, "term run", history))
        assertEquals(listOf(tree, shell, file, peer), rankJumps(items, "", history))
        assertTrue(rankJumps(items, "unrelated", history).isEmpty())
        val root = "/tmp/scratch/kit/repo"
        val project = JumpItem(JumpTarget(root, JumpKind.PROJECT), "repo", root)
        val task = fileJump(root, "$root/TaskRunner.kt")
        assertEquals(listOf(task), rankJumps(listOf(project, task), "repo tskr", history))
    }

    @Test
    fun pinsAndHistoryAreBoundedAndDoNotResurrectClosedTasks() {
        val history =
            JumpHistory()
                .visit(peer.target)
                .visit(file.target)
                .visit(peer.target)
                .toggle(shell.target)
        assertEquals(listOf(peer.target, file.target), history.recent)
        assertEquals(listOf(shell, peer, file, tree), rankJumps(items, "", history))
        assertEquals(listOf(peer, file, tree), rankJumps(items - shell, "", history))
        assertTrue(history.toggle(shell.target).favorites.isEmpty())
        val many = (1..60).fold(history) { h, n -> h.visit(JumpTarget("/$n", JumpKind.PROJECT)) }
        assertEquals(40, many.recent.size)
        assertEquals("/60", many.recent.first().project)
    }

    @Test
    fun savedIdentityFindsTheSameDormantTerminalAfterRestart() =
        runBlocking {
            val root = createTempDirectory("workspace-jump").toFile()

            fun store() = WorkspaceRecoveryStore(root.path, JvmFileSystem(), root)
            val model = TerminalViewModel(root.path)
            try {
                val location = TerminalLocation(root.path, "Deploy")
                val target = JumpTarget(root.path, JumpKind.TERMINAL, location.navigationId)
                val history = JumpHistory().toggle(target).visit(target)
                val before = store()
                before.state.value = WorkspaceRecovery(terminals = TerminalLocations(listOf(location)), jumps = history)
                assertTrue(before.save())
                val after = store()
                after.load()
                val recovered = after.state.value
                assertEquals(history, recovered.jumps)
                model.restore(recovered.terminals)
                val tab = checkNotNull(model.state.value.activeTab)
                assertEquals(target.key, tab.navigationId)
                assertFalse(tab.isRunning)
                assertEquals(recovered.terminals, model.state.value.locations())
            } finally {
                model.dispose()
                root.deleteRecursively()
            }
        }
}
