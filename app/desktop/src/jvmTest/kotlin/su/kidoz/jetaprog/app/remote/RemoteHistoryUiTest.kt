package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class RemoteHistoryUiTest {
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
        awaitLabel("Git…")
    }

    @Test
    fun pageFiltersInspectAndCompareRevisionsInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                initGit()
                val base = commitRevision("Cart.kt", "fun total() = 25\n", "Add cart totals")
                commitRevision("README.md", "Notes", "Document the checkout flow", "Taylor Chen")
                val latest = commitRevision("Cart.kt", "fun total() = 27\n", "Include shipping\n\nAdjust the total.")
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("Git…").performClick()
                    onNodeWithText("History…").performClick()
                    awaitLabel("Git history")
                    onNodeWithText("Older").assertIsNotEnabled()
                    onNodeWithText("Newer").assertIsNotEnabled()
                    onRoot().saveUiArtifacts("remote-history-$dark")
                    onNodeWithContentDescription("Author").performTextReplacement("Morgan")
                    onNodeWithContentDescription("Message").performTextReplacement("shipping")
                    onNodeWithText("Filter").performClick()
                    awaitLabel("Include shipping")
                    onNodeWithText("Add cart totals").assertDoesNotExist()
                    onNodeWithText("Reset").performClick()
                    awaitLabel("Add cart totals")
                    onNodeWithContentDescription("Inspect ${base.take(8)}").performClick()
                    awaitLabel("Set as base")
                    onNodeWithText("Set as base").performClick()
                    onNodeWithContentDescription("Compare ${latest.take(8)}").performClick()
                    awaitLabel("Compare revisions")
                    onNodeWithText("Changed files · 2").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-history-details-$dark")
                    onNodeWithContentDescription("Revision diff for Cart.kt").performClick()
                    awaitLabel("Show whitespace")
                    onNodeWithText(base.take(8)).assertIsDisplayed()
                    onNodeWithText(latest.take(8)).assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-history-diff-$dark")
                    onNodeWithText("Back to files").performClick()
                    onNodeWithContentDescription("File history for Cart.kt").performClick()
                    awaitLabel("File history")
                    onNodeWithText("Document the checkout flow").assertDoesNotExist()
                    onNodeWithText("Back to commit").performClick()
                    onNodeWithText("Back to history").performClick()
                    onNodeWithText("Clear base").performClick()
                    onNodeWithText("Back to Git").performClick()
                    onNodeWithText("Read Git status").assertIsDisplayed()
                    assertEquals("fun total() = 27\n", remote.resolve("Cart.kt").readText())
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun movingBetweenPagesAndInspectingACommitRestoresListPosition() =
        withExplorer {
            val fixture = this
            initGit()
            commitRevision("a", "first", "First change")
            val second = commitRevision("a", "second", "Second change")
            repeat(19) { fixtureGit("commit", "--allow-empty", "-qm", "Step $it") }
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithText("Git…").performClick()
                onNodeWithText("History…").performClick()
                awaitLabel("Page 1")
                onNodeWithText("Older").performClick()
                awaitLabel("Page 2")
                onNodeWithText("First change").assertIsDisplayed()
                onNodeWithText("Newer").performClick()
                awaitLabel("Page 1")
                onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Second change"))
                onNodeWithContentDescription("Inspect ${second.take(8)}").performClick()
                awaitLabel("Commit details")
                onRoot().saveUiArtifacts("remote-history-commit")
                onNodeWithText("Back to history").performClick()
                onNodeWithText("Second change").assertIsDisplayed()
            }
        }

    @Test
    fun previewScopeAndEmptyFilterCanReturnToTheOpenedFile() =
        withExplorer {
            val fixture = this
            initGit()
            commitRevision("Cart.kt", "saved", "Save cart")
            commitRevision("other.txt", "other", "Other file")
            remote.resolve("Cart.kt").writeText("unsaved on host")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithText("Cart.kt").performClick()
                awaitLabel("Git history…")
                onNodeWithText("Git history…").performClick()
                awaitLabel("Save cart")
                onNodeWithText("Other file").assertDoesNotExist()
                onNodeWithContentDescription("Message").performTextReplacement("no match")
                onNodeWithText("Filter").performClick()
                awaitLabel("No matching commits.")
                onRoot().saveUiArtifacts("remote-history-empty")
                onNodeWithText("Back to preview").performClick()
                onNodeWithText("unsaved on host").assertIsDisplayed()
                assertFalse(storage.exists())
            }
        }
}
