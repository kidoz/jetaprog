package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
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
class RemoteBlameUiTest {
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
    fun selectInspectAndTraceALineInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                initGit()
                val base = commitRevision("Cart.kt", "fun total(): Int {\n    return price\n}\n", "Add cart")
                val latest =
                    commitRevision(
                        "Cart.kt",
                        "fun total(): Int {\n    return price - discount\n}\n",
                        "Apply discount",
                        "Taylor Chen",
                    )
                remote.resolve("Cart.kt").writeText("local draft on host")
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("Cart.kt").performClick()
                    awaitLabel("Git blame…")
                    onNodeWithText("Git blame…").performClick()
                    awaitLabel("Git blame")
                    onNodeWithText("Preview differs from HEAD. Showing committed lines.").assertIsDisplayed()
                    onNodeWithContentDescription("Select line 2").performClick()
                    onNodeWithText("Line 2").assertIsDisplayed()
                    onNodeWithText("${latest.take(8)} · Apply discount").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-blame-$dark")
                    onNodeWithText("Inspect commit").performClick()
                    awaitLabel("Commit details")
                    onNodeWithText(latest).assertIsDisplayed()
                    onNodeWithContentDescription("Revision diff for Cart.kt").performClick()
                    awaitLabel("Show whitespace")
                    onNodeWithText(base.take(8)).assertIsDisplayed()
                    onNodeWithText("Back to files").performClick()
                    onNodeWithText("Back to blame").performClick()
                    onNodeWithText("Line 2").assertIsDisplayed()
                    onNodeWithText("Line history").performClick()
                    awaitLabel("Line history")
                    onNodeWithText("Apply discount").assertIsDisplayed()
                    onNodeWithText("Add cart").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-blame-history-$dark")
                    onNodeWithContentDescription("Inspect ${base.take(8)}").performClick()
                    awaitLabel("Commit details")
                    onNodeWithText(base).assertIsDisplayed()
                    onNodeWithText("Back to history").performClick()
                    onNodeWithText("Back to blame").performClick()
                    onNodeWithText("Line 2").assertIsDisplayed()
                    onNodeWithText("Back to preview").performClick()
                    onNodeWithText("local draft on host").assertIsDisplayed()
                    assertEquals("local draft on host", remote.resolve("Cart.kt").readText())
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun narrowWindowCanPageAndRefreshAfterHeadMoves() =
        withExplorer {
            val fixture = this
            initGit()
            commitRevision("Cart.kt", (1..101).joinToString("\n") { "row $it" }, "Large cart")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithText("Cart.kt").performClick()
                awaitLabel("Git blame…")
                onNodeWithText("Git blame…").performClick()
                awaitLabel("Lines 1–100 of 101")
                onNodeWithText("Previous").assertIsNotEnabled()
                val jump = onNodeWithContentDescription("Go to line")
                jump.performTextReplacement("102")
                onNodeWithText("Go").assertIsNotEnabled()
                jump.performTextReplacement("75")
                onNodeWithText("Go").performClick()
                awaitLabel("Line 75")
                onNodeWithText("row 75").assertIsDisplayed()
                jump.performTextReplacement("101")
                onNodeWithText("Go").performClick()
                awaitLabel("Line 101")
                onNodeWithText("Previous").performClick()
                awaitLabel("Line 1")
                onRoot().saveUiArtifacts("remote-blame-paged")
                onNodeWithText("Next").performClick()
                awaitLabel("Line 101")
                onNodeWithText("Next").assertIsNotEnabled()
                onNodeWithText("row 101").assertIsDisplayed()
                commitRevision("Cart.kt", "", "Clear")
                onNodeWithText("Previous").performClick()
                awaitLabel("HEAD changed. Refresh the history or blame view.")
                onRoot().saveUiArtifacts("remote-blame-stale")
                onNodeWithText("Refresh").performClick()
                awaitLabel("Empty file at HEAD.")
                onNodeWithText("Inspect commit").assertDoesNotExist()
                onNodeWithText("Back to preview").performClick()
                onNodeWithText("Git blame…").assertIsDisplayed()
            }
        }
}
