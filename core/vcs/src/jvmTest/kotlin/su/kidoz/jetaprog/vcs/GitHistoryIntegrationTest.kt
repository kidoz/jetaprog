package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitHistoryIntegrationTest {
    private val dir = Files.createTempDirectory("jetaprog-history").toFile()
    private val executor = JvmProcessExecutor()
    private val git = DefaultGitService(executor, dir.path)
    private val reader = GitRepoInfoReader(dir.path)

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private suspend fun command(vararg args: String) {
        val result = executor.execute(listOf("git", *args), workingDirectory = dir.path).getOrThrow()
        assertTrue(result.isSuccess, result.stderr)
    }

    private suspend fun diverge(conflict: Boolean = false): GitBranch {
        command("init", "--initial-branch=main")
        command("config", "user.name", "Test")
        command("config", "user.email", "test@example.com")
        command("config", "commit.gpgSign", "false")
        command("config", "color.ui", "always")
        assertTrue(git.history(10).getOrThrow().isEmpty())
        change("shared", "root")
        assertTrue(git.createBranch("feature/api").isSuccess)
        change(if (conflict) "shared" else "api", "feature")
        command("update-ref", "refs/remotes/origin/api", "HEAD")
        command("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/api")
        assertTrue(git.checkout("main").isSuccess)
        change("shared", "main")
        return reader.read()!!.branches.single { !it.isCurrent }
    }

    private suspend fun change(
        path: String,
        message: String,
    ) {
        dir.resolve(path).writeText("$message\n")
        git.stage(listOf(path)).getOrThrow()
        assertTrue(git.commit(message).isSuccess)
    }

    @Test
    fun duplicateBranchRequiresExplicitOverwriteAndKeepsWorkingChanges() =
        runTest {
            val feature = diverge()
            val before = requireNotNull(reader.read())
            dir.resolve("shared").writeText("staged")
            command("add", "shared")
            dir.resolve("shared").writeText("in progress")
            assertTrue(git.createBranch(feature.name).isFailure)
            assertEquals(before.branches, reader.read()!!.branches)

            assertTrue(git.overwriteBranch(feature).getOrThrow().isNotBlank())
            val after = requireNotNull(reader.read())
            assertEquals(feature.name, after.currentBranch)
            assertEquals(before.headSha, after.branches.single { it.isCurrent }.sha)
            assertEquals(before.remoteBranches, after.remoteBranches)
            assertEquals("in progress", dir.resolve("shared").readText())
            assertTrue(git.diff("shared", staged = true).getOrThrow().contains("+staged"))
        }

    @Test
    fun overwriteRejectsCurrentRemoteAndChangedBranches() =
        runTest {
            val feature = diverge()
            val before = requireNotNull(reader.read())
            assertTrue(git.overwriteBranch(before.branches.single { it.isCurrent }).isFailure)
            assertTrue(git.overwriteBranch(before.remoteBranches.single()).isFailure)
            command("branch", "-f", feature.name, "HEAD~1")
            assertTrue(git.overwriteBranch(feature).isFailure)
            assertEquals("main", reader.read()!!.currentBranch)
            command("diff", "--exit-code", "HEAD~1", feature.fullRef)
        }

    @Test
    fun overwriteLeavesBranchInAnotherWorktreeIntact() =
        runTest {
            val feature = diverge()
            command("worktree", "add", "linked", feature.name)
            assertTrue(git.overwriteBranch(feature).isFailure)
            val after = requireNotNull(reader.read())
            assertEquals("main", after.currentBranch)
            assertEquals(feature, after.branches.single { it.name == feature.name })
        }

    @Test
    fun pushOnlySendsReviewedCommitsAndProtectsUnseenRemoteChanges() =
        runTest {
            diverge()
            assertTrue(git.previewPush().isFailure)
            val bare = dir.resolve("remote.git").path
            command("init", "--bare", bare)
            command("remote", "add", "origin", bare)
            val initial = git.previewPush().getOrThrow()
            assertNull(initial.remoteTip)
            assertTrue(git.pushReviewed(initial, force = true).isFailure)
            assertTrue(git.pushReviewed(initial, force = false).getOrThrow().isNotBlank())
            command("branch", "--set-upstream-to=origin/main")
            val original = git.previewPush().getOrThrow()
            assertEquals(0, original.outgoing)
            change("new", "outgoing")
            val plan = git.previewPush().getOrThrow()
            assertEquals("origin/main", plan.destination)
            assertEquals(listOf("outgoing"), plan.commits.map { it.message })
            assertTrue(git.pushReviewed(original, force = true).isFailure)
            assertTrue(git.pushReviewed(plan, force = false).getOrThrow().isNotBlank())
            command("reset", "--soft", "HEAD~1")
            assertTrue(git.commit("amended history").getOrThrow().isNotBlank())
            val rewrite = git.previewPush().getOrThrow()
            assertEquals(1, rewrite.remoteOnly)
            assertTrue(git.pushReviewed(rewrite, force = false).isFailure)
            // Change the server without updating the local tracking ref.
            command("--git-dir=$bare", "update-ref", "refs/heads/main", requireNotNull(original.remoteTip))
            assertTrue(git.pushReviewed(rewrite, force = true).isFailure)
            command("--git-dir=$bare", "update-ref", "refs/heads/main", requireNotNull(rewrite.remoteTip))
            assertTrue(git.pushReviewed(rewrite, force = true).getOrThrow().isNotBlank())
            val result = git.previewPush().getOrThrow()
            assertEquals(rewrite.commits.first().hash, result.remoteTip)
            assertEquals(0, result.outgoing)
        }

    @Test
    fun allBranchesAndScopedAncestryIncludeOrderedMergeParents() =
        runTest {
            val feature = diverge()
            val remote = reader.read()!!.remoteBranches.single()
            assertEquals("origin/api", remote.name)
            val history = git.history(10).getOrThrow()
            val older = git.history(1, remote, offset = 1).getOrThrow()
            assertEquals("root", older.single().message)
            assertEquals(setOf("root", "main", "feature"), history.map { it.message }.toSet())
            assertEquals(listOf("feature", "root"), git.history(10, remote).getOrThrow().map { it.message })
            val main = history.single { it.message == "main" }
            assertTrue(git.integrate(GitIntegration.MERGE, "main", feature).isSuccess)
            val merged = git.history(1).getOrThrow().single()
            assertEquals(listOf(main.hash, feature.sha), merged.parents)
            assertTrue(merged.refs.contains("main"))
            assertEquals(
                listOf("api"),
                git
                    .commitDetails(merged.hash)
                    .getOrThrow()
                    .files
                    .map { it.path },
            )
            assertTrue(git.commitFileDiff(merged.hash, "api").getOrThrow().contains("+feature"))
        }

    @Test
    fun rebaseReplaysCurrentBranchAndRejectsChangedCheckoutAndDirtyFiles() =
        runTest {
            val feature = diverge()
            assertTrue(git.integrate(GitIntegration.REBASE, "other", feature).isFailure)
            assertTrue(git.integrate(GitIntegration.REBASE, "main", feature.copy(sha = "stale")).isFailure)
            dir.resolve("shared").writeText("dirty")
            assertTrue(git.integrate(GitIntegration.REBASE, "main", feature).isFailure)
            assertEquals("dirty", dir.resolve("shared").readText())
            dir.resolve("shared").writeText("main\n")
            assertTrue(git.integrate(GitIntegration.REBASE, "main", feature).isSuccess)
            val commits = git.history(10).getOrThrow()
            assertEquals(listOf("main", "feature", "root"), commits.map { it.message })
            assertEquals(listOf(feature.sha), commits.first().parents)
            assertEquals("main", reader.read()!!.currentBranch)
        }

    @Test
    fun planCanReorderFixupAndDropWithoutExecutingSubjectText() =
        runTest {
            val feature = diverge()
            change("other", "other")
            change("extra", "extra")
            change("drop", "drop")
            val plan = git.planRebase("main", feature).getOrThrow()
            val (one, two, three) = plan.steps
            val four = plan.steps.last()
            val edited =
                plan.copy(
                    steps =
                        listOf(
                            two,
                            one,
                            three.copy(action = RebaseAction.FIXUP),
                            four.copy(action = RebaseAction.DROP),
                        ),
                )
            assertTrue(git.startRebase(plan.copy(steps = listOf(one))).isFailure)
            assertTrue(git.startRebase(edited).getOrThrow().isNotBlank())
            assertEquals(listOf("main", "other", "feature", "root"), git.history(10).getOrThrow().map { it.message })
            assertTrue(dir.resolve("extra").isFile)
            assertTrue(!dir.resolve("drop").exists())
        }

    @Test
    fun refusesStalePlansAndSquashesMessages() =
        runTest {
            val feature = diverge()
            val stale = git.planRebase("main", feature).getOrThrow()
            change("second", "second")
            assertTrue(git.startRebase(stale).isFailure)
            val plan = git.planRebase("main", feature).getOrThrow()
            val edited =
                plan.copy(
                    steps = listOf(plan.steps.first(), plan.steps.last().copy(action = RebaseAction.SQUASH)),
                )
            assertTrue(git.startRebase(edited).isSuccess)
            assertTrue("second" in git.headCommitMessage().getOrThrow())
            assertEquals(3, git.history(10).getOrThrow().size)
        }

    @Test
    fun customShortMarkersRequireExternalResolution() =
        runTest {
            val feature = diverge(conflict = true)
            dir.resolve(".gitattributes").writeText("shared conflict-marker-size=5\n")
            assertTrue(git.integrate(GitIntegration.MERGE, "main", feature).isFailure)
            assertTrue(dir.resolve("shared").readText().contains("<<<<< HEAD"))
            assertTrue(git.readConflict("shared").isFailure)
            assertTrue(git.finishIntegration(GitIntegration.MERGE, abort = true).isSuccess)
        }

    @Test
    fun mergeConflictCanBeAbortedOrResolved() = runTest { recover(GitIntegration.MERGE) }

    @Test
    fun rebaseConflictCanBeAbortedOrResolved() = runTest { recover(GitIntegration.REBASE) }

    private suspend fun recover(operation: GitIntegration) {
        val feature = diverge(conflict = true)
        val original = reader.read()!!.headSha
        assertTrue(git.integrate(operation, "main", feature).isFailure)
        assertEquals(operation, reader.read()!!.integration)
        assertEquals(
            GitChangeType.CONFLICTED,
            git
                .status()
                .getOrThrow()
                .unstaged
                .single()
                .type,
        )
        assertTrue(git.finishIntegration(operation, abort = true).isSuccess)
        assertEquals(original, reader.read()!!.headSha)
        assertNull(reader.read()!!.integration)

        assertTrue(git.integrate(operation, "main", feature).isFailure)
        val conflict = git.readConflict("shared").getOrThrow()
        assertEquals("root\n", conflict.base)
        assertEquals(if (operation == GitIntegration.MERGE) "main\n" else "feature\n", conflict.ours)
        assertTrue(git.resolveConflict(conflict, conflict.working).isFailure)
        dir.resolve("shared").writeText("external edit\n")
        assertTrue(git.resolveConflict(conflict, "resolved\n").isFailure)
        assertEquals("external edit\n", dir.resolve("shared").readText())
        val updated = git.readConflict("shared").getOrThrow()
        git.resolveConflict(updated, "resolved\n").getOrThrow()
        assertTrue(git.finishIntegration(operation, abort = false).isSuccess)
        assertNull(reader.read()!!.integration)
        assertEquals("main", reader.read()!!.currentBranch)
        assertTrue(git.status().getOrThrow().isClean)
    }
}
