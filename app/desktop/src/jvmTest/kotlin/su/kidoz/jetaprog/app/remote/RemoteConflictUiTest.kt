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
class RemoteConflictUiTest {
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
        awaitLabel("Conflicts · 1")
        onNodeWithContentDescription("Resolve Cart.kt").performClick()
        awaitLabel("Resolve conflict")
    }

    @Test
    fun compareTakeEditAndStageInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val head = mergeFixture(diff3 = dark)
                val working = remote.resolve("Cart.kt").readText()
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("Conflict 1 of 1").assertIsDisplayed()
                    onNodeWithContentDescription("Current content").assertIsDisplayed()
                    onNodeWithContentDescription("Incoming content").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-conflict-block-$dark")
                    onNodeWithText("Compare versions").performClick()
                    onNodeWithContentDescription("Base content").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-conflict-versions-$dark")
                    onNodeWithText("Back to result").performClick()
                    onNodeWithText("Edit result").performClick()
                    onNodeWithText("Review resolution…").assertIsNotEnabled()
                    onNodeWithText("Show conflicts").performClick()
                    onNodeWithText("Take left").performClick()
                    onNodeWithText("Undo choice").performClick()
                    onNodeWithText("Take both").performClick()
                    val final = "val total = subtotal + shipping - discount\n"
                    onNodeWithContentDescription("Result content").performTextReplacement(final)
                    onNodeWithText("Ready to stage.").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-conflict-edit-$dark")
                    onNodeWithText("Review resolution…").performClick()
                    onNodeWithText("Review resolution").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-conflict-confirm-$dark")
                    onNodeWithText("Back to result").performClick()
                    assertEquals(working, remote.resolve("Cart.kt").readText())
                    onNodeWithText("Review resolution…").performClick()
                    onNodeWithText("Save and stage").performClick()
                    awaitLabel("Resolved and staged Cart.kt on the host.")
                    onNodeWithText("Conflicts · 1").assertDoesNotExist()
                    onNodeWithText("Staged · 1").assertIsDisplayed()
                    assertEquals(final, remote.resolve("Cart.kt").readText())
                    assertEquals(final, fixtureGit("show", ":Cart.kt"))
                    assertEquals(head, fixtureGit("rev-parse", "HEAD").trim())
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun navigateSeveralBlocksAndConfirmDiscard() =
        withExplorer {
            val fixture = this
            mergeFixture()
            val cart = remote.resolve("Cart.kt")
            val working = cart.readText() + "middle\n" + cart.readText()
            cart.writeText(working)
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithText("Next").performClick()
                onNodeWithText("Conflict 2 of 2").assertIsDisplayed()
                onNodeWithText("Take right").performClick()
                onNodeWithText("Conflict 1 of 1").assertIsDisplayed()
                onNodeWithText("Back to changes").performClick()
                onNodeWithText("Keep reviewing").performClick()
                onNodeWithText("Undo choice").assertIsDisplayed()
                onNodeWithText("Back to changes").performClick()
                onNodeWithText("Discard edits").performClick()
                onNodeWithText("Conflicts · 1").assertIsDisplayed()
                assertEquals(working, cart.readText())
            }
        }

    @Test
    fun staleFileShowsDraftWithoutAnotherStageAction() =
        withExplorer {
            val fixture = this
            mergeFixture()
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                onNodeWithText("Take right").performClick()
                onNodeWithText("Review resolution…").performClick()
                remote.resolve("Cart.kt").writeText("changed elsewhere")
                onNodeWithText("Save and stage").performClick()
                awaitLabel("Unconfirmed resolution")
                onNodeWithContentDescription("Draft content").assertIsDisplayed()
                onNodeWithText("Save and stage").assertDoesNotExist()
                onRoot().saveUiArtifacts("remote-conflict-recovery")
                assertEquals("changed elsewhere", remote.resolve("Cart.kt").readText())
            }
        }
}
