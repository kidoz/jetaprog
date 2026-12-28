package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.gallery.ParallelTasksSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ParallelTasksUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun planInLightAndDarkThemesSkipsBlankRowsAndDisablesEmptyBatch() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 680) {
                setContent { JetaProgTheme(darkTheme = dark) { ParallelTasksSpecimen() } }
                onNodeWithText("Launch 2 tasks").assertIsDisplayed()
                onRoot().saveUiArtifacts("parallel-task-plan-$dark")
                onNodeWithContentDescription("Task for main").performTextReplacement("   ")
                onNodeWithText("Launch 1 task").assertIsDisplayed()
                onNodeWithContentDescription("Task for agent/cart").performTextReplacement("")
                onNodeWithText("Launch 0 tasks").assertIsNotEnabled()
                onNodeWithText("Commit or stash changes first").performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun launchesDistinctTasksAndNavigatesFromProgressToReadOnlyReview() =
        withExplorer {
            val linked = worktreeFixture()
            val sync = RemoteCopies(SshTransport(TestHost(testConfig())), storage)
            val cart = target.copy(folder = linked.path)
            saveDashboardCopy()
            sync.download(sync.compare(cart)) { false }
            val path = copies.directory(cart).path
            val batches = mutableListOf<List<TaskAssignment>>()
            val chat = mutableStateOf(RemoteChatState(status = ChatStatus.READY))
            val second = mutableStateOf(RemoteChatState(status = ChatStatus.OFFLINE))
            val stops = mutableListOf<String>()
            runDesktopComposeUiTest(950, 710) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            DashboardModel(copies, scope, { _, _, tasks ->
                                batches.add(tasks)
                                null
                            }) { error("Unexpected open") }
                        }
                    LaunchedEffect(model) { model.load(local.path) }
                    val state by model.state.collectAsState()
                    val actions =
                        DashboardActions(model::dispatch, {}, {}) { item, event ->
                            if (event == ChatIntent.Stop) stops.add(item.path)
                        }
                    JetaProgTheme {
                        RemoteDashboardPanel(
                            state,
                            local.path,
                            mapOf(local.path to chat.value, path to second.value),
                            actions,
                        )
                    }
                }
                awaitLabel("Worktree agents…")
                onNodeWithText("Worktree agents…").performClick()
                onNodeWithText("Read worktrees").performClick()
                awaitLabel("Assign tasks…")
                onNodeWithText("Assign tasks…").performClick()
                onNodeWithContentDescription("Task for main").performTextReplacement("first task")
                onNodeWithContentDescription("Task for agent/cart").performTextReplacement("other task")
                assertTrue(batches.isEmpty())
                second.value = second.value.copy(draft = "keep me")
                onNodeWithText("Launch 2 tasks").assertIsNotEnabled()
                second.value = second.value.copy(draft = "")
                onNodeWithText("Launch 2 tasks").performClick()
                val tasks = batches.single()
                assertEquals(
                    mapOf(target to "first task", cart to "other task"),
                    tasks.associate { it.copy.target to it.prompt },
                )
                val head = tasks.first().row.head
                chat.value = chat.value.copy(task = WorktreeTask("main", head), status = ChatStatus.CONNECTING)
                val run = WorktreeTask("agent/cart", head, TaskPhase.RUNNING)
                second.value = second.value.copy(task = run, status = ChatStatus.BUSY)
                onNodeWithText("first task", substring = true).assertDoesNotExist()
                onNodeWithText("Task · Queued · main").assertIsDisplayed()
                onNodeWithText("Task · Running · agent/cart").assertIsDisplayed()
                onRoot().saveUiArtifacts("parallel-task-progress")
                onNodeWithText("Cancel task").performClick()
                onNodeWithText("Stop task").performClick()
                assertEquals(listOf(local.path, path), stops)
                linked.resolve("Cart.kt").writeText("changed")
                fixtureGit("-C", linked.path, "commit", "-am", "Change")
                second.value =
                    second.value.copy(task = run.copy(phase = TaskPhase.COMPLETED), status = ChatStatus.READY)
                onNodeWithText("Review result").performClick()
                awaitLabel("Committed · 1")
                onRoot().saveUiArtifacts("parallel-task-result")
                onNodeWithContentDescription("Show committed diff for Cart.kt").performClick()
                awaitLabel("Change 1 of 1")
                onNodeWithText("Stage file").assertDoesNotExist()
                onNodeWithText("Revert").assertDoesNotExist()
                onRoot().saveUiArtifacts("parallel-task-diff")
                onNodeWithText("Back to files").performClick()
                onNodeWithText("Back to worktrees").performClick()
                onNodeWithText("Task · Completed · agent/cart").assertIsDisplayed()
            }
        }
}
