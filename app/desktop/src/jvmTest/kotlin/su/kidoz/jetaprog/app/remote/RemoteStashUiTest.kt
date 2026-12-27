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
class RemoteStashUiTest {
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
        onNodeWithText("Stashes…").performClick()
        awaitLabel("Git stashes")
    }

    @Test
    fun createInspectAndPopInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                stashSetup()
                stageText(text = "val total = subtotal")
                remote.resolve("Cart.kt").writeText("val total = subtotal - discount")
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("No stashes in this repository.").assertIsDisplayed()
                    onNodeWithText("New stash…").performClick()
                    awaitLabel("Stash tracked changes")
                    onNodeWithContentDescription("Stash message").performTextReplacement("x".repeat(129))
                    onNodeWithText("Create stash").assertIsNotEnabled()
                    onNodeWithContentDescription("Stash message").performTextReplacement("Cart discount")
                    onNodeWithText("Staged · 1").assertIsDisplayed()
                    onNodeWithText("Unstaged · 1").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-stash-create-$dark")
                    onNodeWithText("Create stash").performClick()
                    awaitLabel("Stashed tracked changes on the host.")
                    assertEquals("base", remote.resolve("Cart.kt").readText())
                    onRoot().saveUiArtifacts("remote-stash-list-$dark")
                    onNodeWithContentDescription("Inspect stash@{0}").performClick()
                    awaitLabel("Stash details")
                    onNodeWithText("On main: Cart discount").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-stash-details-$dark")
                    onNodeWithContentDescription("Unstaged diff for Cart.kt").performClick()
                    awaitLabel("Stash diff")
                    awaitLabel("Files")
                    onNodeWithText("Pop…").assertDoesNotExist()
                    onRoot().saveUiArtifacts("remote-stash-diff-$dark")
                    onNodeWithText("Back to review").performClick()
                    onNodeWithText("Pop…").performClick()
                    awaitLabel("Pop stash?")
                    onNodeWithText("Back to review").performClick()
                    assertEquals("base", remote.resolve("Cart.kt").readText())
                    onNodeWithText("Pop…").performClick()
                    onNodeWithText("Pop stash").performClick()
                    awaitLabel("Applied changes and dropped the stash.")
                    onNodeWithText("No stashes in this repository.").assertIsDisplayed()
                    assertEquals("val total = subtotal", fixtureGit("show", ":Cart.kt"))
                    assertEquals("val total = subtotal - discount", remote.resolve("Cart.kt").readText())
                    onNodeWithText("Back to Git").performClick()
                    onNodeWithText("Back to folder").performClick()
                    onNodeWithText("Cart.kt").assertIsDisplayed()
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun goingBackFromDiffAndDetailsKeepsBothScrollPositions() =
        withExplorer {
            val fixture = this
            stashSetup()
            repeat(12) { stageText("Line-$it.kt") }
            saveStash("Old changes")
            repeat(10) { saveStash("Later $it") }
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                onNode(hasScrollToIndexAction()).performScrollToNode(hasText("On main: Old changes"))
                onNodeWithContentDescription("Inspect stash@{10}").performClick()
                awaitLabel("Stash details")
                onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Line-9.kt"))
                onNodeWithContentDescription("Staged diff for Line-9.kt").performClick()
                awaitLabel("Stash diff")
                onNodeWithText("Back to review").performClick()
                onNodeWithText("Line-9.kt").assertIsDisplayed()
                onNodeWithText("Back to stashes").performClick()
                onNodeWithText("On main: Old changes").assertIsDisplayed()
            }
        }

    @Test
    fun applyKeepsStashAndDropNeedsASeparateConfirmation() =
        withExplorer {
            val fixture = this
            stashSetup()
            saveStash("Add shipping totals")
            val recent = saveStash("Round prices")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithContentDescription("Inspect stash@{1}").performClick()
                awaitLabel("Stash details")
                onNodeWithText("Apply…").performClick()
                onNodeWithText("Apply stash").performClick()
                awaitLabel("Applied changes and kept the stash.")
                onNodeWithText("Stashes · 2").assertIsDisplayed()
                onNodeWithContentDescription("Inspect stash@{1}").performClick()
                awaitLabel("Stash details")
                onNodeWithText("Drop…").performClick()
                awaitLabel("Drop stash?")
                onNodeWithText("On main: Add shipping totals").assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-stash-drop")
                onNodeWithText("Back to review").performClick()
                onNodeWithText("Back to stashes").performClick()
                onNodeWithText("Stashes · 2").assertIsDisplayed()
                onNodeWithContentDescription("Inspect stash@{1}").performClick()
                awaitLabel("Stash details")
                onNodeWithText("Drop…").performClick()
                onNodeWithText("Drop stash").performClick()
                awaitLabel("Dropped the selected stash.")
                onNodeWithText("Stashes · 1").assertIsDisplayed()
                assertEquals(recent, fixtureGit("rev-parse", "refs/stash").trim())
                assertEquals("Add shipping totals", remote.resolve("Cart.kt").readText())
            }
        }
}
