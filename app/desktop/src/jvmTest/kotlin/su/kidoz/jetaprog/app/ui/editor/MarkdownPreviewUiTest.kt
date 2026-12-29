package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.text.LinkAnnotation
import su.kidoz.jetaprog.app.ui.ProjectUriHandler
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MarkdownPreviewUiTest {
    @Test
    fun multilineItemsPreserveLinksAndIndentation() =
        runDesktopComposeUiTest(736, 460) {
            val markdown =
                """
                ## Features

                - **Code editing** with completion.
                  Read [more](docs/editor.md) about editing.
                  - Nested item
                - Build and debug

                3. Third step
                   with [details](docs/steps.md).
                """.trimIndent()
            setContent { JetaProgTheme(darkTheme = true) { MarkdownPreview(markdown) } }
            waitUntilExactlyOneExists(hasText("Build and debug"), 5_000)
            // Each list item merges marker and content into one accessibility node; measure the content text itself.
            val first = onNodeWithText("Code editing with completion. Read more about editing.", useUnmergedTree = true)
            val third = onNodeWithText("Third step with details.", useUnmergedTree = true)
            val start = onNodeWithText("Features", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left
            val left = first.fetchSemanticsNode().boundsInRoot.left
            assertEquals(24f, left - start, 1f)
            assertEquals(
                left,
                onNodeWithText("Build and debug", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left,
            )
            assertEquals(left, third.fetchSemanticsNode().boundsInRoot.left)
            assertTrue(
                onNodeWithText("Nested item", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left > left,
            )
            assertEquals(listOf("docs/editor.md"), first.urls())
            assertEquals(listOf("docs/steps.md"), third.urls())
            onRoot().saveUiArtifacts("markdown-lists-dark")
        }

    @Test
    fun windowsReadmeRendersRelativeBannerAndKeepsOuterBadgeDestinations() =
        runDesktopComposeUiTest(380, 350) {
            val root = Files.createTempDirectory("markdown-preview").toFile()
            try {
                val docs = root.resolve("docs").apply { mkdir() }
                val icon = checkNotNull(javaClass.getResourceAsStream("/icon.png")).use { it.readBytes() }
                docs.resolve("logo.png").writeBytes(icon)
                val readme = docs.resolve("README.md")
                val content =
                    """
                    <p align="center">
                      <img src="logo.png" alt="Project logo" width="100">
                    </p>

                    [![License](https://img.example/license.svg)](../LICENSE)
                    [![Build](https://img.example/build.svg)](#build--run)

                    ## Build & run

                    [![Docs](https://img.example/docs.svg)](https://example.org/docs)
                    """.trimIndent().replace("\n", "\r\n")
                val opened = mutableListOf<String>()
                val handler = ProjectUriHandler(recordingHandler(opened), root, document = { readme })
                setContent {
                    CompositionLocalProvider(LocalUriHandler provides handler) {
                        JetaProgTheme { MarkdownPreview(content) }
                    }
                }
                waitUntilExactlyOneExists(hasContentDescription("Project logo"), 5_000)
                val bounds = onNodeWithContentDescription("Project logo").fetchSemanticsNode().boundsInRoot
                assertEquals(100f, bounds.width, 1f)
                assertEquals(190f, bounds.center.x, 1f)
                assertEquals(listOf("../LICENSE", "#build--run"), onNodeWithText("License Build").urls())
                onNodeWithText("Build & run").assertIsDisplayed()
                assertTrue(opened.isEmpty())
                onRoot().saveUiArtifacts("markdown-banner-light")
                onNodeWithText("Docs").performMouseInput { click() }
                waitForIdle()
                assertEquals(listOf("https://example.org/docs"), opened)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun badgeScrollsToTheHeadingAndEditingRefreshesThePreview() =
        runDesktopComposeUiTest(340, 180) {
            val filler = "A paragraph.\n\n".repeat(12)
            val jump = "[![Jump](https://img.example/badge)](#build--run)"
            val content = mutableStateOf("$jump\n\n$filler## Build & run\n\n$filler")
            setContent { JetaProgTheme { MarkdownPreview(content.value) } }
            waitUntilExactlyOneExists(hasText("Jump"), 5_000)
            onNodeWithText("Jump").performMouseInput { click() }
            waitForIdle()
            onNodeWithText("Build & run").assertIsDisplayed()
            content.value = "Updated [link](https://example.org)"
            waitUntilExactlyOneExists(hasText("Updated link"), 5_000)
            assertEquals(listOf("https://example.org"), onNodeWithText("Updated link").urls())
        }

    @Test
    fun switchingDocumentsResolvesIdenticalImagePathsFromTheNewDirectory() =
        runDesktopComposeUiTest(1080, 360) {
            val root = Files.createTempDirectory("markdown-tabs").toFile()
            try {
                val first = root.resolve("first/README.md")
                val second = root.resolve("second/README.md")
                first.parentFile.mkdir()
                second.parentFile.mkdir()
                val icon = checkNotNull(javaClass.getResourceAsStream("/icon.png")).use { it.readBytes() }
                first.parentFile.resolve("logo.png").writeBytes(icon)
                val document = mutableStateOf(first)
                val handler = ProjectUriHandler(recordingHandler(mutableListOf()), root, document = { document.value })
                setContent {
                    val state =
                        EditorState(
                            content = "![Local logo](logo.png)",
                            activeDocumentUri = DocumentUri.fromPath(document.value.path),
                        )
                    CompositionLocalProvider(LocalUriHandler provides handler) {
                        JetaProgTheme { MarkdownEditor(state, {}) }
                    }
                }
                waitUntilExactlyOneExists(hasContentDescription("Local logo"), 5_000)
                onNodeWithText("Preview").performClick()
                waitUntilExactlyOneExists(hasContentDescription("Local logo"), 5_000)
                document.value = second
                waitUntilExactlyOneExists(hasText("Local logo"), 5_000)
                onNodeWithContentDescription("Local logo").assertDoesNotExist()
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun codeAndUnsupportedImagesStayReadable() =
        runDesktopComposeUiTest(340, 320) {
            val example = "<img src=\"logo.png\" alt=\"Code\">"
            val markdown =
                """
                &lt;Example&gt;

                ![Offline](https://example.org/image.png)

                <img src="../outside.png" alt="Unavailable">

                ```html
                $example
                ```
                """.trimIndent()
            setContent { JetaProgTheme { MarkdownPreview(markdown) } }
            waitUntilExactlyOneExists(hasText("html"), 5_000)
            onNodeWithText("<Example>").assertIsDisplayed()
            onNodeWithText(example).assertIsDisplayed()
            onNodeWithText("Offline").assertIsDisplayed()
            onNodeWithText("Unavailable").assertIsDisplayed()
        }

    private fun SemanticsNodeInteraction.urls(): List<String> {
        val text = fetchSemanticsNode().config[SemanticsProperties.Text].single()
        return text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url }
    }

    private fun recordingHandler(opened: MutableList<String>): UriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened.add(uri)
            }
        }
}
