package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.SplitTool
import su.kidoz.jetaprog.app.TerminalLocation
import su.kidoz.jetaprog.app.TerminalLocations
import su.kidoz.jetaprog.app.WorkspaceSplit
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WorkspaceSplitUiTest {
    @Test
    fun rightBelowAndCompactModesKeepThePreferredSizeAndResetByKeyboard() =
        runDesktopComposeUiTest(1100, 800) {
            val width = mutableStateOf(1024)
            val height = mutableStateOf(720)
            val current = mutableStateOf(WorkspaceSplit(SplitTool.BROWSER))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(width.value.dp, height.value.dp)) {
                        WorkspaceSplitLayout(
                            current.value,
                            Modifier.fillMaxSize(),
                            { current.value = it },
                            {},
                            { Text("Extra") },
                        ) { Text("Primary") }
                    }
                }
            }

            fun primary() = onNodeWithText("Primary").fetchSemanticsNode().boundsInRoot

            fun extra() = onNodeWithText("Extra").fetchSemanticsNode().boundsInRoot
            assertTrue(extra().left > primary().right)
            val divider = onNodeWithContentDescription("Resize split")
            divider.performSemanticsAction(SemanticsActions.RequestFocus)
            divider.performKeyInput { pressKey(Key.DirectionLeft) }
            runOnIdle { assertTrue(current.value.percent > 50) }
            divider.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(50, current.value.percent) }
            onNodeWithContentDescription("Move split below").performClick()
            assertTrue(extra().top > primary().bottom)
            onNodeWithContentDescription("Move split right").performClick()
            runOnIdle { width.value = 410 }
            assertTrue(extra().top > primary().bottom)
            runOnIdle { height.value = 300 }
            onNodeWithText("Back to main pane").performClick()
            onNodeWithText("Primary").assertIsDisplayed()
            runOnIdle { width.value = 1024 }
            assertTrue(extra().left > primary().right)
            onNodeWithContentDescription("Close split").performClick()
            onNodeWithText("Extra").assertDoesNotExist()
        }

    @Test
    fun readerOpensOnEnterAndNavigatesCachedPages() =
        runDesktopComposeUiTest(620, 480) {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                val html =
                    if (exchange.requestURI.path == "/") {
                        """<h1>Reference</h1><a href="/detail">Read details</a>"""
                    } else {
                        "<h1>Detail page</h1>"
                    }
                val bytes = html.encodeToByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            val history = BrowserHistory()
            try {
                setContent { JetaProgTheme { WorkspaceBrowser(history) } }
                val address = onNode(hasSetTextAction())
                address.performClick()
                address.performTextReplacement("http://127.0.0.1:${server.address.port}/")
                address.performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 10000) { history.index == 0 && !history.loading }
                onNodeWithText("Read details").performClick()
                waitUntil(timeoutMillis = 10000) { history.index == 1 && !history.loading }
            } finally {
                server.stop(0)
            }
            onNodeWithText("Detail page").assertIsDisplayed()
            onNodeWithText("Back").performClick()
            onNodeWithText("Reference").assertIsDisplayed()
            onNodeWithText("Forward").performClick()
            onNodeWithText("Detail page").assertIsDisplayed()
        }

    @Test
    fun splitAndNamedLayoutSurviveAProjectRestartWithoutLaunchingAShell() =
        runDesktopComposeUiTest(1420, 860) {
            val root = Files.createTempDirectory("workspace-restart").toRealPath().toFile()
            val profile = Files.createTempDirectory("workspace-user").toFile()
            val previousHome = System.setProperty("user.home", profile.path)
            val window = ProjectWindows().open.single()
            val file = root.resolve("Entry.kt").apply { writeText("fun main() = Unit") }
            val visible = mutableStateOf(true)
            val dark = mutableStateOf(true)
            var closed = false
            try {
                check(ProcessBuilder("git", "init", "-q", "-b", "main", root.path).start().waitFor() == 0)
                runBlocking {
                    window.initialize()
                    window.requestOpen(root.path)
                }
                val session = checkNotNull(window.app.session.value)
                setContent {
                    if (visible.value) {
                        JetaProgTheme(darkTheme = dark.value) {
                            Box(Modifier.fillMaxSize().testTag("workspace")) { MainScreen(window) }
                        }
                    }
                }
                runBlocking { session.editorViewModel.perform(EditorIntent.OpenFile(file.path)) }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                window.app.notificationCenter.dismissAll()
                onNodeWithText("View").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Workspace Layouts…").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Agent").performClick()
                onNodeWithContentDescription("Agent prompt").assertIsDisplayed()
                session.agentSessionViewModel.dispatch(AgentIntent.SetComposerInput("Check this task"))
                waitUntil(timeoutMillis = 10000) {
                    session.agentSessionViewModel.state.value.composerInput ==
                        "Check this task"
                }
                onNodeWithTag("workspace").saveUiArtifacts("split-editor-agent")
                onNodeWithContentDescription("Workspace layouts").performClick()
                val fields = onAllNodes(hasSetTextAction())
                fields[fields.fetchSemanticsNodes().lastIndex].performTextReplacement("Coding")
                onNodeWithText("Save layout").performClick()
                onNodeWithText("Restore").assertIsDisplayed()
                onAllNodes(isRoot())[0].saveUiArtifacts("split-saved-layout")
                onNodeWithText("Below").performClick()
                onNodeWithText("Browser").performClick()
                runOnIdle { dark.value = false }
                onNodeWithText("Web address").assertIsDisplayed()
                onNodeWithTag("workspace").saveUiArtifacts("split-browser")
                onNodeWithContentDescription("Workspace layouts").performClick()
                onNodeWithText("Restore").performClick()
                onNodeWithContentDescription("Agent prompt").assertIsDisplayed()
                assertEquals("Check this task", session.agentSessionViewModel.state.value.composerInput)
                session.recovery.value = session.recovery.value.copy(split = WorkspaceSplit(SplitTool.DIFF))
                waitUntil(timeoutMillis = 10000) {
                    val git = session.gitViewModel.state.value
                    git.selected != null && git.isDiffLoaded
                }
                assertTrue(
                    session.gitViewModel.state.value.diff
                        .contains("fun main"),
                )
                onNodeWithContentDescription("Compare file", substring = true).assertIsDisplayed()
                onNodeWithTag("workspace").saveUiArtifacts("split-diff")
                session.terminalViewModel.restore(TerminalLocations(listOf(TerminalLocation(root.path, "Server"))))
                session.recovery.value = session.recovery.value.copy(split = WorkspaceSplit(SplitTool.TERMINAL))
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("Start new shell").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Start new shell").assertIsDisplayed()
                onNodeWithTag("workspace").saveUiArtifacts("split-terminal")
                onNodeWithContentDescription("Split Terminal pane").performClick()
                onNodeWithText("Open Diff below").performClick()
                onNodeWithContentDescription("Compare file", substring = true).assertIsDisplayed()
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("Start new shell").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Start new shell").assertIsDisplayed()
                onNodeWithTag("workspace").saveUiArtifacts("nested-terminal-diff")
                runOnIdle { dark.value = true }
                onNodeWithTag("workspace").saveUiArtifacts("nested-dark")

                runOnIdle { visible.value = false }
                waitForIdle()
                runBlocking { window.app.shutdown() }
                closed = true
                val next = ProjectWindows().open.single()
                try {
                    runBlocking {
                        next.initialize()
                        next.requestOpen(root.path)
                    }
                    val reopened = checkNotNull(next.app.session.value)
                    assertNull(reopened.currentTerminal)
                    assertEquals(SplitTool.TERMINAL, reopened.recovery.value.split.tool)
                    val pair = checkNotNull(reopened.recovery.value.split.group)
                    assertTrue(pair.below)
                    assertEquals(listOf(SplitTool.TERMINAL, SplitTool.DIFF), pair.tools)
                    assertEquals(
                        SplitTool.AGENT,
                        reopened.recovery.value.layouts
                            .single()
                            .split.tool,
                    )
                    val tab = checkNotNull(reopened.terminalViewModel.state.value.activeTab)
                    assertTrue(tab.restored && !tab.isRunning)
                    assertEquals("Server", tab.customName)
                    assertEquals("Check this task", reopened.agentSessionViewModel.state.value.composerInput)
                    assertTrue(
                        reopened.editorViewModel.state.value.tabs
                            .any { it.uri.value.endsWith("Entry.kt") },
                    )
                } finally {
                    runBlocking { next.app.shutdown() }
                }
            } finally {
                if (!closed) runBlocking { window.app.shutdown() }
                System.setProperty("user.home", previousHome)
                profile.deleteRecursively()
                root.deleteRecursively()
            }
        }
}
