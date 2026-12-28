package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.testChecks(): List<MergeCheck> {
    val script =
        "import os,sys; print('private diagnostics',file=sys.stderr);" +
            " sys.exit(0 if os.path.exists(sys.argv[1]) else 5)"
    return listOf(
        MergeCheck("build", RemoteCommand("Build", remote.path, listOf("git", "rev-parse", "HEAD"))),
        MergeCheck(
            "test",
            RemoteCommand("Unit tests", remote.path, listOf("python3", "-c", script, root.resolve("ready").path)),
        ),
        MergeCheck("lint", RemoteCommand("Lint", remote.path, listOf("git", "diff", "--check"))),
    )
}

private suspend fun DashboardModel.choose(vararg ids: String) {
    step(VerificationIntent.Configure)
    for (id in ids) step(VerificationIntent.Toggle(id))
    assertEquals(ids.toList(), step(VerificationIntent.Done).verification.selected.map { it.id })
}

class MergeVerificationTest {
    @Test
    fun refreshingAfterAnExternalRewindDropsResultsForTheUndoneMerge() =
        withExplorer { scope ->
            val runner = MergeVerifier(TestHost(testConfig()), { testChecks() }) { true }
            val model = planner(scope, mergeTasks(), runner)
            val original = assertNotNull(model.preview().target)
            model.choose("build")
            host.allowIntegration = true
            val merged = model.confirm(GitAction.MERGE)
            assertEquals(
                1,
                merged.verification.receipts
                    .single()
                    .passed,
            )
            fixtureGit("reset", "--keep", original.head)
            val refreshed = model.step(GuideIntent.Refresh)
            assertNull(refreshed.error)
            assertEquals(0, refreshed.completed)
            assertTrue(refreshed.verification.receipts.isEmpty())
            assertFalse("Verified" in refreshed.report())
            assertEquals(1, host.merges())
        }

    @Test
    fun retriesOnlyTheFailedAndRemainingChecksThenVerifiesEachNewTip() =
        withExplorer { scope ->
            val runner = MergeVerifier(TestHost(testConfig()), { testChecks() }) { true }
            val model = planner(scope, mergeTasks(), runner)
            assertNull(model.preview().error)
            model.choose("build", "test", "lint")
            host.allowIntegration = true
            val paused = model.confirm(GitAction.MERGE)
            val receipt = paused.verification.receipts.single()
            assertTrue(paused.verification.failed)
            assertEquals(1, paused.completed)
            assertEquals(
                receipt.head,
                receipt.attempts
                    .first()
                    .result.output
                    .trim(),
            )
            assertEquals(
                5,
                receipt.attempts
                    .last()
                    .result.exitCode,
            )
            assertTrue(
                receipt.attempts
                    .last()
                    .result.output
                    .contains("private diagnostics"),
            )
            assertNull(model.step(GuideIntent.Refresh).preview)
            assertNull(model.step(GuideIntent.Review(GitAction.MERGE)).preview)
            assertEquals(1, host.merges())
            root.resolve("ready").writeText("ok")
            val retried = model.step(VerificationIntent.Retry)
            assertFalse(retried.verification.failed)
            assertEquals(1, host.merges())
            assertEquals(
                listOf("Build", "Unit tests", "Unit tests", "Lint"),
                retried.verification.receipts
                    .single()
                    .attempts
                    .map { it.label },
            )
            val done = model.confirm(GitAction.MERGE)
            assertTrue(done.finished)
            assertEquals(2, host.merges())
            assertEquals(listOf(3, 3), done.verification.receipts.map { it.passed })
            assertEquals(
                fixtureGit("rev-parse", "HEAD").trim(),
                done.verification.receipts
                    .last()
                    .head,
            )
            assertEquals("base", local.resolve("Cart.kt").readText())
            val report = done.report()
            assertTrue("Unit tests · Failed · exit 5" in report && "2 of 2 integrated" in report)
            assertTrue("private diagnostics" !in report && "python3" !in report && "ready" !in report)
        }

    @Test
    fun refusesUntrustedAndChangedCommandsBeforeMerging() =
        withExplorer { scope ->
            var trusted = false
            var available = testChecks()
            val runner = MergeVerifier(TestHost(testConfig()), { available }) { trusted }
            val model = planner(scope, mergeTasks(), runner)
            model.preview()
            model.choose("build")
            host.allowIntegration = true
            assertTrue("trust" in assertNotNull(model.confirm(GitAction.MERGE).error))
            trusted = true
            available = listOf(MergeCheck("build", RemoteCommand("Build", remote.path, listOf("git", "status"))))
            model.step(GuideIntent.Refresh)
            assertTrue("changed" in assertNotNull(model.confirm(GitAction.MERGE).error))
            assertEquals(0, host.merges())
        }

    @Test
    fun checksOnlyAfterSuccessfulContinueAndBlocksRetryOnMovedHead() =
        withExplorer { scope ->
            val runner = MergeVerifier(TestHost(testConfig()), { testChecks() }) { true }
            val model = planner(scope, mergeTasks(conflict = true), runner)
            model.preview()
            host.allowIntegration = true
            model.confirm(GitAction.MERGE)
            model.choose("test")
            val paused = model.confirm(GitAction.MERGE)
            assertNotNull(paused.preview?.snapshot?.paused)
            assertEquals(1, paused.verification.receipts.size)
            val aborted = model.confirm(GitAction.ABORT_INTEGRATION)
            assertEquals(1, aborted.verification.receipts.size)
            model.step(GuideIntent.Refresh)
            model.confirm(GitAction.MERGE)
            remote.resolve("Cart.kt").writeText("combined")
            fixtureGit("add", "Cart.kt")
            model.step(GuideIntent.Refresh)
            val failed = model.confirm(GitAction.CONTINUE_INTEGRATION)
            assertFalse(failed.finished)
            assertTrue(failed.verification.failed)
            assertTrue("Merged without checks" in failed.report())
            commitRevision("Moved.kt", "new", "Move tip")
            val retry = model.step(VerificationIntent.Retry)
            assertTrue(
                "worktree changed" in
                    assertNotNull(
                        retry.verification.receipts
                            .last()
                            .attempts
                            .last()
                            .result.error,
                    ),
            )
        }

    @Test
    fun runsLiteralArgumentsBoundsOutputAndRefusesDirtyOrMovedTargets() =
        withExplorer { scope ->
            val model = planner(scope, mergeTasks())
            val dest = assertNotNull(model.preview().target)
            val runner = MergeVerifier(TestHost(testConfig()), { testChecks() }) { true }
            val literal = "a b; echo unsafe"
            val script = "import sys; print('x'*20000); print(chr(27)+'[31m'+sys.argv[1])"
            val check = MergeCheck("run", RemoteCommand("Run", remote.path, listOf("python3", "-c", script, literal)))
            val result = runner.execute(dest, check).result
            assertTrue(result.passed, result.error)
            assertTrue(result.truncated && result.output.length <= 16384)
            assertTrue(result.output.endsWith("$literal\n") && "[31m" !in result.output)
            val outside = MergeCheck("outside", RemoteCommand("Outside", root.path, listOf("git", "status")))
            assertNotNull(runner.execute(dest, outside).result.error)
            assertNotNull(runner.execute(dest.copy(head = "1".repeat(40)), check).result.error)
            val dirty = MergeCheck("dirty", RemoteCommand("Dirty", remote.path, listOf("touch", "new.txt")))
            assertFalse(runner.execute(dest, dirty).result.passed)
            assertNotNull(runner.execute(dest, check).result.error)
        }

    @Test
    fun stopWaitingPreservesTheMergeAndPausesVerification() =
        withExplorer { scope ->
            val started = CompletableDeferred<Unit>()
            val waiting =
                object : ProcessExecutor by TestHost(testConfig()) {
                    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                }
            val model = planner(scope, mergeTasks(), MergeVerifier(waiting, { testChecks() }) { true })
            model.preview()
            model.choose("test")
            host.allowIntegration = true
            val review = assertNotNull(model.step(GuideIntent.Review(GitAction.MERGE)).preview)
            model.dispatch(GuideIntent.Approve(review))
            started.await()
            val stopped = model.step(VerificationIntent.Stop)
            assertTrue(stopped.verification.failed)
            assertEquals(1, stopped.completed)
            assertEquals(1, host.merges())
            assertNull(stopped.preview)
            assertFalse(stopped.writing)
        }

    @Test
    fun suppliesBuildAndTestPresetsForAllTools() {
        val options = checkPresets("/repo")
        assertEquals(RemoteBuild.entries.size * 2, options.distinctBy { it.id }.size)
        assertEquals(listOf("./gradlew", "test"), options.single { it.id == "test.WRAPPER" }.command.arguments)
        assertEquals(listOf("go", "test", "./..."), options.single { it.id == "test.GO" }.command.arguments)
    }
}
