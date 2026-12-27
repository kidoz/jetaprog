package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class RemoteGitUiTest {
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
        onNodeWithText("Read Git status").performClick()
    }

    @Test
    fun reviewStageAndUnstageReflectInExplorerInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                initGit()
                commitFixture("Cart.kt", "fun total() = 25\n")
                remote.resolve("Cart.kt").writeText("fun total() = 27\n")
                remote.resolve("new.txt").writeText("draft")
                remote.resolve("README.md").writeText("read me")
                fixtureGit("add", "README.md")
                host.allowIndexChange = true
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    awaitLabel("Changes · 2")
                    onNodeWithText("Staged · 1").assertIsDisplayed()
                    onNodeWithText("main · ", substring = true).assertIsDisplayed()
                    onNodeWithText("Modified").assertIsDisplayed()
                    onNodeWithText("Untracked").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-git-$dark")
                    onNodeWithContentDescription("Show working tree diff for Cart.kt").performClick()
                    awaitLabel("Stage file")
                    onNodeWithText("Index").assertIsDisplayed()
                    onNodeWithText("Working tree").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-git-diff-$dark")
                    assertEquals("fun total() = 25\n", fixtureGit("show", ":Cart.kt"))
                    onNodeWithText("Stage file").performClick()
                    awaitLabel("Staged Cart.kt on the host.")
                    assertEquals("fun total() = 27\n", fixtureGit("show", ":Cart.kt"))
                    onNodeWithContentDescription("Show staged diff for Cart.kt").performClick()
                    awaitLabel("Unstage file")
                    onNodeWithText("HEAD").assertIsDisplayed()
                    onNodeWithText("Unstage file").performClick()
                    awaitLabel("Unstaged Cart.kt on the host.")
                    onNodeWithText("Back to folder").performClick()
                    onNodeWithText("Git snapshot · main", substring = true).assertIsDisplayed()
                    onNodeWithText("Modified").assertIsDisplayed()
                    onNodeWithText("Staged").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-git-explorer-$dark")
                    assertEquals("fun total() = 25\n", fixtureGit("show", ":Cart.kt"))
                    assertEquals("fun total() = 27\n", remote.resolve("Cart.kt").readText())
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun cleanStateRefreshAndPartialChangesUseDistinctDiffActions() =
        withExplorer {
            val fixture = this
            initGit()
            commitFixture("Cart.kt", "original")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                awaitLabel("No visible changes in this repository.")
                val file = remote.resolve("Cart.kt")
                file.writeText("staged")
                fixtureGit("add", "Cart.kt")
                file.writeText("working")
                onNodeWithText("Refresh Git status").performClick()
                awaitLabel("Changes · 1")
                onNodeWithContentDescription("Show staged diff for Cart.kt").performClick()
                awaitLabel("Unstage file")
                onNodeWithText("Edits unique to the index", substring = true).assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-git-partial")
                onNodeWithText("Back to changes").performClick()
                onNodeWithContentDescription("Show working tree diff for Cart.kt").performClick()
                awaitLabel("Stage file")
                onNodeWithText("Back to changes").performClick()
                onNodeWithText("Back to folder").performClick()
                onNodeWithText("Partial").assertIsDisplayed()
                assertEquals("staged", fixtureGit("show", ":Cart.kt"))
                assertEquals("working", file.readText())
            }
        }
}
