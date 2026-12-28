package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.coroutineScope
import su.kidoz.jetaprog.app.gallery.TaskHistorySpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TaskJournalUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun filtersAndResetsHistoryInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 680) {
                setContent { JetaProgTheme(darkTheme = dark) { TaskHistorySpecimen() } }
                onNodeWithText("2 of 2").assertIsDisplayed()
                onNodeWithText("1m 59s").assertIsDisplayed()
                onNodeWithText("42s").assertIsDisplayed()
                onRoot().saveUiArtifacts("task-history-$dark")
                onNodeWithContentDescription("Filter tasks by project").performTextReplacement("cart")
                onNodeWithText("main").assertDoesNotExist()
                onNodeWithText("agent/cart").assertIsDisplayed()
                onNodeWithContentDescription("Filter tasks by agent").performTextReplacement("claude")
                onNodeWithText("No matching tasks").assertIsDisplayed()
                onNodeWithText("Reset").performClick()
                onNodeWithText("All statuses").performClick()
                onAllNodesWithText("Failed").onLast().performClick()
                onNodeWithText("1 of 2").assertIsDisplayed()
                onNodeWithText("main").assertDoesNotExist()
                onNodeWithText("Reset").performClick()
                onNodeWithText("main").assertIsDisplayed()
            }
        }
    }

    @Test
    fun retryFromDiskUsesAnEditableTemplateAndRequiresExplicitLaunch() =
        withExplorer {
            worktreeFixture()
            saveDashboardCopy()
            val row = checkNotNull(copies.git(target, remote.path, GitRequest(GitAction.WORKTREES)).worktrees).active
            val file = root.resolve("data/tasks.json")
            val journal = TaskJournal(file)
            journal.load()
            val task = WorktreeTask(row.branch, row.head, TaskPhase.FAILED)
            val prompt = "Check checkout totals."
            coroutineScope {
                journal.record(this, TaskRecord(target, remote.path, "codex-acp", task, savedText = prompt))
            }
            val reopened = TaskJournal(file)
            val batches = mutableListOf<List<TaskAssignment>>()
            runDesktopComposeUiTest(880, 660) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            DashboardModel(copies, scope, { _, _, tasks ->
                                batches.add(tasks)
                                null
                            }, reopened) { error("Unexpected open") }
                        }
                    LaunchedEffect(model) { model.load(local.path) }
                    val state by model.state.collectAsState()
                    val archive by reopened.state.collectAsState()
                    JetaProgTheme {
                        RemoteDashboardPanel(
                            state.copy(archive = archive),
                            local.path,
                            mapOf(local.path to RemoteChatState(status = ChatStatus.READY)),
                            DashboardActions(model::dispatch, {}, {}) { _, _ -> },
                        )
                    }
                }
                awaitLabel("Worktree agents…")
                val requests = host.requests.size
                onNodeWithText("Task history").performClick()
                onNodeWithText("Retry…").assertIsDisplayed()
                assertEquals(requests, host.requests.size)
                onNodeWithText("Review result").performClick()
                awaitLabel("Task result")
                onNodeWithText("Back to history").performClick()
                fixtureGit("checkout", "-b", "changed")
                onNodeWithText("Retry…").performClick()
                awaitLabel("This checkout has changed. Open the original task branch first.")
                onNodeWithText("Launch 1 task").assertDoesNotExist()
                onNodeWithText("Back to history").performClick()
                fixtureGit("checkout", "main")
                onNodeWithText("Retry…").performClick()
                awaitLabel("Retry task")
                onNodeWithText(prompt).assertIsDisplayed()
                onNodeWithContentDescription("Templates for main").performClick()
                onNodeWithContentDescription("Template name").performTextReplacement("Review")
                onNodeWithText("Save template").performClick()
                onNodeWithText("Append").assertIsDisplayed()
                assertEquals(prompt, reopened.state.value.templates["Review"])
                onRoot().saveUiArtifacts("task-templates")
                onNodeWithText("Back to tasks").performClick()
                onNodeWithText("Clear task").performClick()
                onNodeWithContentDescription("Templates for main").performClick()
                onNodeWithText("Use template").performClick()
                onNodeWithText(prompt).assertIsDisplayed()
                val edited = "Check checkout totals and add a test."
                onNodeWithContentDescription("Task for main").performTextReplacement(edited)
                onNodeWithText("Save task text locally for retries after restart").performClick()
                onRoot().saveUiArtifacts("task-retry")
                assertTrue(batches.isEmpty())
                onNodeWithText("Launch 1 task").performClick()
                val sent = batches.single().single()
                assertEquals(target, sent.copy.target)
                assertEquals(edited, sent.prompt)
                assertTrue(sent.keepText)
                onNodeWithText("Back to history").performClick()
                onNodeWithText("Remove…").performClick()
                assertEquals(1, reopened.state.value.records.size)
                onNodeWithText("Remove from history").performClick()
                onNodeWithText("No tasks yet").assertIsDisplayed()
                assertEquals(prompt, reopened.state.value.templates["Review"])
            }
        }
}
