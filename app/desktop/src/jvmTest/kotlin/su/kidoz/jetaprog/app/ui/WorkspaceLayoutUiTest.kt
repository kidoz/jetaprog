package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WorkspaceLayoutUiTest {
    @Test
    fun toolsKeepTheirPositionsAndCompactViewsReturnToVisibleCode() =
        runDesktopComposeUiTest(1280, 800) {
            val profile = Files.createTempDirectory("workspace-layout-user").toFile()
            val previousHome = System.setProperty("user.home", profile.path)
            val window = ProjectWindows().open.single()
            val root = Files.createTempDirectory("workspace-layout").toRealPath().toFile()
            val file = root.resolve("Entry.kt").apply { writeText("fun main() = Unit") }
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
                waitUntil(timeoutMillis = 10000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }

                fun positions() =
                    listOf("AI Agent", "Settings", "Version Control").map {
                        onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot
                    }
                val initial = positions()
                onNodeWithText("VCS").performClick()
                onNodeWithText("Show Version Control").performClick()
                onNodeWithText("Version Control").assertIsSelected().assertIsDisplayed()
                onNodeWithContentDescription("Version Control").assertIsSelected()
                onNodeWithContentDescription("Project").assertIsSelected()
                onNode(hasSetTextAction()).assertIsDisplayed()
                val debugger = onNodeWithText("Debugger").fetchSemanticsNode().boundsInRoot
                val versionControl = onNodeWithText("Version Control").fetchSemanticsNode().boundsInRoot
                assertEquals(debugger.right, versionControl.left)
                onNodeWithText("Problems").performClick()
                onNodeWithText("Version Control").performClick()
                onNodeWithText("Version Control").assertIsSelected()
                onNodeWithContentDescription("Version Control").performClick()
                onNodeWithText("Version Control").assertDoesNotExist()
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
