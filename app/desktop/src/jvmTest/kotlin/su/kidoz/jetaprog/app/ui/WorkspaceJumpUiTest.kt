package su.kidoz.jetaprog.app.ui

import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.TerminalLocation
import su.kidoz.jetaprog.app.TerminalLocations
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorIntent
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WorkspaceJumpUiTest {
    @Test
    fun jumpAcrossWindowsAndToADormantTerminalWithoutLosingEdits() =
        runDesktopComposeUiTest(1280, 800) {
            val root = createTempDirectory("workspace-jump").toFile().canonicalFile
            val first = root.resolve("Client").apply { mkdir() }
            val second = root.resolve("Services").apply { mkdir() }
            val home = System.setProperty("user.home", root.path)
            val windows = ProjectWindows()
            val window = windows.open.single()
            val visible = mutableStateOf(true)
            val dark = mutableStateOf(true)
            val showing = mutableStateOf(window)
            var closed = false
            try {
                val file = first.resolve("Client.kt").apply { writeText("class Client") }
                second.resolve("TaskRunner.kt").writeText("class TaskRunner")
                repeat(34) { second.resolve("Report$it.kt").writeText("class Report$it") }
                second.resolve("NotificationBus.kt").writeText("class NotificationBus")
                val other = second.resolve("Queue.kt").apply { writeText("class Queue") }
                runBlocking {
                    window.initialize()
                    window.requestOpen(first.path)
                    windows.newWindow(second.path)
                    windows.open.last().initialize()
                }
                val peer = windows.open.last()
                peer.focus = { showing.value = peer }
                val owner = checkNotNull(window.app.session.value)
                val target = checkNotNull(peer.app.session.value)
                val linked = root.resolve("linked").apply { mkdir() }
                val tree = AgentWorktree(linked.path, "feature/parser", "Update parser")
                owner.agentSessionHost.attach(tree, activate = false)
                val terminal = TerminalLocation(first.path, "Deploy logs")
                owner.recovery.value = owner.recovery.value.copy(terminals = TerminalLocations(listOf(terminal)))
                runBlocking {
                    owner.editorViewModel.perform(EditorIntent.OpenFile(file.path))
                    owner.editorViewModel.perform(EditorIntent.UpdateContent("unsaved local edits\n"))
                    target.editorViewModel.perform(EditorIntent.OpenFile(other.path))
                }
                setContent {
                    if (visible.value) {
                        key(showing.value) {
                            JetaProgTheme(darkTheme = dark.value) { MainScreen(showing.value) }
                        }
                    }
                }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                window.app.notificationCenter.dismissAll()

                fun open(label: String) {
                    onNodeWithText("Navigate").performSemanticsAction(SemanticsActions.OnClick)
                    onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
                }

                fun input() = onNode(hasSetTextAction() and hasAnyAncestor(isPopup()))
                open("Jump to Workspace…")
                onNodeWithText("Workspace").assertIsSelected()
                runOnIdle {
                    owner.gradle.state.value =
                        owner.currentBuild().copy(isRunning = true, runningTask = "verifyClient")
                }
                onNodeWithText("verifyClient").assertIsDisplayed()
                input().performTextReplacement("verifyClient")
                input().performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 10000) { owner.panelLayout.value.activeBottomPanel == "BUILD" }
                runOnIdle {
                    owner.gradle.state.value =
                        owner.currentBuild().copy(
                            isRunning = false,
                            runningTask = null,
                        )
                }
                open("Jump to Workspace…")
                input().performTextReplacement("feature/parser")
                input().performKeyInput { pressKey(Key.Enter) }
                onNodeWithContentDescription("Agent prompt").assertIsDisplayed()
                assertEquals(linked.path, owner.agentSessionHost.active.value.state.value.workspacePath)
                open("Jump to Workspace…")
                onNodeWithContentDescription("Pin Deploy logs").performClick()
                assertEquals(
                    terminal.navigationId,
                    owner.recovery.value.jumps.favorites
                        .single()
                        .key,
                )
                onNode(isPopup()).saveUiArtifacts("jump-workspace-dark")
                onNodeWithContentDescription("Unpin Deploy logs").assertIsDisplayed()
                assertNull(owner.currentTerminal)
                input().performTextReplacement("dplg")
                input().performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 10000) { owner.currentTerminal != null }
                onNodeWithText("Start new shell").assertIsDisplayed()
                val tab =
                    checkNotNull(
                        owner.currentTerminal
                            ?.state
                            ?.value
                            ?.activeTab,
                    )
                assertFalse(tab.isRunning)
                assertEquals(terminal.navigationId, tab.navigationId)
                val history = owner.recovery.value.jumps
                assertEquals(history.favorites.single(), history.recent.first())
                runOnIdle { dark.value = false }
                onNodeWithText("Search Everywhere").performClick()
                onNodeWithText("All").assertIsSelected()
                input().performTextReplacement("Services ntfbus")
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("NotificationBus.kt").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Workspace").performClick()
                input().performTextReplacement("Report")
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("Report", substring = true).fetchSemanticsNodes().size > 1
                }
                input().performKeyInput { repeat(30) { pressKey(Key.DirectionDown) } }
                onNodeWithText("Show more results").assertIsDisplayed()
                input().performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 10000) { owner.navigationViewModel.state.value.resultsLimit == 60 }
                waitUntil(
                    timeoutMillis = 10000,
                ) { onAllNodesWithText("Show more results").fetchSemanticsNodes().isEmpty() }
                assertEquals(
                    listOf("Queue.kt"),
                    target.editorViewModel.state.value.tabs
                        .map { it.name },
                )
                input().performTextReplacement("Services tskr")
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("TaskRunner.kt").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("TaskRunner.kt").assertIsDisplayed()
                onNode(isPopup()).saveUiArtifacts("jump-workspace-light")
                input().performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 10000) {
                    target.editorViewModel.state.value.activeTab
                        ?.name == "TaskRunner.kt"
                }
                assertTrue(showing.value === peer)
                assertEquals("unsaved local edits\n", owner.editorViewModel.state.value.content)
                assertEquals(
                    JumpKind.FILE,
                    owner.recovery.value.jumps.recent
                        .first()
                        .kind,
                )
                assertNull(target.currentTerminal)
                val saved = owner.recovery.value.jumps
                runOnIdle { visible.value = false }
                waitForIdle()
                runBlocking { windows.open.toList().forEach { it.app.shutdown() } }
                closed = true
                val next = ProjectWindows().open.single()
                try {
                    runBlocking {
                        next.initialize()
                        next.requestOpen(first.path)
                    }
                    val reopened = checkNotNull(next.app.session.value)
                    assertEquals(saved, reopened.recovery.value.jumps)
                    assertNull(reopened.currentTerminal)
                    assertEquals(
                        terminal.navigationId,
                        reopened.recovery.value.terminals.tabs
                            .single()
                            .navigationId,
                    )
                } finally {
                    runBlocking { next.app.shutdown() }
                }
            } finally {
                runOnIdle { visible.value = false }
                waitForIdle()
                if (!closed) runBlocking { windows.open.toList().forEach { it.app.shutdown() } }
                System.setProperty("user.home", home)
                root.deleteRecursively()
            }
        }
}
