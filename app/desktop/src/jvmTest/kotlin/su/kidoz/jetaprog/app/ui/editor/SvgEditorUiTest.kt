package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.ui.MainScreen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SvgEditorUiTest {
    @Test
    fun projectTreeOpensImageAndPreviewFollowsUnsavedXml() =
        runDesktopComposeUiTest(1280, 800) {
            val home = Files.createTempDirectory("svg-profile").toRealPath().toFile()
            val oldHome = System.setProperty("user.home", home.path)
            val root = home.resolve("Icons").apply { mkdir() }
            root.resolve(".jetaprog").mkdir()
            root.resolve(".jetaprog/settings.json").writeText("""{"editor":{"autoSave":false}}""")
            val original =
                """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 240 160">
                  <rect x="20" y="20" width="200" height="120" rx="24" fill="blue"/>
                </svg>
                """.trimIndent()
            val edited = original.replace("blue", "red")
            val file = root.resolve("badge.SVG").apply { writeText(original) }
            val window = ProjectWindows().open.single()
            val dark = mutableStateOf(true)
            try {
                runBlocking {
                    window.initialize()
                    // A plain folder has no Git process to trigger a trust decision on file open.
                    assertFalse(WorkspaceTrust(root.path, { false }).allow())
                    window.requestOpen(root.path)
                }
                val editor = checkNotNull(window.app.session.value).editorViewModel
                setContent { JetaProgTheme(darkTheme = dark.value) { MainScreen(window) } }
                waitUntilExactlyOneExists(hasText(file.name), 10_000)
                onNodeWithText(file.name).performClick()
                waitUntilDoesNotExist(hasText("Stay restricted"), 5_000)
                val code = onNode(hasText("Code") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
                val dimensions = hasText("SVG  ·  240 × 160")
                val workspace = onNode(isRoot() and hasAnyDescendant(hasText("Image")), useUnmergedTree = true)

                fun checkImage(color: Color) {
                    waitUntilExactlyOneExists(dimensions, 10_000)
                    waitUntilDoesNotExist(hasText("Loading image…"), 10_000)
                    onNodeWithText("Image").assertIsSelected()
                    val pixels = onNodeWithContentDescription(file.name).captureToImage().toPixelMap()
                    assertEquals(color, pixels[pixels.width / 2, pixels.height / 2])
                }
                checkImage(Color.Blue)
                window.app.notificationCenter.dismissAll()
                onNodeWithContentDescription("Zoom in").performClick()
                onNodeWithText("125%").assertIsDisplayed()
                workspace.saveUiArtifacts("svg-image-dark")
                code.performClick()
                waitUntilExactlyOneExists(hasText(original), 5_000)
                code.assertIsSelected()
                val field = onNode(hasSetTextAction() and hasText(original))
                field.assertIsFocused().performTextReplacement(edited)
                waitUntil(timeoutMillis = 5_000) { editor.state.value.content == edited }
                workspace.saveUiArtifacts("svg-code-dark")
                dark.value = false
                onNodeWithText("Image").performClick()
                checkImage(Color.Red)
                onNodeWithText("125%").assertIsDisplayed()
                assertEquals(original, file.readText())
                assertTrue(editor.state.value.hasUnsavedChanges)
                workspace.saveUiArtifacts("svg-image-light")
                code.performClick()
                waitUntilExactlyOneExists(hasText(edited), 5_000)
                workspace.saveUiArtifacts("svg-code-light")
                onNode(hasSetTextAction() and hasText(edited)).performTextReplacement("<svg>")
                waitUntil(timeoutMillis = 5_000) { editor.state.value.content == "<svg>" }
                onNodeWithText("Image").performClick()
                waitUntilExactlyOneExists(hasText("Open Code"), 5_000)
                onNodeWithText("Open Code").performClick()
                waitUntilExactlyOneExists(hasText("<svg>"), 5_000)
                onNode(hasSetTextAction() and hasText("<svg>")).assertIsFocused().performTextReplacement(edited)
                waitUntil(timeoutMillis = 5_000) { editor.state.value.content == edited }
                onNodeWithText("Image").performClick()
                checkImage(Color.Red)
                runBlocking { editor.perform(EditorIntent.Save) }
                assertEquals(edited, file.readText().trimEnd())
                assertEquals(1, editor.state.value.tabs.size)
            } finally {
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", oldHome)
                home.deleteRecursively()
            }
        }
}
