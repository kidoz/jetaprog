package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val REPO = "example/shop"
private const val REMOTE = "https://github.com/$REPO.git"
private const val ACTIONS = "https://github.com/$REPO/actions/runs/918/job/7"
private val sha = "a".repeat(40)
private val failure = PullCheck("Unit", "Build", ACTIONS, "FAILURE")

private fun sample(
    branch: String = "feature",
    revision: String = sha,
) = GitHubPull(
    42,
    "Shipping",
    "https://github.com/$REPO/pull/42",
    "OPEN",
    branch,
    revision,
    "main",
    false,
    statusCheckRollup = listOf(failure),
)

/** The sole push destination in these tests is a temporary local bare repository. */
private class PullCommands(
    val bare: File? = null,
    private val real: ProcessExecutor = JvmProcessExecutor(),
) : ProcessExecutor by real {
    val calls = mutableListOf<ProcessConfig>()
    var pull: GitHubPull? = sample()
    var runSha = sha
    var local = sha
    var pushUrl = REMOTE
    var denied = false
    var merged = false

    override suspend fun execute(
        command: List<String>,
        workingDirectory: String?,
        environment: Map<String, String>,
        timeoutMillis: Long,
    ): Result<ProcessResult> {
        if (bare != null) return real.execute(command, workingDirectory, environment, timeoutMillis)
        check(command == listOf("git", "remote", "get-url", "origin"))
        return Result.success(ProcessResult(0, REMOTE, ""))
    }

    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
        calls += config
        val args = config.command
        if (args.first() == "git" && bare != null) {
            val command =
                if (args[1] == "push") {
                    assertEquals(REMOTE, args[3])
                    listOf("git", "push", "--", bare.path, args.last())
                } else {
                    args
                }
            return real.executeRaw(config.copy(command = command))
        }
        if (denied && args.first() == "gh") return Result.success(ProcessResult(1, "", "private failure"))
        val text =
            when {
                args[1] == "remote" -> pushUrl
                args[1] == "symbolic-ref" -> "feature"
                args[1] == "rev-parse" -> local
                args[1] == "check-ref-format" || args[1] == "push" -> ""
                args[1] == "pr" -> Json.encodeToString(listOfNotNull(pull))
                args[1] == "run" && "--json" in args -> """{"databaseId":918,"headSha":"$runSha"}"""
                args[1] == "run" && "--log-failed" in args -> "x".repeat(20000) + "expected true"
                args[1] == "run" && args[2] == "rerun" -> ""
                args.contains("repos/$REPO") -> """{"default_branch":"main"}"""
                args.contains("repos/$REPO/pulls") -> """{"number":42}"""
                args.contains("repos/$REPO/pulls/42/merge") -> """{"merged":$merged}"""
                args.any { "/issues/42/comments" in it } -> """[{"body":"General"}]"""
                args.any { "/pulls/42/reviews" in it } -> """[{"state":"APPROVED","user":{"login":"dev"}}]"""
                args.any { "/pulls/42/comments" in it } -> """[{"path":"Shop.kt","line":3,"body":"Check this"}]"""
                else -> error("Unexpected command $args")
            }
        return Result.success(ProcessResult(0, text, ""))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GitHubPullsTest {
    @Test
    fun createsOnPinnedCommitAndRemovesOnlyCleanMergedLinkedCheckout() =
        runBlocking {
            val root = createTempDirectory("pull integration").toFile().canonicalFile
            try {
                val repo = root.resolve("shop").apply { mkdir() }
                val bare = root.resolve("remote.git")
                val commands = PullCommands(bare)
                val client = GitHubPulls(commands)
                val launcher = GitAgentWorktreeLauncher(commands, JvmFileSystem())

                suspend fun git(vararg args: String): String {
                    val result = commands.execute(listOf("git") + args, repo.path).getOrThrow()
                    assertTrue(result.isSuccess, result.stderr)
                    return result.stdout.trim()
                }
                git("init", "-b", "main")
                git("init", "--bare", bare.path)
                git("remote", "add", "origin", REMOTE)
                git(
                    "-c",
                    "user.name=Test",
                    "-c",
                    "user.email=test@example.com",
                    "commit",
                    "--no-gpg-sign",
                    "--allow-empty",
                    "-m",
                    "Initial",
                )
                val tree = launcher.create(repo.path).getOrThrow()
                commands.pull = null
                val preview = client.load(tree.path)
                assertEquals("main", preview.base)
                val body = "Review @file and \"quotes\"\nDescription"
                client.create(preview, PullAction.Create("main", "Ship", body))
                assertEquals(
                    preview.checkout.sha,
                    git("--git-dir=${bare.path}", "rev-parse", "refs/heads/${tree.branch}"),
                )
                val create = commands.calls.last { "POST" in it.command }
                assertFalse(body in create.command)
                val json = Json.parseToJsonElement(checkNotNull(create.standardInput)).jsonObject
                assertEquals(body, json.getValue("body").jsonPrimitive.content)
                assertEquals(tree.branch, json.getValue("head").jsonPrimitive.content)
                commands.pull = sample(tree.branch, preview.checkout.sha).copy(state = "MERGED")
                val report = client.load(tree.path)
                val dirty = File(tree.path, "local.txt").apply { writeText("keep") }
                assertFailsWith<IllegalStateException> { client.checkCleanup(report) }
                assertTrue(dirty.delete())
                client.checkCleanup(report)
                launcher.removeMerged(repo.path, tree)
                assertFalse(File(tree.path).exists())
                assertEquals(preview.checkout.sha, git("rev-parse", tree.branch))
            } finally {
                root.deleteRecursively()
            }
            Unit
        }

    @Test
    fun readsCommentsAndOnlyRetriesFailuresFromThisRepositoryAndRevision() =
        runTest {
            val commands = PullCommands()
            val client = GitHubPulls(commands)
            val report = client.load("/shop")
            assertEquals(CiStatus.FAILED, report.pull?.ci)
            assertFalse(checkNotNull(report.pull).ready)
            val comments = client.comments(report)
            assertEquals(3, comments.size)
            assertTrue(comments.any { "Shop.kt:3" in it.heading })
            assertTrue(comments.any { it.heading == "dev · APPROVED" })
            val log = client.failedLog(report, failure)
            assertTrue(log.endsWith("expected true") && log.length == 16000)
            assertFailsWith<IllegalStateException> { client.merge(report) }
            val other = failure.copy(detailsUrl = ACTIONS.replace("example/shop", "someone/else"))
            assertFailsWith<IllegalStateException> { client.retry(report, other) }
            commands.runSha = "b".repeat(40)
            assertFailsWith<IllegalStateException> { client.retry(report, failure) }
            assertTrue(commands.calls.none { "rerun" in it.command })
            commands.runSha = sha
            client.retry(report, failure)
            assertEquals(
                listOf("gh", "run", "rerun", "918", "--failed", "--repo", "github.com/$REPO"),
                commands.calls.last().command,
            )
            assertTrue(commands.calls.all { it.workingDirectory == "/shop" })
        }

    @Test
    fun preventsStalePushAndMergeAndPinsTheReviewedHead() =
        runTest {
            val commands = PullCommands()
            val client = GitHubPulls(commands)
            val ready = sample().copy(statusCheckRollup = listOf(PullCheck(context = "ci", state = "SUCCESS")))
            commands.pull = ready
            val report = client.load("/shop")
            assertTrue(checkNotNull(report.pull).ready)
            commands.pull = ready.copy(headRefOid = "b".repeat(40))
            assertFailsWith<IllegalStateException> { client.merge(report) }
            val changed = client.load("/shop")
            commands.pushUrl = "https://github.com/elsewhere/shop"
            assertFailsWith<IllegalStateException> { client.publish(changed) }
            commands.pushUrl = REMOTE
            client.publish(changed)
            assertEquals(
                "$sha:refs/heads/feature",
                commands.calls
                    .last()
                    .command
                    .last(),
            )
            commands.pull = ready.copy(reviewDecision = "CHANGES_REQUESTED")
            assertFailsWith<IllegalStateException> { client.merge(report) }
            assertTrue(commands.calls.none { "PUT" in it.command })
            commands.pull = ready
            assertFailsWith<IllegalStateException> { client.merge(report) }
            commands.merged = true
            client.merge(report)
            val request = commands.calls.last()
            assertTrue("PUT" in request.command)
            assertTrue(sha in checkNotNull(request.standardInput))
            commands.pull = ready.copy(isCrossRepository = true)
            assertEquals(null, client.load("/shop").pull)
        }

    @Test
    fun monitoringIsOptInTrustGatedAndStopsWithTheCheckout() =
        runTest {
            var trusted = false
            val commands = PullCommands()
            val workspace = GitHubWorkspace(this, GitHubPulls(commands), { trusted }, { true }, 1000)
            val path = "/shop"
            workspace.submit(path, PullAction.Refresh)
            runCurrent()
            assertTrue(commands.calls.isEmpty())
            trusted = true
            workspace.submit(path, PullAction.Refresh)
            workspace.submit(path, PullAction.Refresh)
            runCurrent()
            val failed = assertNotNull(workspace.states.value[path])
            assertTrue(failed.failed)
            val count = commands.calls.size
            advanceTimeBy(3000)
            assertEquals(count, commands.calls.size)
            workspace.watch(path, true)
            commands.pull = sample().copy(statusCheckRollup = listOf(PullCheck(status = "IN_PROGRESS")))
            advanceTimeBy(1001)
            val updated = workspace.states.value.getValue(path)
            assertEquals("#42 · CI pending", updated.badge)
            assertEquals(2, updated.events.size)
            commands.denied = true
            advanceTimeBy(1001)
            val problem =
                workspace.states.value
                    .getValue(path)
                    .error
            assertFalse("private failure" in checkNotNull(problem))
            workspace.forget(path)
            val stopped = commands.calls.size
            advanceTimeBy(3000)
            assertEquals(stopped, commands.calls.size)
            assertTrue(workspace.states.value.isEmpty())
            workspace.shutdown()
        }
}
