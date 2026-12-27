package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class RemoteReplaceUiTest {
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
    fun previewsAndConfirmsOnlyTheChosenFileInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val first = remote.resolve("Cart.kt").apply { writeText("fun total() = 25\nval due = total()\n") }
                val second = remote.resolve("Other.kt").apply { writeText("total") }
                host.allowUpload = true
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("File contents").performClick()
                    onNodeWithContentDescription("Find").performTextReplacement("total")
                    onNodeWithText("Search").performClick()
                    awaitLabel("Replace…")
                    onNodeWithText("Replace…").performClick()
                    onNodeWithText("An empty replacement deletes the matched text.").assertIsDisplayed()
                    onNodeWithContentDescription("Replace with").assertIsFocused().performTextReplacement("subtotal")
                    onNodeWithText("Clear selection").performClick()
                    onNodeWithText("Preview changes").assertIsNotEnabled()
                    onNodeWithText("Select all").performClick()
                    onNodeWithContentDescription("Replace Other.kt").performClick()
                    onNodeWithText("1 of 2 selected").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-replace-$dark")
                    onNodeWithText("Preview changes").performClick()
                    awaitLabel("Replace 1 file…")
                    assertEquals(listOf("Cart.kt"), host.reads())
                    onNodeWithContentDescription("Diff Cart.kt").performClick()
                    awaitLabel("After replacement")
                    onNodeWithText("Remote · current").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-replace-diff-$dark")
                    onNodeWithText("Back to review").performClick()
                    onNodeWithText("Replace 1 file…").performClick()
                    onNodeWithText("Keep reviewing").assertIsFocused()
                    onNodeWithContentDescription("Diff Cart.kt").performClick()
                    awaitLabel("After replacement")
                    onNodeWithText("Back to review").performClick()
                    onNodeWithText("Replace 1 file…").performClick()
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    assertEquals(0, host.uploads)
                    assertFalse(storage.exists())
                    onNodeWithText("Replace 1 file…").performClick()
                    onRoot().saveUiArtifacts("remote-replace-confirm-$dark")
                    onNodeWithText("Replace over SSH").performClick()
                    awaitLabel("1 of 1 verified over SSH")
                    onRoot().saveUiArtifacts("remote-replace-result-$dark")
                    assertEquals("fun subtotal() = 25\nval due = subtotal()\n", first.readText())
                    assertEquals("total", second.readText())
                    assertEquals(1, host.uploads)
                    assertFalse(local.exists())
                    onNodeWithText("Back to results").performClick()
                    onNodeWithText("Replace…").assertIsNotEnabled()
                }
            }
        }
    }

    @Test
    fun interruptedBatchSeparatesUnconfirmedAndUnattemptedFiles() =
        withExplorer {
            val fixture = this
            remote.resolve("a.txt").writeText("old")
            remote.resolve("b.txt").writeText("old")
            host.allowUpload = true
            host.loseReply = true
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithText("File contents").performClick()
                onNodeWithContentDescription("Find").performTextReplacement("old")
                onNodeWithText("Search").performClick()
                awaitLabel("Replace…")
                onNodeWithText("Replace…").performClick()
                onNodeWithText("Preview changes").performClick()
                awaitLabel("Replace 2 files…")
                onNodeWithText("Replace 2 files…").performClick()
                onNodeWithText("Replace over SSH").performClick()
                awaitLabel("Unconfirmed")
                onNodeWithText("Not attempted").assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-replace-interrupted")
                assertEquals(1, host.uploads)
            }
        }
}
