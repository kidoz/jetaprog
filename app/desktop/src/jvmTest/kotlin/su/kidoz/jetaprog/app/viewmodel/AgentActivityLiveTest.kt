package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.agent.AgentBackend
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentChoice
import su.kidoz.jetaprog.app.agent.GitAgentWorkspaceReviewSource
import su.kidoz.jetaprog.app.agent.GitAgentWorktreeLauncher
import su.kidoz.jetaprog.app.agent.scanAgentCatalog
import su.kidoz.jetaprog.app.ui.agent.AgentConnection
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.ReviewScope
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Real local adapter handshake. No prompt or project data goes to a model. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AgentActivityLiveTest {
    @Test
    fun namedTaskThroughWorkspaceReview() =
        runBlocking {
            val root = createTempDirectory("agent-activity").toFile().canonicalFile
            val main = root.resolve("main").apply { mkdir() }
            val executor = JvmProcessExecutor()
            val fs = JvmFileSystem()
            val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
            Dispatchers.setMain(dispatcher)
            try {
                suspend fun git(vararg args: String) {
                    val result = executor.execute(listOf("git") + args, workingDirectory = main.path).getOrThrow()
                    check(result.isSuccess) { result.stderr }
                }
                git("init", "-b", "main")
                main.resolve("sample.txt").writeText("before\n")
                git("add", "sample.txt")
                git(
                    "-c",
                    "user.name=Test",
                    "-c",
                    "user.email=t@example.org",
                    "commit",
                    "--no-gpg-sign",
                    "-m",
                    "Fixture",
                )
                val launcher = GitAgentWorktreeLauncher(executor, fs)
                val plan = launcher.prepare(main.path).getOrThrow()
                val issue =
                    System.getenv("JETAPROG_TEST_GITHUB_ISSUE")?.let { url ->
                        git("remote", "add", "origin", url.substringBefore("/issues/"))
                        launcher.lookupIssue(plan, url).getOrThrow()
                    }
                val named = plan.copy(issue = issue)
                val tree = launcher.createNamed(main.path, named, "HEAD", issue?.label ?: "Sample task").getOrThrow()
                val launch =
                    scanAgentCatalog()
                        .mapNotNull {
                            it.launch
                        }.first { it.backend == AgentBackend.CODEX_APP_SERVER }
                withContext(dispatcher) {
                    val vm =
                        AgentSessionViewModel(
                            projectPath = tree.path,
                            fileSystem = fs,
                            checkout = AgentCheckout.WORKTREE,
                            agentChoice = AgentChoice(launch),
                            discoverAgents = { listOf(launch) },
                            workspaceReviewSource = GitAgentWorkspaceReviewSource(executor, tree.path),
                        )
                    try {
                        withTimeout(45000) {
                            if (issue != null) {
                                vm.seedTaskDraft(issue.draft)
                                vm.state.first { issue.url in it.composerInput }
                            }
                            vm.dispatch(AgentIntent.EnsureConnected)
                            vm.state.first { it.connection == AgentConnection.CONNECTED }
                            File(tree.path, "sample.txt").writeText("after\n")
                            vm.dispatch(AgentIntent.SetReviewScope(ReviewScope.WORKSPACE))
                            vm.state.first { state -> state.workspaceReview.files.any { it.path == "sample.txt" } }
                            vm.dispatch(AgentIntent.PreviewWorkspaceChange("sample.txt"))
                            vm.state.first { it.workspaceReview.preview?.contains("+after") == true }
                            vm.dispatch(AgentIntent.AddReviewComment("sample.txt", "1", "Check this change"))
                            vm.dispatch(AgentIntent.ComposeReviewFeedback)
                            val draft = vm.state.first { "Check this change" in it.composerInput }
                            if (issue != null) assertTrue(issue.url in draft.composerInput)
                            assertTrue(draft.turns.isEmpty())
                            assertEquals("before\n", main.resolve("sample.txt").readText())
                        }
                    } finally {
                        vm.shutdown()
                    }
                }
            } finally {
                Dispatchers.resetMain()
                dispatcher.close()
                root.deleteRecursively()
            }
        }
}
