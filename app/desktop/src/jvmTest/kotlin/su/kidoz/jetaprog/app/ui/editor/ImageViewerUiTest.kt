package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.ui.MainScreen
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorTab
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ImageViewerUiTest {
    private fun resource(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/$name")).use { it.readBytes() }

    @Test
    fun projectTreeOpensAnIconAndRefreshesItAfterReplacement() =
        runDesktopComposeUiTest(1280, 800) {
            val profile = Files.createTempDirectory("image-profile").toFile()
            val previousHome = System.setProperty("user.home", profile.path)
            val root =
                profile
                    .toPath()
                    .toRealPath()
                    .resolve("Icons")
                    .toFile()
                    .apply { mkdir() }
            val file = root.resolve("logo.ico").apply { writeBytes(resource("icon.ico")) }
            val window = ProjectWindows().open.single()
            val dark = mutableStateOf(true)
            try {
                runBlocking {
                    window.initialize()
                    window.requestOpen(root.path)
                }
                val editor = checkNotNull(window.app.session.value).editorViewModel
                setContent { JetaProgTheme(darkTheme = dark.value) { MainScreen(window) } }
                waitUntilExactlyOneExists(hasText(file.name), 10_000)
                onNodeWithText(file.name).performClick()
                waitUntilExactlyOneExists(hasText("ICO  ·  256 × 256", substring = true), 10_000)
                val workspace = onNode(isRoot() and hasAnyDescendant(hasText("Checkerboard")), useUnmergedTree = true)
                window.app.notificationCenter.dismissAll()
                workspace.saveUiArtifacts("image-viewer-dark")
                dark.value = false
                onNodeWithContentDescription("Zoom in").performClick()
                onNodeWithText("125%").assertIsDisplayed()
                workspace.saveUiArtifacts("image-viewer-light")
                file.writeBytes(resource("icon.png"))
                waitUntilExactlyOneExists(hasText("PNG  ·  1024 × 1024", substring = true), 10_000)
                assertFalse(editor.state.value.hasUnsavedChanges)
                runBlocking { editor.perform(EditorIntent.CloseAllTabs()) }
                waitForIdle()
                assertTrue(
                    editor.state.value.tabs
                        .isEmpty(),
                )
            } finally {
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", previousHome)
                profile.deleteRecursively()
            }
        }

    @Test
    fun retryZoomPanAndReturnToTab() =
        runDesktopComposeUiTest(640, 400) {
            val file = Files.createTempFile("photo", ".png").toFile()
            val tab = EditorTab(DocumentUri.file(file.path), file.name, imageRevision = 0)
            val visible = mutableStateOf(true)
            val viewports = WorkspaceViewports()
            try {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        if (visible.value) ImageViewer(tab, viewports)
                    }
                }
                waitUntilExactlyOneExists(hasText("Retry"), 5_000)
                file.writeBytes(resource("icon.png"))
                onNodeWithText("Retry").performClick()
                waitUntilExactlyOneExists(hasText("1:1"), 5_000)
                val view = viewports.images.getValue(tab.uri)
                assertTrue(view.zoom < 1f)
                onNodeWithText("1:1").performClick()
                onNodeWithText("100%").assertIsDisplayed()
                val canvas = onNodeWithContentDescription(file.name)
                canvas.performMouseInput {
                    moveTo(center)
                    scroll(-1f)
                    press()
                    moveBy(Offset(60f, 50f))
                    moveBy(Offset(30f, 20f))
                    release()
                }
                onNodeWithText("125%").assertIsDisplayed()
                onNodeWithText("Checkerboard").performClick()
                val pan = runOnIdle { view.pan }
                assertTrue(pan.x > 0 && pan.y > 0)
                visible.value = false
                waitForIdle()
                visible.value = true
                waitUntilExactlyOneExists(hasText("125%"), 5_000)
                assertEquals(pan, view.pan)
                assertFalse(view.checkerboard)
                onNodeWithText("Fit").performClick()
                runOnIdle {
                    assertTrue(view.zoom < 1f)
                    assertEquals(Offset.Zero, view.pan)
                }
            } finally {
                file.delete()
            }
        }
}
