package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RemoteSearchUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).assertIsDisplayed()
    }

    private fun ComposeUiTest.open(
        fixture: ExplorerFixture,
        dark: Boolean,
    ) {
        setContent {
            val scope = rememberCoroutineScope()
            val model = remember { fixture.model(scope) }
            val state by model.state.collectAsState()
            JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
        }
        onNodeWithText("Browse files…").performScrollTo().performClick()
        awaitLabel("Search…")
        onNodeWithText("Search…").performClick()
        onNodeWithText("Search").assertIsNotEnabled()
        onNodeWithContentDescription("Find").assertIsFocused()
    }

    @Test
    fun filtersPreviewsAndEditsTheSelectedOccurrenceInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val src = remote.resolve("src").apply { mkdir() }
                val text = "// 😀\r\nfun total() = 25\r\nval due = total()\r\n"
                val file = src.resolve("Cart.kt").apply { writeText(text) }
                remote.resolve("README.md").writeText("total")
                remote.resolve("Other.kt").writeText("TOTAL subtotal")
                host.allowUpload = true
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("File contents").performClick()
                    onNodeWithText("Whole words").performClick()
                    onNodeWithText("Match case").performClick()
                    onNodeWithContentDescription("File mask").performTextReplacement("*.kt")
                    val field = onNodeWithContentDescription("Find")
                    field.performTextReplacement("total")
                    assertEquals(1, host.requests.size)
                    field.performKeyInput { pressKey(Key.Enter) }
                    awaitLabel("src/Cart.kt:2:5")
                    onNodeWithText("src/Cart.kt:3:11").assertIsDisplayed()
                    assertTrue(host.reads().isEmpty())
                    onRoot().saveUiArtifacts("remote-search-$dark")
                    onNodeWithContentDescription("Preview src/Cart.kt:2:5").performClick()
                    awaitLabel("Read-only preview")
                    onNodeWithText("Line 2, column 5", substring = true).assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-search-preview-$dark")
                    onNodeWithText("Back to results").performClick()
                    onNodeWithContentDescription("Edit src/Cart.kt:3:11").performClick()
                    awaitLabel("Edit remote file")
                    val editor = onNode(hasSetTextAction()).assertIsFocused()
                    val semantics = editor.fetchSemanticsNode().config
                    val offset = text.lastIndexOf("total")
                    assertEquals(TextRange(offset, offset + 5), semantics[SemanticsProperties.TextSelectionRange])
                    onNode(isRoot() and hasAnyDescendant(hasText("Edit remote file")))
                        .saveUiArtifacts("remote-search-edit-$dark")
                    assertEquals(listOf("src/Cart.kt", "src/Cart.kt"), host.reads())
                    assertFalse(storage.exists())
                    val changed = text.replace("25", "27")
                    editor.performTextReplacement(changed)
                    onNodeWithText("Review save…").performClick()
                    awaitLabel("Save over SSH")
                    assertEquals(text, file.readText())
                    onNodeWithText("Save over SSH").performClick()
                    awaitLabel("Saved and verified over SSH.")
                    assertEquals(changed, file.readText())
                    onNodeWithText("Back to results").performClick()
                    onNodeWithText("Edit").assertDoesNotExist()
                    onNodeWithText("Search").performClick()
                    awaitLabel("fun total() = 27")
                    onNodeWithText("Back to folder").performClick()
                    onNodeWithText("src").assertIsDisplayed()
                    assertFalse(local.exists())
                }
            }
        }
    }

    @Test
    fun lateMatchIsVisibleInPreviewAndSelectedInTheFullEditor() =
        withExplorer {
            val fixture = this
            val prefix = "A line of text\n".repeat(5000)
            val text = prefix + "val marker = 42\n"
            remote.resolve("long.kt").writeText(text)
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithText("File contents").performClick()
                onNodeWithContentDescription("Find").performTextReplacement("marker")
                onNodeWithText("Search").performClick()
                awaitLabel("long.kt:5001:5")
                onNodeWithContentDescription("Preview long.kt:5001:5").performClick()
                awaitLabel("Read-only preview")
                onNodeWithText("val marker = 42", substring = true).assertIsDisplayed()
                onNodeWithText("Edit remote file…").performClick()
                val editor = onNode(hasSetTextAction()).assertIsFocused().fetchSemanticsNode().config
                val start = prefix.length + 4
                assertEquals(TextRange(start, start + 6), editor[SemanticsProperties.TextSelectionRange])
                assertEquals(text, editor[SemanticsProperties.EditableText].text)
                onNode(isRoot() and hasAnyDescendant(hasText("Edit remote file")))
                    .saveUiArtifacts("remote-search-late")
            }
        }

    @Test
    fun filenameSearchCanExcludeSubfoldersAndResetEmptyResults() =
        withExplorer {
            val fixture = this
            remote
                .resolve("docs")
                .apply { mkdir() }
                .resolve("notes.md")
                .writeText("draft")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                onNodeWithContentDescription("Find").performTextReplacement("Notes")
                onNodeWithText("Subfolders").performClick()
                onNodeWithText("Search").performClick()
                awaitLabel("No matches · 0 checked · 0 skipped")
                onNodeWithText("Subfolders").performClick()
                onNodeWithText("Search").performClick()
                awaitLabel("notes.md")
                onNodeWithContentDescription("Edit docs/notes.md").performClick()
                awaitLabel("Edit remote file")
                assertEquals(
                    "draft",
                    onNode(hasSetTextAction())
                        .fetchSemanticsNode()
                        .config[SemanticsProperties.EditableText]
                        .text,
                )
                assertFalse(storage.exists())
            }
        }
}
