package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.WorktreeLeftovers
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Closing a worktree session: what its folder holds decides whether the folder goes, and a
 * worktree whose folder stays is one to open again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentSessionHostCloseTest {
    private val dispatcher = StandardTestDispatcher()
    private val directory = Files.createTempDirectory("jetaprog-host-close").toFile()
    private val mainPath = File(directory, "main").apply { mkdirs() }.path
    private val tree = AgentWorktree(File(directory, "linked").apply { mkdirs() }.path, "jetaprog/a1b2c3d4")
    private val fileSystem = JvmFileSystem()
    private val hosts = mutableListOf<AgentSessionHost>()

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun cleanup() {
        hosts.forEach { it.dispose() }
        dispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
        directory.deleteRecursively()
    }

    @Test
    fun aWorktreeWithNothingMainLacksIsRemovedAsItCloses() =
        runTest {
            val (host, removed) = host(leftovers = WorktreeLeftovers(files = 0, commits = 0))

            val outcome = host.requestClose(tree.path)

            assertEquals(WorktreeClose.Removed(), outcome)
            assertTrue(host.worktrees.value.isEmpty())
            assertEquals(listOf(tree), removed)
            assertNull(host.closeQuestion.value, "nothing was asked")
        }

    @Test
    fun aWorktreeWithChangesWaitsForTheUser() =
        runTest {
            val (host, removed) = host(leftovers = WorktreeLeftovers(files = 3, commits = 0))

            assertNull(host.requestClose(tree.path))
            assertEquals(WorktreeCloseQuestion(tree, 3), host.closeQuestion.value)
            assertEquals(1, host.worktrees.value.size, "the session stays open")
            assertTrue(removed.isEmpty())

            host.dismissClose()
            assertNull(host.closeQuestion.value)
            assertEquals(1, host.worktrees.value.size, "withdrawing the question closes nothing")

            host.requestClose(tree.path)
            assertEquals(WorktreeClose.Removed(), host.answerClose(remove = true))
            assertTrue(host.worktrees.value.isEmpty())
            assertEquals(listOf(tree), removed)
        }

    @Test
    fun keepingTheFolderOnlyEndsTheSession() =
        runTest {
            val (host, removed) = host(leftovers = WorktreeLeftovers(files = 2, commits = 0))
            host.requestClose(tree.path)

            assertEquals(WorktreeClose.Kept(), host.answerClose(remove = false))

            assertTrue(host.worktrees.value.isEmpty())
            assertTrue(removed.isEmpty())
            assertNull(host.answerClose(remove = true), "no question is left to answer")
        }

    @Test
    fun aBranchWithCommitsStaysWhenItsWorktreeIsRemoved() =
        runTest {
            val (host, _) = host(leftovers = WorktreeLeftovers(files = 0, commits = 2), branchRemoved = false)

            assertEquals(WorktreeClose.Removed(branchKept = tree.branch), host.requestClose(tree.path))
        }

    @Test
    fun whenGitCannotTellTheFolderStays() =
        runTest {
            val (host, removed) = host(leftovers = null)

            assertEquals(WorktreeClose.Kept(), host.requestClose(tree.path))

            assertTrue(host.worktrees.value.isEmpty())
            assertTrue(removed.isEmpty())
        }

    @Test
    fun aFolderThatCannotBeRemovedIsReported() =
        runTest {
            val (host, _) = host(removalError = "it is locked")

            assertEquals(WorktreeClose.Kept("it is locked"), host.requestClose(tree.path))

            assertTrue(host.worktrees.value.isEmpty(), "the session closed all the same")
        }

    @Test
    fun closingAsksNothingOfAMissingWorktreeOrAClosedHost() =
        runTest {
            val (host, removed) = host()

            assertNull(host.requestClose("/a/path/no/session/edits"))
            host.shutdown()
            assertNull(host.requestClose(tree.path))
            assertTrue(removed.isEmpty())
        }

    @Test
    fun anOpenWorktreeIsNotOneToOpenAgain() =
        runTest {
            val (host, _) = host(listing = listOf(tree))
            advanceUntilIdle()

            assertTrue(host.keptWorktrees.value.isEmpty(), "its session is open")
        }

    @Test
    fun keepingAFolderPutsTheWorktreeInTheListOfThoseToOpenAgain() =
        runTest {
            val (host, _) = host(listing = listOf(tree), leftovers = WorktreeLeftovers(files = 2, commits = 0))
            advanceUntilIdle()
            host.requestClose(tree.path)

            assertEquals(WorktreeClose.Kept(), host.answerClose(remove = false))

            assertEquals(listOf(AgentKeptWorktree(tree, filesNotInMain = 2)), host.keptWorktrees.value)
        }

    @Test
    fun openingAKeptWorktreeTakesItFromTheListAndShowsIt() =
        runTest {
            val keptTree = AgentWorktree(File(directory, "kept").apply { mkdirs() }.path, "jetaprog/b2c3d4e5")
            val (host, _) = host(listing = listOf(keptTree), leftovers = WorktreeLeftovers(files = 1, commits = 0))
            advanceUntilIdle()
            assertEquals(listOf(AgentKeptWorktree(keptTree, filesNotInMain = 1)), host.keptWorktrees.value)

            host.attach(keptTree)
            advanceUntilIdle()

            assertTrue(host.keptWorktrees.value.isEmpty())
            assertEquals(keptTree.path, host.active.value.state.value.workspacePath)
        }

    @Test
    fun theSameFolderCountsAsOpenUnderEitherSpelling() =
        runTest {
            // Git may print a path with another spelling than the one the session was opened with.
            val (host, _) = host(listing = listOf(tree.copy(path = tree.path + "/.")))
            advanceUntilIdle()

            assertTrue(host.keptWorktrees.value.isEmpty())
        }

    /** A host with [tree] open, whose Git lists [listing], reports [leftovers] and removes as told here. */
    private fun host(
        leftovers: WorktreeLeftovers? = WorktreeLeftovers(files = 0, commits = 0),
        branchRemoved: Boolean = true,
        removalError: String? = null,
        listing: List<AgentWorktree> = emptyList(),
    ): Pair<AgentSessionHost, MutableList<AgentWorktree>> {
        val removed = mutableListOf<AgentWorktree>()
        val host =
            AgentSessionHost(
                main = model(mainPath),
                openWorktree = { model(it.path) },
                leftoversOf = { leftovers },
                removeWorktree = { worktree ->
                    removed += worktree
                    if (removalError == null) {
                        Result.success(branchRemoved)
                    } else {
                        Result.failure(IllegalStateException(removalError))
                    }
                },
                listWorktrees = { listing },
            ).also { hosts += it }
        host.attach(tree)
        return host to removed
    }

    private fun model(path: String): AgentSessionViewModel =
        AgentSessionViewModel(
            path,
            fileSystem,
            transportFactory = { error("Closing a worktree must not launch an agent") },
            discoverAgents = { emptyList() },
            discoverCatalog = { emptyList() },
        )
}
