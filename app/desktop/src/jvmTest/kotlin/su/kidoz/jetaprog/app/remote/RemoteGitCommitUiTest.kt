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
class RemoteGitCommitUiTest {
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
        onNodeWithText("Git…").performClick()
        onNodeWithText("Commit…").performClick()
        awaitLabel("Commit staged changes")
    }

    @Test
    fun reviewAndCommitInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                commitSetup()
                val base = commitRevision("Cart.kt", "val total = subtotal", "Start")
                stageText(text = "val total = subtotal - discount")
                stageText("CartTest.kt", "check(total == 10)")
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("Author · Morgan Lee <morgan@example.invalid>").assertIsDisplayed()
                    onNodeWithText("Staged · 2").assertIsDisplayed()
                    onNodeWithText("Create commit").assertIsNotEnabled()
                    onNodeWithContentDescription("Commit message").performTextReplacement("  ")
                    onNodeWithText("Enter a subject on the first line.").assertIsDisplayed()
                    onNodeWithText("Create commit").assertIsNotEnabled()
                    val subject = "Apply discounts to cart totals"
                    onNodeWithContentDescription("Commit message").performTextReplacement(subject)
                    onRoot().saveUiArtifacts("remote-commit-$dark")
                    onNodeWithContentDescription("Show staged diff for Cart.kt").performClick()
                    awaitLabel("Staged diff")
                    awaitLabel("Index")
                    onNodeWithText("Create commit").assertDoesNotExist()
                    onRoot().saveUiArtifacts("remote-commit-diff-$dark")
                    onNodeWithText("Back to commit").performClick()
                    onNodeWithText(subject).assertIsDisplayed()
                    assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
                    onNodeWithText("Create commit").performClick()
                    awaitLabel("View commit")
                    onNodeWithText("View commit").performClick()
                    awaitLabel("Commit details")
                    onNodeWithText(subject).assertIsDisplayed()
                    onNodeWithText("Changed files · 2").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-commit-details-$dark")
                    onNodeWithText("Back to Git").performClick()
                    onNodeWithText("View commit").assertIsDisplayed()
                    assertEquals(subject, fixtureGit("log", "-1", "--format=%s").trim())
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun staleReviewRequiresOpeningCommitAgain() =
        withExplorer {
            val fixture = this
            commitSetup()
            stageText()
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                onNodeWithContentDescription("Commit message").performTextReplacement("Add cart")
                stageText(text = "changed")
                onNodeWithText("Create commit").performClick()
                awaitLabel(
                    "The branch, staged changes or identity changed. Review again. Check Git history before retrying.",
                )
                onNodeWithText("Create commit").assertDoesNotExist()
                onNodeWithText("Commit…").performClick()
                awaitLabel("Add cart")
                assertEquals("", fixtureGit("branch", "--list"))
            }
        }
}
