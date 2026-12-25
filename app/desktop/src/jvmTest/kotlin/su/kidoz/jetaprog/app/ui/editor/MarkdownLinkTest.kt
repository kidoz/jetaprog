package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import su.kidoz.jetaprog.app.ui.ProjectUriHandler
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class MarkdownLinkTest {
    @Test
    fun projectLinksAreContainedAndSchemesAreCaseInsensitive() {
        val temp = Files.createTempDirectory("links").toFile()
        try {
            val root = temp.resolve("project").apply { mkdir() }
            val file = root.resolve("my file.txt").apply { writeText("hello") }
            val outside = temp.resolve("outside").apply { writeText("outside") }
            val opened = mutableListOf<String>()
            val external =
                object : UriHandler {
                    override fun openUri(uri: String) {
                        opened.add(uri)
                    }
                }
            var blocked = 0
            val handler = ProjectUriHandler(external, root, open = { opened.add(it.path) }, blocked = { blocked++ })
            val image = root.resolve("my image.png").apply { createNewFile() }
            val other = temp.resolve("private.png").apply { createNewFile() }
            assertEquals(image.canonicalFile, handler.previewImage("my%20image.png"))
            assertNull(handler.previewImage("../private.png"))
            assertNull(handler.previewImage(other.toURI().toASCIIString()))
            assertNull(handler.previewImage("//host/share/icon.png"))
            assertNull(handler.previewImage("https://example.org/icon.png"))
            assertNull(handler.previewImage("my file.txt"))
            handler.openUri("  HttPs://example.org")
            handler.openUri("mAILto:someone@example.org")
            handler.openUri("my%20file.txt")
            handler.openUri(file.toURI().toASCIIString())
            val rejected =
                listOf(
                    outside.toURI().toASCIIString(),
                    "../outside",
                    "file://host/share",
                    "//host/share",
                    "\\\\host\\share",
                    " JaVaScRiPt:example",
                    "custom:example",
                    "file:////host/share",
                )
            rejected.forEach(handler::openUri)
            assertEquals(rejected.size, blocked)
            assertEquals(
                listOf("HttPs://example.org", "mAILto:someone@example.org", file.canonicalPath, file.canonicalPath),
                opened,
            )
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun onlyWebLinksReachTheExternalHandler() =
        runDesktopComposeUiTest(600, 400) {
            val opened = mutableListOf<String>()
            val handler =
                object : UriHandler {
                    override fun openUri(uri: String) {
                        opened.add(uri)
                    }
                }
            setContent {
                CompositionLocalProvider(LocalUriHandler provides handler) {
                    JetaProgTheme {
                        MarkdownPreview("[Docs](https://example.org)\n\n[Other](custom:example)")
                    }
                }
            }
            waitUntilExactlyOneExists(hasText("Docs"), 5_000)
            onNodeWithText("Docs").performMouseInput { click() }
            onNodeWithText("Other").performMouseInput { click() }
            waitForIdle()
            assertEquals(listOf("https://example.org"), opened)
        }
}
