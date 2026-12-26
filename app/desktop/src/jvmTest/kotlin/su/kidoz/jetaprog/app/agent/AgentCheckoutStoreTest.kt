package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real Git fixtures validate membership; no agent process or user checkout is involved. */
class AgentCheckoutStoreTest {
    private val directory = Files.createTempDirectory("jetaprog-checkout-tabs").toFile().canonicalFile
    private val main = File(directory, "main project").apply { mkdirs() }
    private val linked = File(directory, "linked workspace")
    private val executor = JvmProcessExecutor()
    private val store = AgentCheckoutStore(JvmFileSystem(), executor, main.path)

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun multipleSavedTabsShareOneRepositoryListingButValidateEachTargetAndReloadFreshly() =
        runTest {
            initializePair()
            val nested = main.resolve("nested project").apply { mkdir() }
            val second = directory.resolve("second tree")
            git(main, "worktree", "add", "-b", "jetaprog/second", second.path)
            val calls = mutableListOf<ProcessConfig>()
            val recording =
                object : ProcessExecutor by executor {
                    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
                        calls += config
                        return executor.executeRaw(config)
                    }
                }
            val nestedStore = AgentCheckoutStore(JvmFileSystem(), recording, nested.path)
            val tabs = listOf(AgentWorktree(linked.path, "task"), AgentWorktree(second.path, "jetaprog/second"))
            nestedStore.save(AgentCheckoutState(worktrees = tabs, activeWorktreePath = second.path))
            val restored = nestedStore.load().getOrThrow()!!
            assertEquals(tabs, restored.allWorktrees())
            assertEquals(second.path, restored.activeWorktreePath)
            assertEquals(1, calls.count { "--show-toplevel" in it.command })
            assertEquals(1, calls.count { "list" in it.command })
            assertEquals(
                listOf(nested.path, linked.path, second.path),
                calls.filter { "--git-common-dir" in it.command }.map { it.workingDirectory },
            )

            val launcher = GitAgentWorktreeLauncher(executor, JvmFileSystem())
            assertEquals(listOf(tabs.last()), launcher.list(nested.path).getOrThrow())
            assertEquals(listOf(tabs.last()), launcher.list(linked.path).getOrThrow())
            git(second, "switch", "-c", "another-task")
            val reloaded = nestedStore.load().getOrThrow()!!
            assertEquals("another-task", reloaded.allWorktrees().last().branch)
            assertEquals(2, calls.count { "list" in it.command })
        }

    @Test
    fun reopensExistingWorktreeAndTracksItsCurrentBranchAndActiveTab() =
        runTest {
            initializePair()
            val tree = AgentWorktree(linked.path, "task")
            val saved =
                AgentCheckoutState(
                    worktree = tree,
                    worktreeActive = true,
                    worktrees = listOf(tree),
                    activeWorktreePath = tree.path,
                )
            store.save(saved)
            assertEquals(saved, store.load().getOrThrow())
            git(linked, "switch", "-c", "renamed-task")
            val restored = store.load().getOrThrow()!!
            assertEquals("renamed-task", restored.worktree!!.branch)
            assertTrue(restored.worktreeActive)
            store.save(restored.copy(worktreeActive = false, activeWorktreePath = null))
            assertFalse(store.load().getOrThrow()!!.worktreeActive)
            git(linked, "switch", "--detach")
            assertEquals(
                "detached HEAD",
                store
                    .load()
                    .getOrThrow()!!
                    .worktree!!
                    .branch,
            )
        }

    @Test
    fun missingAndReplacedWorktreesAreRejectedWithoutRecreation() =
        runTest {
            initializePair()
            store.save(AgentCheckoutState(AgentWorktree(linked.path, "task"), true))
            linked.deleteRecursively()
            assertTrue(store.load().isFailure)
            assertFalse(linked.exists())
            linked.mkdirs()
            git(linked, "init")
            assertTrue(store.load().isFailure)
            assertFalse(File(linked, "fixture.txt").exists())
        }

    @Test
    fun mainCheckoutUnregisteredRepositoryAndCopiedConfigurationAreRejected() =
        runTest {
            initializePair()
            store.save(AgentCheckoutState(AgentWorktree(main.path, "main"), true))
            assertTrue(store.load().isFailure)
            val unrelated = File(directory, "unrelated").apply { mkdirs() }
            git(unrelated, "init")
            store.save(AgentCheckoutState(AgentWorktree(unrelated.path, "main"), true))
            assertTrue(store.load().isFailure)
            store.save(AgentCheckoutState(AgentWorktree(linked.path, "task"), true))
            File(unrelated, ".jetaprog").mkdirs()
            File(main, ".jetaprog/agent-checkouts.json").copyTo(File(unrelated, ".jetaprog/agent-checkouts.json"))
            assertTrue(AgentCheckoutStore(JvmFileSystem(), executor, unrelated.path).load().isFailure)
        }

    @Test
    fun freshProjectsNeedNoGitAndCorruptCurrentFileCanUseTheBackup() =
        runTest {
            assertNull(store.load().getOrThrow())
            initializePair()
            val tree = AgentWorktree(linked.path, "task")
            val previous =
                AgentCheckoutState(
                    worktree = tree,
                    worktreeActive = true,
                    worktrees = listOf(tree),
                    activeWorktreePath = tree.path,
                )
            store.save(previous)
            store.save(previous.copy(worktreeActive = false, activeWorktreePath = null))
            File(main, ".jetaprog/agent-checkouts.json").writeText("{broken")
            assertEquals(previous, store.load().getOrThrow())
            File(main, ".jetaprog/agent-checkouts.json.bak").writeText("{broken")
            assertTrue(store.load().isFailure)
        }

    @Test
    fun namedWorktreeUsesThePreviewedCommitAndRestoresItsLabel() =
        runTest {
            initializePair()
            val launcher = GitAgentWorktreeLauncher(executor, JvmFileSystem()) { "testtask" }
            main.resolve("after.txt").writeText("main only")
            git(main, "add", "after.txt")
            git(
                main,
                "-c",
                "user.name=Test",
                "-c",
                "user.email=t@example.org",
                "-c",
                "commit.gpgsign=false",
                "commit",
                "-m",
                "later",
            )
            val plan = launcher.prepare(main.path).getOrThrow()
            val tree = launcher.createNamed(main.path, plan, "refs/heads/task", "  Tax rules  ").getOrThrow()
            assertEquals("Tax rules", tree.taskName)
            assertEquals("jetaprog/testtask", tree.branch)
            assertFalse(File(tree.path, "after.txt").exists())
            store.save(AgentCheckoutState(worktrees = listOf(tree)))
            assertEquals(
                tree,
                store
                    .load()
                    .getOrThrow()
                    ?.allWorktrees()
                    ?.single(),
            )
        }

    @Test
    fun changingGitHubOriginPreventsCreatingTheWrongIssueTask() =
        runTest {
            initializePair()
            git(main, "remote", "add", "origin", "https://github.com/acme/other.git")
            val launcher = GitAgentWorktreeLauncher(executor, JvmFileSystem())
            val issue = GitHubIssue(42, "Task", "https://github.com/acme/demo/issues/42", "OPEN")
            val plan = launcher.prepare(main.path).getOrThrow().copy(issue = issue)
            assertTrue(launcher.createNamed(main.path, plan, "HEAD", "Task").isFailure)
            assertFalse(File(plan.tree.path).exists())
        }

    @Test
    fun movingBaseRefInvalidatesPreviewBeforeCreation() =
        runTest {
            initializePair()
            val launcher = GitAgentWorktreeLauncher(executor, JvmFileSystem())
            val plan = launcher.prepare(main.path).getOrThrow()
            git(
                main,
                "-c",
                "user.name=Test",
                "-c",
                "user.email=t@example.org",
                "-c",
                "commit.gpgsign=false",
                "commit",
                "--allow-empty",
                "-m",
                "advance",
            )
            assertTrue(launcher.createNamed(main.path, plan, "HEAD", "New task").isFailure)
            assertFalse(File(plan.tree.path).exists())
            assertTrue(launcher.createNamed(main.path, plan, "refs/remotes/origin/main", "other").isFailure)
        }

    private suspend fun initializePair() {
        git(main, "init", "-b", "main")
        git(
            main,
            "-c",
            "user.name=Fixture",
            "-c",
            "user.email=fixture@example.invalid",
            "-c",
            "commit.gpgsign=false",
            "commit",
            "--allow-empty",
            "-m",
            "fixture",
        )
        git(main, "worktree", "add", "-b", "task", linked.path)
    }

    private suspend fun git(
        directory: File,
        vararg arguments: String,
    ) {
        val result = executor.execute(listOf("git") + arguments, workingDirectory = directory.path).getOrThrow()
        check(result.isSuccess) { result.stderr }
    }
}
