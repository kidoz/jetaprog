package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeFalse
import su.kidoz.jetaprog.app.ui.panels.buildUnifiedDiffRows
import su.kidoz.jetaprog.app.ui.panels.parseUnifiedDiff
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.vcs.DefaultGitService
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import su.kidoz.jetaprog.vcs.GitCommit
import su.kidoz.jetaprog.vcs.GitCommitFile
import su.kidoz.jetaprog.vcs.GitIntegration
import su.kidoz.jetaprog.vcs.GitStatusParser
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Regression coverage for the editor audit Git workflows. */
@OptIn(ExperimentalCoroutinesApi::class)
class GitWorkflowRegressionTest {
    private val repositories = mutableListOf<java.io.File>()

    @AfterTest
    fun cleanUp() {
        repositories.forEach { it.deleteRecursively() }
    }

    private fun repo(initialCommit: Boolean = true): java.io.File {
        val dir = Files.createTempDirectory("jetaprog-git-acceptance-").toFile()
        repositories += dir
        git(dir, "init", "-b", "main")
        git(dir, "config", "user.name", "UX Audit")
        git(dir, "config", "user.email", "ux-audit@example.invalid")
        if (initialCommit) {
            dir.resolve("tracked.txt").writeText("original\n")
            git(dir, "add", "tracked.txt")
            git(dir, "commit", "-m", "Create test fixture")
        }
        return dir
    }

    private fun git(
        dir: java.io.File,
        vararg args: String,
    ): String {
        val process = ProcessBuilder(listOf("git", "-C", dir.path) + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { output }
        return output
    }

    private fun service(dir: java.io.File) = DefaultGitService(JvmProcessExecutor(), dir.path)

    @Test
    fun aRefreshDetectsGitInitializedAfterOpeningANestedFolder() =
        runBlocking {
            val root = Files.createTempDirectory("jetaprog-git-late-").toFile()
            repositories += root
            val nested = root.resolve("nested").apply { mkdir() }
            val vm = GitViewModel(JvmProcessExecutor(), nested.path)
            try {
                withTimeout(10_000) {
                    vm.state.first { it.repositoryChecked && !it.isRepository }
                    git(root, "init", "-b", "new-repository")
                    vm.refresh()
                    vm.state.first { it.isRepository && it.branch == "new-repository" }
                }
            } finally {
                vm.dispose()
            }
            Unit
        }

    @Test
    fun terminalCommitAndPushRefreshChangesCountsAndLogDecorations() =
        runBlocking {
            val dir = repo()
            val remote = Files.createTempDirectory("jetaprog-git-remote-").toFile()
            repositories += remote
            git(remote, "init", "--bare", "-b", "main")
            git(dir, "remote", "add", "origin", remote.path)
            git(dir, "push", "-u", "origin", "main")
            dir.resolve("tracked.txt").writeText("changed\n")
            git(dir, "add", "tracked.txt")

            val vm = GitViewModel(JvmProcessExecutor(), dir.path)
            try {
                withTimeout(10_000) {
                    vm.state.first { it.staged.size == 1 && it.commitLog.size == 1 }
                    git(dir, "commit", "-m", "Commit from terminal")
                    val committed = vm.state.first { it.ahead == 1 && it.commitLog.size == 2 }
                    assertTrue(committed.staged.isEmpty() && committed.unstaged.isEmpty())
                    assertEquals("Commit from terminal", committed.commitLog.first().message)
                    assertTrue("origin/main" in committed.commitLog.last().refs)

                    git(dir, "push")
                    val pushed = vm.state.first { it.ahead == 0 && "origin/main" in it.commitLog.first().refs }
                    assertTrue("origin/main" !in pushed.commitLog.last().refs)
                }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun remoteCheckoutCreatesALocalTrackingBranchAndNeverReplacesAnExistingBranch() =
        runBlocking {
            val dir = repo()
            git(dir, "remote", "add", "origin", dir.path)
            git(dir, "update-ref", "refs/remotes/origin/feature/search", "HEAD")
            git(dir, "commit", "--allow-empty", "-m", "Local work")
            val vm = GitViewModel(JvmProcessExecutor(), dir.path)
            try {
                withTimeout(15_000) {
                    val remote =
                        vm.state
                            .first { it.remoteBranches.isNotEmpty() }
                            .remoteBranches
                            .single()
                    vm.checkoutTrackingBranch(remote, "main")
                    vm.state.first { !it.isBusy && it.error != null }
                    assertEquals("Local work", git(dir, "log", "-1", "--format=%s", "main").trim())
                    vm.checkoutTrackingBranch(remote, "feature/search")
                    val checkedOut = vm.state.first { !it.isBusy && it.branch == "feature/search" }
                    assertEquals(remote.sha, checkedOut.branches.single { it.isCurrent }.sha)
                    assertEquals(remote.name, git(dir, "rev-parse", "--abbrev-ref", "@{upstream}").trim())
                }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun overwritingBranchRefreshesCheckoutAndSelectedHistory() =
        runBlocking {
            val dir = repo()
            git(dir, "branch", "topic")
            git(dir, "commit", "--allow-empty", "-m", "New base")
            val vm = GitViewModel(JvmProcessExecutor(), dir.path)
            try {
                withTimeout(15_000) {
                    val initial = vm.state.first { it.commitLog.size == 2 }
                    val topic = initial.branches.single { it.name == "topic" }
                    vm.showHistory(topic)
                    vm.state.first { it.historyBranch == topic && it.commitLog.size == 1 }
                    vm.overwriteBranch(topic)
                    val updated = vm.state.first { !it.isBusy && it.branch == "topic" && it.commitLog.size == 2 }
                    assertEquals(initial.branches.single { it.isCurrent }.sha, updated.historyBranch?.sha)
                    assertEquals("New base", updated.commitLog.first().message)
                }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun deletingSelectedLocalBranchRestoresAllHistoryAndProtectsUnmergedWork() =
        runBlocking {
            val dir = repo()
            git(dir, "branch", "feature/done")
            git(dir, "checkout", "-b", "unfinished")
            git(dir, "commit", "--allow-empty", "-m", "Unmerged work")
            git(dir, "checkout", "main")
            val vm = GitViewModel(JvmProcessExecutor(), dir.path)
            try {
                withTimeout(15_000) {
                    val initial = vm.state.first { it.commitLog.size == 2 }
                    val done = initial.branches.single { it.name == "feature/done" }
                    vm.showHistory(done)
                    vm.state.first { it.historyBranch == done }
                    vm.deleteBranch(done.name)
                    val updated = vm.state.first { !it.isBusy && it.historyBranch == null }
                    assertEquals(setOf("main", "unfinished"), updated.branches.map { it.name }.toSet())
                    assertEquals(2, updated.commitLog.size)
                    assertTrue(updated.commitLog.none { done.name in it.refs })
                    vm.deleteBranch("unfinished")
                    vm.state.first { !it.isBusy && it.error != null }
                    assertEquals("Unmerged work", git(dir, "log", "-1", "--format=%s", "unfinished").trim())
                    assertEquals("main", git(dir, "branch", "--show-current").trim())
                }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun scopedHistoryAndConflictedMergeRefreshWithoutSwitchingBranches() =
        runBlocking {
            val dir = repo()
            git(dir, "checkout", "-b", "topic")
            dir.resolve("tracked.txt").writeText("topic\n")
            git(dir, "commit", "-am", "Topic change")
            git(dir, "checkout", "main")
            dir.resolve("tracked.txt").writeText("main\n")
            git(dir, "commit", "-am", "Main change")
            val vm = GitViewModel(JvmProcessExecutor(), dir.path)
            try {
                withTimeout(15_000) {
                    val initial = vm.state.first { it.commitLog.size == 3 }
                    val topic = initial.branches.single { it.name == "topic" }
                    vm.showHistory(topic)
                    val scoped = vm.state.first { it.historyBranch == topic }
                    assertEquals("main", scoped.branch)
                    assertEquals(listOf("Topic change", "Create test fixture"), scoped.commitLog.map { it.message })
                    vm.integrate(GitIntegration.MERGE, "main", topic) { true }
                    val paused = vm.state.first { it.integration == GitIntegration.MERGE && !it.isBusy }
                    assertEquals(GitChangeType.CONFLICTED, paused.unstaged.single().type)
                    vm.finishIntegration(GitIntegration.MERGE, abort = true)
                    val restored = vm.state.first { it.integration == null && !it.isBusy }
                    assertEquals(initial.commitLog.map { it.hash }, restored.commitLog.map { it.hash })
                    assertTrue(restored.unstaged.isEmpty())

                    vm.previewRebase("main", topic)
                    val plan = vm.state.first { it.rebasePlan != null && !it.isBusy }.rebasePlan!!
                    vm.applyRebase(plan) { true }
                    vm.state.first { it.integration == GitIntegration.REBASE && !it.isBusy }
                    vm.openConflict("tracked.txt") { true }
                    val file = vm.state.first { it.conflict != null && !it.isBusy }.conflict!!
                    assertEquals("topic\n", file.ours)
                    vm.applyResolution(file, "resolved\n")
                    vm.state.first { it.conflict == null && !it.isBusy && it.staged.isNotEmpty() }
                    vm.finishIntegration(GitIntegration.REBASE, abort = false)
                    val rebased = vm.state.first { it.integration == null && !it.isBusy }
                    assertEquals("main", rebased.branch)
                    assertEquals("resolved\n", dir.resolve("tracked.txt").readText())
                    assertEquals(listOf(topic.sha), rebased.commitLog.first().parents)
                }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun linkedWorktreeTracksSharedBranchesAndPrivateHeadAndIndex() =
        runBlocking {
            val main = repo()
            val linked = Files.createTempDirectory("jetaprog-git-linked-").toFile()
            repositories += linked
            git(main, "worktree", "add", "-b", "linked", linked.path)
            linked.resolve("tracked.txt").writeText("changed\n")

            val vm = GitViewModel(JvmProcessExecutor(), linked.path)
            try {
                withTimeout(20_000) {
                    vm.state.first { it.branch == "linked" && it.commitLog.isNotEmpty() }
                    git(main, "branch", "feature/same-tip")
                    vm.state.first { state -> state.branches.any { it.name == "feature/same-tip" } }

                    git(linked, "checkout", "feature/same-tip")
                    vm.state.first { state ->
                        state.branch == "feature/same-tip" &&
                            state.branches.singleOrNull { it.isCurrent }?.name == state.branch
                    }

                    git(linked, "add", "tracked.txt")
                    val staged = vm.state.first { it.staged.isNotEmpty() }
                    assertEquals("tracked.txt", staged.staged.single().path)
                    assertTrue(staged.unstaged.isEmpty())
                }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun stagePlainFilenameRoundTrip() =
        runBlocking {
            val dir = repo()
            dir.resolve("tracked.txt").writeText("changed\n")
            val svc = service(dir)
            val change =
                svc
                    .status()
                    .getOrThrow()
                    .unstaged
                    .single()
            svc.stage(listOf(change.path)).getOrThrow()
            assertEquals(
                "tracked.txt",
                svc
                    .status()
                    .getOrThrow()
                    .staged
                    .single()
                    .path,
            )
            assertTrue(svc.diff("tracked.txt", true).getOrThrow().contains("+changed"))
            svc.unstage(listOf("tracked.txt")).getOrThrow()
            assertTrue(
                svc
                    .status()
                    .getOrThrow()
                    .staged
                    .isEmpty(),
            )
        }

    @Test
    fun stageSpacedFilenameReturnedByStatus() = checkFilename("space name.txt")

    @Test
    fun stageUnicodeFilenameReturnedByStatus() = checkFilename("кириллица.txt")

    @Test
    fun stageArrowFilenameReturnedByStatus() = checkFilename("a -> b.txt")

    @Test
    fun stageWhitespaceFilenameReturnedByStatus() = checkFilename(" leading\ntrailing ")

    @Test
    fun stageLiteralPathspecFilename() = checkFilename(":(glob)*.txt")

    @Test
    fun renamedDestinationPreservesLiteralArrow() =
        runBlocking {
            assumeFalse(System.getProperty("os.name").startsWith("Windows"))
            val dir = repo()
            git(dir, "mv", "tracked.txt", "renamed -> file.txt")
            val change =
                service(dir)
                    .status()
                    .getOrThrow()
                    .staged
                    .single()
            assertEquals("renamed -> file.txt", change.path)
            assertEquals(GitChangeType.RENAMED, change.type)
        }

    @Test
    fun rollbackFailureDoesNotDeleteUntrackedFiles() =
        runBlocking {
            val dir = repo()
            dir.resolve("new.txt").writeText("keep on failure")
            val result = service(dir).discard(listOf("missing.txt", "new.txt"))
            assertTrue(result.isFailure)
            assertTrue(dir.resolve("new.txt").exists())
        }

    @Test
    fun allUnmergedPairsProduceSingleConflictedEntry() {
        listOf("DD", "AU", "UD", "UA", "DU", "AA", "UU").forEach { pair ->
            val change = GitStatusParser.parse("## main\u0000$pair conflict.txt\u0000").changes.single()
            assertEquals(GitChangeType.CONFLICTED, change.type)
            assertTrue(!change.staged)
        }
    }

    @Test
    fun unequalChangeBlocksKeepContextAligned() {
        val (old, new) = parseUnifiedDiff("@@ -3,3 +8,4 @@\n before\n-old\n+new\n+extra\n after\n")
        assertEquals(listOf(3, 4, null, 5), old.map { it.number })
        assertEquals(listOf(8, 9, 10, 11), new.map { it.number })
        assertEquals("after", old.last().text)
        assertEquals("after", new.last().text)
        assertEquals(1, old[1].counterpart)
        assertEquals(null, new[2].counterpart)
    }

    @Test
    fun stageQuotedFilenameReturnedByStatus() = checkFilename("quoted\"name.txt")

    @Test
    fun stageTabbedFilenameReturnedByStatus() = checkFilename("tab\tname.txt")

    @Test
    fun refreshReconcilesStageChangesAndClearsDisappearedSelection() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var status = "## main\u0000 M tracked.txt\u0000"
            val executor =
                fakeExecutor { command ->
                    when (command.getOrNull(1)) {
                        "status" -> ProcessResult(0, status, "")
                        "diff" -> ProcessResult(0, if ("--cached" in command) "staged diff" else "working diff", "")
                        else -> normalResponse(command)
                    }
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.select(GitChange("tracked.txt", GitChangeType.MODIFIED, false))
                advanceUntilIdle()
                status = "## main\u0000M  tracked.txt\u0000"
                vm.refresh()
                advanceUntilIdle()
                assertTrue(
                    vm.state.value.selected
                        ?.staged == true,
                )
                assertEquals("staged diff", vm.state.value.diff)
                status = "## main\u0000"
                vm.refresh()
                advanceUntilIdle()
                assertEquals(null, vm.state.value.selected)
                assertEquals("", vm.state.value.diff)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    private fun checkFilename(name: String) =
        runBlocking {
            assumeFalse(System.getProperty("os.name").startsWith("Windows") && name.any { it in "<>:\"|?*\n\t" })
            val dir = repo()
            dir.resolve(name).writeText("new content\n")
            val svc = service(dir)
            val path =
                svc
                    .status()
                    .getOrThrow()
                    .unstaged
                    .single()
                    .path
            assertEquals(name, path, "Git status must return the literal filesystem path")
            svc.stage(listOf(path)).getOrThrow()
            assertTrue(git(dir, "diff", "--cached", "--name-only").isNotBlank())
        }

    @Test
    fun untrackedFileCanBeReviewedBeforeStaging() =
        runBlocking {
            val dir = repo()
            dir.resolve("new.txt").writeText("review this content\n")
            assertTrue(service(dir).diff("new.txt", false).getOrThrow().contains("review this content"))
        }

    @Test
    fun unstageBeforeInitialCommitPreservesFile() =
        runBlocking {
            val dir = repo(false)
            dir.resolve("new.txt").writeText("keep me\n")
            val svc = service(dir)
            svc.stage(listOf("new.txt")).getOrThrow()
            svc.unstage(listOf("new.txt")).getOrThrow()
            assertEquals("keep me\n", dir.resolve("new.txt").readText())
            assertTrue(
                svc
                    .status()
                    .getOrThrow()
                    .staged
                    .isEmpty(),
            )
        }

    @Test
    fun mixedRollbackRestoresTrackedFile() =
        runBlocking {
            val dir = repo()
            dir.resolve("tracked.txt").writeText("changed\n")
            dir.resolve("new.txt").writeText("disposable\n")
            service(dir).discard(listOf("tracked.txt", "new.txt")).getOrThrow()
            assertEquals(
                "original\n",
                dir.resolve("tracked.txt").readText(),
                "A successful rollback must restore tracked content",
            )
        }

    @Test
    fun revertingSelectedFilesPreservesOtherIndexAndWorkingTreeEdits() =
        runBlocking {
            val dir = repo()
            val keep = dir.resolve("keep.txt")
            keep.writeText("base\n")
            git(dir, "add", "keep.txt")
            git(dir, "commit", "-m", "Add a file outside the selection")

            val svc = service(dir)
            keep.writeText("staged\n")
            dir.resolve("tracked.txt").writeText("selected edit\n")
            svc.stage(listOf("keep.txt", "tracked.txt")).getOrThrow()
            keep.writeText("unstaged\n")
            dir.resolve("added.txt").writeText("selected addition\n")
            dir.resolve("other.txt").writeText("unselected addition\n")

            svc.discard(listOf("tracked.txt", "added.txt")).getOrThrow()
            assertEquals("original\n", dir.resolve("tracked.txt").readText())
            assertTrue(!dir.resolve("added.txt").exists())
            assertEquals("staged\n", git(dir, "show", ":keep.txt"))
            assertEquals("unstaged\n", keep.readText())
            assertEquals("unselected addition\n", dir.resolve("other.txt").readText())
        }

    @Test
    fun revertStagedAndUnstagedEditsAndNewFiles() =
        runBlocking {
            val dir = repo()
            val svc = service(dir)
            dir.resolve("tracked.txt").writeText("staged edit\n")
            dir.resolve("added.txt").writeText("new staged file\n")
            svc.stage(listOf("tracked.txt", "added.txt")).getOrThrow()
            dir.resolve("tracked.txt").writeText("unstaged edit\n")
            dir.resolve("untracked.txt").writeText("new untracked file\n")
            svc
                .discard(
                    svc
                        .status()
                        .getOrThrow()
                        .changes
                        .map { it.path },
                ).getOrThrow()
            assertEquals("original\n", dir.resolve("tracked.txt").readText())
            assertTrue(!dir.resolve("added.txt").exists())
            assertTrue(!dir.resolve("untracked.txt").exists())
            assertTrue(svc.status().getOrThrow().isClean)
        }

    @Test
    fun revertRenameRestoresOriginalPathAndRemovesDestination() =
        runBlocking {
            val dir = repo()
            git(dir, "mv", "tracked.txt", "renamed.txt")
            val svc = service(dir)
            val change =
                svc
                    .status()
                    .getOrThrow()
                    .changes
                    .single()
            assertEquals("tracked.txt", change.originalPath)
            svc.discard(listOf(change.path)).getOrThrow()
            assertEquals("original\n", dir.resolve("tracked.txt").readText())
            assertTrue(!dir.resolve("renamed.txt").exists())
            assertTrue(svc.status().getOrThrow().isClean)
        }

    @Test
    fun addAddConflictIsReportedAsConflict() {
        val status = GitStatusParser.parse("## main\nAA conflict.txt\n")
        assertTrue(
            status.changes.all {
                it.type == GitChangeType.CONFLICTED
            },
            "AA is an unmerged conflict, not two ordinary additions",
        )
    }

    @Test
    fun diffContextOccursOncePerSide() {
        val diff = "@@ -1,3 +1,3 @@\n before\n-old\n+new\n after\n"
        val result = parseUnifiedDiff(diff)
        assertEquals(3, result.first.size, "Before pane must contain exactly three lines")
        assertEquals(3, result.second.size)
    }

    @Test
    fun latestSelectionOwnsDiffWhenResponsesFinishOutOfOrder() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val executor =
                fakeExecutor { command ->
                    if (command.getOrNull(1) == "diff") {
                        val name = command.last()
                        withContext(NonCancellable) { delay(if (name == "slow.txt") 100 else 1) }
                        ProcessResult(0, "diff for $name", "")
                    } else {
                        normalResponse(command)
                    }
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.select(GitChange("slow.txt", GitChangeType.MODIFIED, false))
                runCurrent()
                vm.select(GitChange("fast.txt", GitChangeType.MODIFIED, false))
                advanceUntilIdle()
                assertEquals(
                    "fast.txt",
                    vm.state.value.selected
                        ?.path,
                )
                assertEquals("diff for fast.txt", vm.state.value.diff)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun refreshReloadsSelectedDiff() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var content = "before refresh"
            val executor =
                fakeExecutor { command ->
                    if (command.getOrNull(1) == "diff") ProcessResult(0, content, "") else normalResponse(command)
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.select(GitChange("tracked.txt", GitChangeType.MODIFIED, false))
                advanceUntilIdle()
                content = "after refresh"
                vm.refresh()
                advanceUntilIdle()
                assertEquals("after refresh", vm.state.value.diff)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun backgroundRefreshDoesNotToggleBusyState() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val executor =
                fakeExecutor { command ->
                    if (command.getOrNull(1) == "status") {
                        withContext(NonCancellable) { delay(100) }
                    }
                    normalResponse(command)
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                assertTrue(!vm.state.value.isBusy)

                vm.refreshIfIdle()
                runCurrent()
                assertTrue(!vm.state.value.isBusy, "Background status reads must not flicker busy-dependent controls")
                advanceUntilIdle()
                assertTrue(!vm.state.value.isBusy)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun refreshKeepsCurrentDiffVisibleWhileReloading() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val executor =
                fakeExecutor { command ->
                    if (command.getOrNull(1) == "diff") {
                        withContext(NonCancellable) { delay(100) }
                        ProcessResult(0, "loaded diff", "")
                    } else {
                        normalResponse(command)
                    }
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.select(GitChange("tracked.txt", GitChangeType.MODIFIED, false))
                advanceUntilIdle()

                vm.refresh()
                runCurrent()
                assertEquals("loaded diff", vm.state.value.diff)
                assertTrue(vm.state.value.isDiffLoading)
                advanceUntilIdle()
                assertEquals("loaded diff", vm.state.value.diff)
                assertTrue(!vm.state.value.isDiffLoading)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun commitAndPushWaitsForReviewAndCancelKeepsTheLocalCommit() =
        runBlocking {
            val root = repo()
            val remote = root.resolve("remote.git")
            git(root, "init", "--bare", remote.path)
            git(root, "remote", "add", "origin", remote.path)
            git(root, "push", "-u", "origin", "main")
            val before = git(remote, "rev-parse", "main")
            root.resolve("tracked.txt").writeText("new version")
            git(root, "add", "tracked.txt")
            val vm = GitViewModel(JvmProcessExecutor(), root.path)
            try {
                withTimeout(15_000) {
                    vm.state.first { it.staged.isNotEmpty() && !it.isBusy }
                    vm.setCommitMessage("Reviewed commit")
                    vm.commitAndPush()
                    val plan = checkNotNull(vm.state.first { it.pushPreview != null && !it.isBusy }.pushPreview)
                    assertEquals("Reviewed commit", plan.commits.single().message)
                    assertEquals(before, git(remote, "rev-parse", "main"))
                    vm.dismissPush()
                    vm.confirmPush(plan, force = true)
                    assertTrue(vm.state.value.pushPreview == null && !vm.state.value.isBusy)
                    assertEquals(before, git(remote, "rev-parse", "main"))
                    vm.push()
                    val next = checkNotNull(vm.state.first { it.pushPreview != null && !it.isBusy }.pushPreview)
                    vm.confirmPush(next, force = false)
                    vm.state.first { !it.isBusy }
                    assertEquals(git(root, "rev-parse", "HEAD"), git(remote, "rev-parse", "main"))
                }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun successfulCommitRefreshesStatusEvenWhenPushPreviewFails() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var committed = false
            val executor =
                fakeExecutor { command ->
                    when (command.getOrNull(1)) {
                        "status" -> {
                            ProcessResult(0, "## main\u0000" + if (committed) "" else "M  tracked.txt\u0000", "")
                        }

                        "commit" -> {
                            committed = true
                            ProcessResult(0, "committed", "")
                        }

                        "symbolic-ref" -> {
                            ProcessResult(0, "refs/heads/main", "")
                        }

                        "for-each-ref" -> {
                            ProcessResult(0, "head\t\t\t", "")
                        }

                        "push" -> {
                            error("An unconfirmed push must never run")
                        }

                        else -> {
                            normalResponse(command)
                        }
                    }
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.setCommitMessage("Commit audit change")
                vm.commitAndPush()
                advanceUntilIdle()
                assertTrue(committed)
                assertEquals(
                    "Committed locally, but push preview failed: Configure a push remote for main before pushing.",
                    vm.state.value.error,
                )
                assertTrue(
                    vm.state.value.staged
                        .isEmpty(),
                    "A completed commit must not remain listed as staged",
                )
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun busyOperationRejectsSecondMutation() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val commands = mutableListOf<List<String>>()
            val executor =
                fakeExecutor { command ->
                    commands += command
                    if (command.getOrNull(1) == "commit") {
                        withContext(NonCancellable) { delay(100) }
                        ProcessResult(0, "committed", "")
                    } else {
                        stagedStatusResponse(command)
                    }
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.setCommitMessage("Commit audit change")
                vm.commit()
                runCurrent()
                assertTrue(vm.state.value.isBusy)
                vm.checkoutBranch("feature")
                advanceUntilIdle()

                assertEquals(1, commands.count { it.getOrNull(1) == "commit" })
                assertTrue(commands.none { it.getOrNull(1) == "checkout" })
                assertTrue(!vm.state.value.isBusy)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun commitWaitsForPreparation() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val events = mutableListOf<String>()
            val executor =
                fakeExecutor { command ->
                    events += command.getOrElse(1) { "git" }
                    stagedStatusResponse(command)
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.setCommitMessage("Commit audit change")
                vm.commit {
                    withContext(NonCancellable) { delay(100) }
                    events += "prepared"
                    true
                }
                runCurrent()
                assertTrue(events.none { it == "commit" })
                advanceUntilIdle()

                assertTrue(events.indexOf("prepared") < events.indexOf("commit"))
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun failedPreparationCancelsCommitAndReportsError() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val commands = mutableListOf<List<String>>()
            val errors = mutableListOf<String>()
            val executor =
                fakeExecutor { command ->
                    commands += command
                    stagedStatusResponse(command)
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit", onError = errors::add)
            try {
                advanceUntilIdle()
                vm.setCommitMessage("Commit audit change")
                vm.commit { false }
                advanceUntilIdle()

                assertTrue(commands.none { it.getOrNull(1) == "commit" })
                assertEquals("Commit canceled because some documents could not be saved.", vm.state.value.error)
                assertEquals(listOf(vm.state.value.error), errors)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun coloredGitConfigurationDoesNotHideDiff() =
        runBlocking {
            val dir = repo()
            git(dir, "config", "color.ui", "always")
            dir.resolve("tracked.txt").writeText("changed\n")
            val svc = service(dir)

            val diff = svc.diff("tracked.txt", staged = false).getOrThrow()
            val (oldLines, newLines) = parseUnifiedDiff(diff)

            assertTrue(oldLines.any { it.text == "original" })
            assertTrue(newLines.any { it.text == "changed" })
            assertTrue(svc.lineStatus("tracked.txt").getOrThrow().isNotEmpty())
        }

    private fun fakeExecutor(response: suspend (List<String>) -> ProcessResult): ProcessExecutor {
        val executor = mockk<ProcessExecutor>()

        suspend fun respond(command: List<String>): Result<ProcessResult> {
            val args =
                if (command.take(3) == listOf("git", "-c", "core.fsmonitor=false")) {
                    listOf("git") + command.drop(3)
                } else {
                    command
                }
            return Result.success(response(args))
        }
        coEvery { executor.execute(any(), any(), any(), any()) } coAnswers { respond(firstArg()) }
        coEvery { executor.executeRaw(any()) } coAnswers { respond(firstArg<ProcessConfig>().command) }
        return executor
    }

    private fun stagedStatusResponse(command: List<String>): ProcessResult =
        if (command.getOrNull(1) == "status") {
            ProcessResult(0, "## main\u0000M  tracked.txt\u0000", "")
        } else {
            normalResponse(command)
        }

    private fun normalResponse(command: List<String>): ProcessResult =
        ProcessResult(
            0,
            when (command.getOrNull(1)) {
                "rev-parse" -> "true"
                "status" -> "## main\u0000 M tracked.txt\u0000"
                "branch" -> "*\tmain\n"
                else -> ""
            },
            "",
        )

    @Test
    fun stagingWaitsForGitStatusAndClearsProgressOnFailure() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var staged = false
            val executor =
                fakeExecutor { command ->
                    when (command.getOrNull(1)) {
                        "add" -> {
                            staged = true
                            ProcessResult(0, "", "")
                        }

                        "status" -> {
                            if (staged) {
                                delay(100)
                                stagedStatusResponse(command)
                            } else {
                                normalResponse(command)
                            }
                        }

                        "reset" -> {
                            ProcessResult(1, "", "Index locked")
                        }

                        else -> {
                            normalResponse(command)
                        }
                    }
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                vm.stage(
                    vm.state.value.unstaged
                        .single(),
                )
                runCurrent()
                assertEquals("Staging tracked.txt…", vm.state.value.stagingMessage)
                assertTrue(
                    vm.state.value.staged
                        .isEmpty(),
                )
                advanceUntilIdle()
                assertEquals(null, vm.state.value.stagingMessage)
                vm.unstage(
                    vm.state.value.staged
                        .single(),
                )
                assertEquals("Unstaging tracked.txt…", vm.state.value.stagingMessage)
                advanceUntilIdle()
                assertEquals(null, vm.state.value.stagingMessage)
                assertTrue(
                    vm.state.value.error
                        .orEmpty()
                        .contains("Index locked"),
                )
                assertEquals(
                    "tracked.txt",
                    vm.state.value.staged
                        .single()
                        .path,
                )
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun switchingCommitsCannotRelabelAnOlderDiff() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val executor =
                fakeExecutor { command ->
                    if ("--format=" in command) {
                        withContext(NonCancellable) { delay(100) }
                        ProcessResult(0, "old revision", "")
                    } else {
                        normalResponse(command)
                    }
                }
            val vm = GitViewModel(executor, "/nonexistent-jetaprog-audit")
            try {
                advanceUntilIdle()
                val commit = GitCommit("a".repeat(40), "aaaaaaa", "First", "A", "", "")
                vm.selectCommitFile(commit, GitCommitFile("tracked.txt", GitChangeType.MODIFIED))
                runCurrent()
                vm.selectCommit(commit.copy(hash = "b".repeat(40), shortHash = "bbbbbbb"))
                advanceUntilIdle()
                assertEquals(null, vm.state.value.selectedCommitFile)
                assertEquals("", vm.state.value.diff)
                assertTrue(!vm.state.value.isDiffLoading)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun unifiedIndexPreservesBothSidesOfUnequalReplacements() {
        val lines =
            listOf("@@ -3,5 +7,5 @@", "-old a", "-old b", "+new a", " middle", "-old c", "+new b", "+new c", " last")
        for (ending in listOf("\n", "\r\n", "\r")) {
            val (old, new) = parseUnifiedDiff(lines.joinToString(ending))
            val rows = buildUnifiedDiffRows(old, new)
            assertEquals(lines.drop(1).map { it.drop(1) }, rows.map { it.line.text })
            assertEquals(listOf(3, 4, null, 5, 6, null, null, 7), rows.map { it.oldNumber })
            assertEquals(listOf(null, null, 7, 8, null, 9, 10, 11), rows.map { it.newNumber })
            assertEquals(listOf(0, 1, 0, 2, 3, 3, 4, 5), rows.indices.map(rows::alignedIndex))
            for (i in old.indices) assertEquals(i, rows.alignedIndex(rows.unifiedIndex(i)))
        }
    }
}
