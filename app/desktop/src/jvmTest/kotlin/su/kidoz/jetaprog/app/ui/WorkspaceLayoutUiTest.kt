package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.panels.BottomPanel
import su.kidoz.jetaprog.app.ui.panels.BottomTab
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WorkspaceLayoutUiTest {
    @Test
    fun overflowKeepsTheSelectedToolVisibleAndFindsHiddenToolsByKeyboard() =
        runDesktopComposeUiTest(1500, 600) {
            val width = mutableStateOf(300)
            val active = mutableStateOf(BottomTab.TERMINAL)
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(width.value.dp, 540.dp)) {
                        BottomPanel(
                            selectedTab = active.value,
                            problemsCount = 37,
                            failedTestsCount = 5,
                            onSelectTab = { active.value = it },
                            onClose = {},
                        ) {}
                    }
                }
            }
            onNodeWithText("Terminal").assertIsSelected().assertIsDisplayed()
            onNodeWithText("42").assertIsDisplayed()
            onNodeWithContentDescription("More tools").performClick()
            onNode(hasSetTextAction()).assertIsFocused().performTextInput("query")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Query Results").assertIsSelected().assertIsDisplayed()
            runOnIdle { width.value = 860 }
            onNodeWithText("Query Results").assertIsSelected().assertIsDisplayed()
            onNodeWithText("37").assertIsDisplayed()
            runOnIdle { width.value = 1480 }
            onNodeWithText("Python").assertDoesNotExist()
            onNodeWithText("Query Results").assertIsSelected().assertIsDisplayed()
            onNodeWithText("Terminal").performClick()
            onNodeWithText("Query Results").assertDoesNotExist()
            onRoot().saveUiArtifacts("bottom-tools-wide")
            onNodeWithContentDescription("More tools").performClick()
            onNodeWithText("Scratches & Notes").assertIsDisplayed()
            onNodeWithText(".NET").assertIsDisplayed()
            onNodeWithText("Python").performClick()
            onNodeWithText("Python").assertIsSelected().assertIsDisplayed()
            onNodeWithText("Terminal").performClick()
            onNodeWithText("Terminal").assertIsSelected().assertIsDisplayed()
        }

    @Test
    fun dockedAgentRetainsSendAboveBuildAndKeepsWarningsOffThePrompt() =
        runDesktopComposeUiTest(1280, 720) {
            val profile = Files.createTempDirectory("agent-layout-user").toFile()
            val previousHome = System.setProperty("user.home", profile.path)
            val window = ProjectWindows().open.single()
            val root = profile.resolve("atlas").apply { mkdir() }
            val scale = mutableStateOf(1f)
            try {
                check(ProcessBuilder("git", "init", "-q", "-b", "main", root.path).start().waitFor() == 0)
                runBlocking {
                    window.initialize()
                    window.requestOpen(root.path)
                }
                val session = checkNotNull(window.app.session.value)
                setContent {
                    val small = scale.value == 1f
                    Box(Modifier.size(if (small) 720.dp else 1280.dp, if (small) 480.dp else 720.dp)) {
                        JetaProgTheme(uiScale = scale.value) { MainScreen(window) }
                    }
                }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                onNodeWithContentDescription("AI Agent").performClick()
                val agent = session.agentSessionViewModel
                agent.dispatch(AgentIntent.DockToToolWindow)
                waitUntil(timeoutMillis = 10000) { agent.state.value.docked }
                onNodeWithContentDescription("Build").performClick()
                window.app.notificationCenter.warning("First warning")
                window.app.notificationCenter.warning("Last warning")
                for (factor in listOf(1f, 1.25f, 1.5f)) {
                    runOnIdle { scale.value = factor }
                    for (lines in listOf(1, 3, 10)) {
                        val draft = (1..lines).joinToString("\n") { "Test $it" }
                        agent.dispatch(AgentIntent.SetComposerInput(draft))
                        waitUntil(timeoutMillis = 10000) { agent.state.value.composerInput == draft }
                        val send = onNodeWithContentDescription("Send").assertIsDisplayed().fetchSemanticsNode()
                        assertTrue(send.boundsInRoot.height >= 32 * factor)
                        val prompt =
                            onNodeWithContentDescription(
                                "Agent prompt",
                            ).assertIsDisplayed().fetchSemanticsNode()
                        assertTrue(prompt.boundsInRoot.height >= 18 * factor)
                        onNodeWithText("Last warning").assertDoesNotExist()
                    }
                }
                val inbox = onNodeWithContentDescription("Notifications (", substring = true)
                inbox.assertIsDisplayed().performClick()
                onNodeWithText("Last warning").assertIsDisplayed()
                onNodeWithText("First warning").assertIsDisplayed()
                onNodeWithText("Close").performClick()
                onNodeWithContentDescription("Send").assertIsDisplayed()
            } finally {
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", previousHome)
                profile.deleteRecursively()
            }
        }

    @Test
    fun branchSelectorMovesToTheStatusBarOnlyWhenItCannotFitInTheToolbar() =
        runDesktopComposeUiTest(1280, 800) {
            val profile = Files.createTempDirectory("branch-layout-user").toFile()
            val previousHome = System.setProperty("user.home", profile.path)
            val window = ProjectWindows().open.single()
            val root = Files.createTempDirectory("branch-layout").toRealPath().toFile()
            val width = mutableStateOf(1280)
            val dark = mutableStateOf(true)
            try {
                check(ProcessBuilder("git", "init", "-q", "-b", "main", root.path).start().waitFor() == 0)
                root.resolve("notes.txt").writeText("Local edit")
                runBlocking {
                    window.initialize()
                    window.requestOpen(root.path)
                }
                setContent {
                    Box(Modifier.size(width.value.dp, 800.dp).testTag("workspace")) {
                        JetaProgTheme(darkTheme = dark.value) { MainScreen(window) }
                    }
                }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("1 change").fetchSemanticsNodes().isNotEmpty() }
                for (darkTheme in listOf(true, false)) {
                    dark.value = darkTheme
                    for (windowWidth in listOf(1280, 400, 1280)) {
                        width.value = windowWidth
                        waitForIdle()
                        onNodeWithText("1 change").assertIsDisplayed()
                        val selector = onNodeWithContentDescription("Branch: main").assertIsDisplayed()
                        val bounds = selector.fetchSemanticsNode().boundsInRoot
                        val workspace = onNodeWithTag("workspace").fetchSemanticsNode().boundsInRoot
                        assertEquals(windowWidth == 1280, bounds.center.y < workspace.center.y)
                        onNodeWithTag("workspace").saveUiArtifacts("branch-layout-$windowWidth-$darkTheme")
                    }
                }
            } finally {
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", previousHome)
                profile.deleteRecursively()
                root.deleteRecursively()
            }
        }

    @Test
    fun historySearchKeepsItsQueryAcrossBottomTabSwitches() =
        runDesktopComposeUiTest(1280, 800) {
            val profile = Files.createTempDirectory("history-layout-user").toFile()
            val previousHome = System.setProperty("user.home", profile.path)
            val window = ProjectWindows().open.single()
            val root = Files.createTempDirectory("history-layout").toRealPath().toFile()
            try {
                check(ProcessBuilder("git", "init", "-q", root.path).start().waitFor() == 0)
                runBlocking {
                    window.initialize()
                    window.requestOpen(root.path)
                }
                setContent { JetaProgTheme { MainScreen(window) } }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                onNodeWithContentDescription("Version Control").performClick()
                val search = onNodeWithContentDescription("Message, author, ref or hash")
                waitUntil(timeoutMillis = 10000) { runCatching { search.assertIsDisplayed() }.isSuccess }
                search.performClick().assertIsFocused().performTextInput("retries")
                onNodeWithText("Problems").performClick()
                search.assertDoesNotExist()
                onNodeWithText("History").performClick()
                onNodeWithText("retries").assertIsDisplayed()
                onNodeWithContentDescription("Clear Message, author, ref or hash").performClick()
                onNodeWithText("retries").assertDoesNotExist()
            } finally {
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", previousHome)
                profile.deleteRecursively()
                root.deleteRecursively()
            }
        }

    @Test
    fun toolsKeepTheirPositionsAndCompactViewsReturnToVisibleCode() =
        runDesktopComposeUiTest(1280, 800) {
            val profile = Files.createTempDirectory("workspace-layout-user").toFile()
            val previousHome = System.setProperty("user.home", profile.path)
            val window = ProjectWindows().open.single()
            val root = Files.createTempDirectory("workspace-layout").toRealPath().toFile()
            val file = root.resolve("Entry.kt").apply { writeText("fun main() = Unit") }
            val folder = root.resolve("ai-agents-standards-v3.25.1-update").apply { mkdir() }
            root.resolve("ai-agents-standards-v3.26.0-update").mkdir()
            val width = mutableStateOf(1280)
            val height = mutableStateOf(770)
            val scale = mutableStateOf(1f)
            try {
                runBlocking {
                    window.initialize()
                    window.requestOpen(root.path)
                }
                val editor = checkNotNull(window.app.session.value).editorViewModel
                setContent {
                    Box(Modifier.size(width.value.dp, height.value.dp).testTag("workspace")) {
                        JetaProgTheme(darkTheme = true, uiScale = scale.value) { MainScreen(window) }
                    }
                }
                runBlocking { editor.perform(EditorIntent.OpenFile(file.path)) }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                waitUntil(timeoutMillis = 10000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }

                fun positions() =
                    listOf("AI Agent", "Build", "Version Control", "Settings").map {
                        onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot
                    }
                val initial = positions()
                onNodeWithText("VCS").performClick()
                onNodeWithText("Show Version Control").performClick()
                onNodeWithText("History").assertIsSelected().assertIsDisplayed()
                onNodeWithContentDescription("Version Control").assertIsSelected()
                onNodeWithText("No repository found").assertIsDisplayed()
                onNode(hasSetTextAction()).assertIsDisplayed()
                val terminal = onNodeWithText("Terminal").fetchSemanticsNode().boundsInRoot
                val history = onNodeWithText("History").fetchSemanticsNode().boundsInRoot
                assertEquals(initial, positions())
                assertEquals(terminal.right, history.left)
                val settings =
                    onNodeWithContentDescription("Settings").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(settings.right <= terminal.left && settings.top > terminal.bottom)
                val changes = onNodeWithText("No repository found").fetchSemanticsNode().boundsInRoot
                assertTrue(terminal.left <= changes.left && changes.bottom < terminal.top)
                onNodeWithText("Problems").performClick()
                onNodeWithContentDescription("Version Control").assertIsSelected()
                onNodeWithContentDescription("Project").performClick()
                onNodeWithContentDescription("Project").assertIsSelected()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(folder.name).fetchSemanticsNodes().isNotEmpty() }
                val row = onNodeWithText(folder.name)
                row.performSemanticsAction(SemanticsActions.RequestFocus)
                row.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
                val dialog = onNode(isDialog()).fetchSemanticsNode().boundsInRoot
                val workspace = onNodeWithTag("workspace").fetchSemanticsNode().boundsInRoot
                assertEquals(workspace.center.x, dialog.center.x, 1f)
                assertEquals(workspace.center.y, dialog.center.y, 1f)
                onNodeWithTag("workspace").saveUiArtifacts("workspace-delete-folder")
                onNodeWithText("Cancel").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                row.assertIsFocused()
                assertTrue(folder.exists())
                onNodeWithText("No repository found").assertDoesNotExist()
                onNodeWithText("Problems").assertIsSelected()
                onNodeWithContentDescription("Version Control").performClick()
                onNodeWithText("Problems").assertIsSelected()
                onNodeWithText("History").performClick()
                onNodeWithContentDescription("Version Control").performClick()
                onNodeWithText("History").assertIsSelected()
                onNodeWithContentDescription("Close panel").performClick()
                onNodeWithContentDescription("Project").performClick()
                assertEquals(initial, positions())
                onNodeWithContentDescription("Build").performSemanticsAction(SemanticsActions.OnClick)
                repeat(2) { index ->
                    onNodeWithText("View").performSemanticsAction(SemanticsActions.OnClick)
                    onNodeWithText("Debug tools").performSemanticsAction(SemanticsActions.OnClick)
                    val expected = if (index == 0) "Debug tools" else "Project"
                    onNodeWithContentDescription(expected).assertIsSelected()
                    onNodeWithContentDescription("Build").assertIsSelected()
                }
                onNodeWithContentDescription("Build").performSemanticsAction(SemanticsActions.OnClick)
                repeat(10) { index ->
                    onNodeWithContentDescription("Build").performClick()
                    assertEquals(initial, positions())
                    if (index == 0) onNodeWithTag("workspace").saveUiArtifacts("workspace-build")
                }
                onNodeWithContentDescription("Debug tools").performClick()
                onNodeWithText("Choose a runnable target to debug.").assertIsDisplayed()
                onNodeWithContentDescription("Debug tools").performClick()
                onNodeWithText("Choose a runnable target to debug.").assertDoesNotExist()
                onNodeWithTag("workspace").performMouseInput { moveTo(center) }
                for (factor in listOf(1f, 1.25f, 1.5f, 2f)) {
                    width.value = if (factor == 2f) 640 else 720
                    height.value = if (factor == 2f) 390 else 480
                    scale.value = factor
                    waitForIdle()
                    val bounds = onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
                    assertTrue(bounds.width > 200 && bounds.height > 0, "Editor at $factor × was $bounds")
                    onNodeWithTag("workspace").saveUiArtifacts("workspace-scale-$factor")
                }
                onNode(hasSetTextAction()).performTextInput("//")
                waitUntil(timeoutMillis = 5000) {
                    editor.state.value.content
                        .contains("//")
                }
                scale.value = 1.5f
                width.value = 720
                height.value = 480
                waitForIdle()
                onNodeWithContentDescription("Project").performClick()
                onNodeWithText("Back to editor").performClick()
                onNode(hasSetTextAction()).assertIsDisplayed()
                width.value = 1280
                height.value = 770
                scale.value = 1f
                waitForIdle()
                assertEquals(initial, positions())
            } finally {
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", previousHome)
                profile.deleteRecursively()
                root.deleteRecursively()
            }
        }
}
