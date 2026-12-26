package su.kidoz.jetaprog.app.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.SavedLayout
import su.kidoz.jetaprog.app.SplitTool
import su.kidoz.jetaprog.app.WorkspaceSplit
import su.kidoz.jetaprog.app.ui.agent.AgentConnection
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.project.state.PanelLayout
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WorkspaceAutomationUiTest {
    @Test
    fun templateStartsOnlyInTheNewWorktreeAndChecksOpenItsReview() =
        runDesktopComposeUiTest(1280, 800) {
            val root = createTempDirectory("automation-window").toFile().canonicalFile
            val project = root.resolve("Shop").apply { mkdir() }

            fun git(vararg args: String) {
                val process = ProcessBuilder("git", *args).directory(project).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor(), output)
            }
            git("init", "-q")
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
            val home = System.setProperty("user.home", root.path)
            val window = ProjectWindows().open.single()
            val visible = mutableStateOf(true)
            try {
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

                fun view(label: String) {
                    onNodeWithText("View").performSemanticsAction(SemanticsActions.OnClick)
                    onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
                }

                val preset =
                    SavedLayout("Code and chat", WorkspaceSplit(SplitTool.AGENT, percent = 41), PanelLayout(), true)
                session.recovery.update { it.saveLayout(preset) }
                view("Workspace Automation…")
                onNodeWithContentDescription(
                    "Saved layout, Keep current layout, collapsed",
                ).performScrollTo().performClick()
                onNodeWithText("Code and chat").performClick()
                onNodeWithContentDescription(
                    "Setup · runs on new worktrees only",
                ).performTextReplacement("echo ready > setup.txt")
                onNodeWithContentDescription(
                    "Build and test commands",
                ).performTextReplacement("echo checked > checked.txt")
                onNodeWithText("Run checks after successful agent turns in this chat").performScrollTo().performClick()
                onNodeWithText("Save template").performScrollTo().performClick()
                onNodeWithText("New worktree…").performScrollTo().assertIsDisplayed()
                onRoot().saveUiArtifacts("automation-template")
                onNodeWithText("New worktree…").performClick()
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Fix bug").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Create worktree").performScrollTo().performClick()
                val host = session.agentSessionHost
                waitUntil(timeoutMillis = 15000) {
                    session.recovery.value.workflowHistory
                        .isNotEmpty()
                }
                assertEquals(preset.split, session.recovery.value.split)
                val linked = host.worktrees.value.single()
                val directory = java.io.File(linked.tree.path)
                assertEquals("ready", directory.resolve("setup.txt").readText().trim())
                assertTrue(!project.resolve("setup.txt").exists())
                val template =
                    session.recovery.value.templates
                        .single()
                assertTrue(template.automatic)
                waitUntil(timeoutMillis = 10000) { linked.session.state.value.composerInput == template.instructions }
                assertEquals(AgentConnection.DISCONNECTED, linked.session.state.value.connection)
                assertEquals(
                    template,
                    linked.session.workflow.value
                        ?.template,
                )
                assertTrue(!directory.resolve("checked.txt").exists())
                view("Agent Activity Center")
                onNodeWithText("Workflows").performClick()
                onNodeWithText("Fix bug · Setup · Passed").assertIsDisplayed()
                onNodeWithText("Show log").performClick()
                onRoot().saveUiArtifacts("automation-runs")
                onNodeWithText("Templates").performClick()
                onNodeWithText("Run checks").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10000) { session.recovery.value.workflowHistory.size == 2 }
                assertEquals("checked", directory.resolve("checked.txt").readText().trim())
                assertTrue(!project.resolve("checked.txt").exists())
                waitUntil(timeoutMillis = 10000) { linked.session.state.value.reviewVisible }
                assertTrue(!host.main.state.value.reviewVisible)
            } finally {
                runOnIdle { visible.value = false }
                waitForIdle()
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", home)
                root.deleteRecursively()
            }
        }
}
