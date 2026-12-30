package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.GitHubPull
import su.kidoz.jetaprog.app.agent.PullAction
import su.kidoz.jetaprog.app.agent.PullAuthor
import su.kidoz.jetaprog.app.agent.PullCheck
import su.kidoz.jetaprog.app.agent.PullCheckout
import su.kidoz.jetaprog.app.agent.PullComment
import su.kidoz.jetaprog.app.agent.PullReport
import su.kidoz.jetaprog.app.agent.PullState
import su.kidoz.jetaprog.app.ui.MainScreen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GitHubPullUiTest {
    private val checkout = PullCheckout("/shop/postal", "example/shop", "fix/postal", "c819aaa4")
    private val check = PullCheck("Unit tests", "Linux", "https://github.com/example/shop/actions/runs/918", "FAILURE")
    private val pull =
        GitHubPull(
            42,
            "Handle empty postal codes",
            "https://github.com/example/shop/pull/42",
            "OPEN",
            checkout.branch,
            checkout.sha,
            "main",
            false,
            statusCheckRollup = listOf(check),
        )
    private val report = PullReport(checkout, "main", pull)

    @Test
    fun openingFromViewReportsMissingOriginWithoutStartingAnAgent() =
        runDesktopComposeUiTest(1280, 800) {
            val root = createTempDirectory("pull-window").toFile().canonicalFile
            val project = root.resolve("Shop").apply { mkdir() }
            val home = System.setProperty("user.home", root.path)
            val window = ProjectWindows().open.single()
            val visible = mutableStateOf(true)
            try {
                val init = ProcessBuilder("git", "init", "-q").directory(project).start()
                assertEquals(0, init.waitFor())
                runBlocking {
                    window.initialize()
                    window.requestOpen(project.path)
                }
                val session = checkNotNull(window.app.session.value)
                setContent {
                    if (visible.value) JetaProgTheme { MainScreen(window) }
                }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                window.app.notificationCenter.dismissAll()
                assertEquals(emptyMap(), session.github.states.value)
                onNodeWithText("View").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("GitHub Pull Requests…").performSemanticsAction(SemanticsActions.OnClick)
                val message = "Set origin to a GitHub.com repository."
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(message).assertIsDisplayed()
                assertEquals(AgentConnection.DISCONNECTED, session.agentSessionHost.main.state.value.connection)
            } finally {
                runOnIdle { visible.value = false }
                waitForIdle()
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", home)
                root.deleteRecursively()
            }
        }

    @Test
    fun previewsAndChecksInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 680) {
                val state = mutableStateOf(PullState(report))
                val actions = mutableListOf<PullAction>()
                val drafts = mutableListOf<String>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        GitHubPullDialog(state.value, checkout.path, true, { actions += it }, {}, { drafts += it }, {})
                    }
                }
                onNodeWithText("Merge…").assertIsNotEnabled()
                onNodeWithText("Retry failed jobs…").performScrollTo().performClick()
                assertTrue(actions.isEmpty())
                onNodeWithText("Cancel").performClick()
                onNodeWithText("Failed log").performScrollTo().performClick()
                assertEquals(PullAction.Log(check), actions.single())
                runOnIdle { state.value = state.value.copy(log = check to "Expected a postal code") }
                onNodeWithText("Expected a postal code").performScrollTo().assertIsDisplayed()
                onRoot().saveUiArtifacts("github-checks-$dark")
                onNodeWithText("Draft fix for agent").performScrollTo().performClick()
                assertTrue(drafts.single().contains("Expected a postal code"))
                assertTrue(drafts.single().contains("PR head ${pull.headRefOid}"))
                val draft = appendPullEvidence("Keep my draft", drafts.single())
                assertEquals("Keep my draft\n\n${drafts.single()}", draft)
                assertEquals(draft, appendPullEvidence(draft, drafts.single()))
                onNodeWithText("Review comments").performScrollTo().performClick()
                assertEquals(PullAction.Comments, actions.last())
                val comment = PullComment(PullAuthor("dev"), "Add a regression test", "Address.kt", 29)
                runOnIdle { state.value = state.value.copy(comments = listOf(comment)) }
                onNodeWithText("dev · Address.kt:29").performScrollTo().assertIsDisplayed()
                onNodeWithText("Draft response for agent").performScrollTo().performClick()
                assertTrue(drafts.last().contains("Add a regression test"))
                assertEquals(2, actions.size)
            }
        }
    }

    @Test
    fun requiresExplicitCreateMergeAndCleanup() =
        runDesktopComposeUiTest(960, 720) {
            val actions = mutableListOf<PullAction>()
            val state = mutableStateOf(PullState(report.copy(pull = null)))
            setContent {
                JetaProgTheme {
                    GitHubPullDialog(state.value, checkout.path, true, { actions += it }, {}, {}, {})
                }
            }
            onNodeWithText("Push and create PR…").assertIsNotEnabled()
            onNodeWithContentDescription("Pull request title").performTextReplacement("Postal codes")
            onNodeWithContentDescription("Description").performTextReplacement("Keep this optional")
            onNodeWithText("Push and create PR…").performClick()
            assertTrue(actions.isEmpty())
            onNodeWithText("Confirm").performClick()
            assertEquals(PullAction.Create("main", "Postal codes", "Keep this optional"), actions.single())
            runOnIdle { state.value = PullState(report.copy(pull = pull.copy(statusCheckRollup = emptyList()))) }
            onNodeWithText("Merge…").performClick()
            assertEquals(1, actions.size)
            onNodeWithText("Confirm").performClick()
            assertEquals(PullAction.Merge, actions.last())
            runOnIdle { state.value = PullState(report.copy(pull = pull.copy(state = "MERGED"))) }
            onNodeWithText("Remove worktree…").performClick()
            onNodeWithText("Confirm").performClick()
            assertEquals(PullAction.Cleanup, actions.last())
        }

    @Test
    fun ciBadgeAndContextMenuStayWithTheirCheckout() =
        runDesktopComposeUiTest(900, 420) {
            val summary = AgentCheckoutSummary(AgentCheckout.MAIN, "Main", path = "/shop", active = true)
            val linked =
                AgentCheckoutSummary(
                    AgentCheckout.WORKTREE,
                    "Postal",
                    path = checkout.path,
                    taskName = "Postal",
                    pullLabel = pull.badge,
                )
            val opened = mutableListOf<String>()
            val actions = AgentWorkspaceSwitcherActions(onSelectCheckout = {}, onPullRequest = { opened += it })
            setContent {
                JetaProgTheme {
                    AgentSessionTabs(AgentWorkspaceSwitcherState(summary, worktree = linked), actions)
                }
            }
            onNodeWithText("Main").assertIsDisplayed()
            onNodeWithText("#42 · CI failed · Postal").performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("GitHub Pull Requests…").performClick()
            assertEquals(listOf(checkout.path), opened)
        }

    @Test
    fun activityShowsCiFailureAndRoutesToTheRightCheckout() =
        runDesktopComposeUiTest(900, 600) {
            val state = PullState().refreshed(report, null)
            val summary = AgentCheckoutSummary(AgentCheckout.WORKTREE, "Postal", path = checkout.path)
            val waiting =
                summary.copy(
                    status = AgentSessionStatus.WAITING_APPROVAL,
                    statusLabel = "Waiting for approval",
                    pendingFiles = 1,
                    isRunning = true,
                )
            val row = mutableStateOf(SessionActivity(waiting, reviewed = 4, github = state))
            val opened = mutableListOf<Pair<String, ActivityTarget>>()
            setContent {
                JetaProgTheme {
                    ActivityDialog(listOf(row.value), false, {}, {}) { item, target ->
                        opened += item.summary.path to target
                    }
                }
            }
            onNodeWithText("Failed 1").performClick()
            onNodeWithText("Needs you 1").assertIsDisplayed()
            onNodeWithText("Waiting for approval").assertIsDisplayed()
            onNodeWithText("CI failed").assertIsDisplayed()
            onNodeWithText("4 of 5 reviewed").assertIsDisplayed()
            onNodeWithText("View request").performClick()
            assertEquals(checkout.path to ActivityTarget.CHAT, opened.single())
            runOnIdle { row.value = row.value.copy(summary = summary.copy(pendingFiles = 1)) }
            onNodeWithText("View request").assertDoesNotExist()
            onNodeWithText("Review (1)").assertIsDisplayed()
            onNodeWithText("CI failed").assertIsDisplayed()
            runOnIdle { row.value = row.value.copy(summary = summary, reviewed = 5) }
            onNodeWithText("Review (1)").assertDoesNotExist()
            onNodeWithText("#42 · CI failed").assertIsDisplayed()
            onNodeWithText("GitHub").performClick()
            assertEquals(checkout.path to ActivityTarget.GITHUB, opened.last())
        }
}
