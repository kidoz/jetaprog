package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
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
class RemoteEditUiTest {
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
        awaitLabel("Cart.kt")
        onNodeWithText("Cart.kt").performClick()
        awaitLabel("Edit remote file…")
        onNodeWithText("Edit remote file…").performClick()
        onNodeWithText("Review save…").assertIsNotEnabled()
    }

    @Test
    fun reviewSaveAndRestoreOriginalInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                host.allowUpload = true
                val initial = "fun total() = 25\n"
                val updated = "fun total() = 27\n"
                val file = remote.resolve("Cart.kt").apply { writeText(initial) }
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    val field = onNode(hasSetTextAction())
                    field.performTextReplacement(updated)
                    onRoot().saveUiArtifacts("remote-edit-$dark")
                    onNodeWithText("Back to preview").performClick()
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    onNodeWithText("Review save…").performClick()
                    awaitLabel("Save over SSH")
                    onNodeWithText("Your edits").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-save-$dark")
                    assertEquals(initial, file.readText())
                    assertFalse(storage.exists())
                    onNodeWithText("Save over SSH").performClick()
                    awaitLabel("Saved and verified over SSH.")
                    assertEquals(updated, file.readText())
                    onNodeWithText("Edit history…").performClick()
                    awaitLabel("Open original")
                    onRoot().saveUiArtifacts("remote-history-$dark")
                    onNodeWithText("Open original").performClick()
                    assertEquals(initial, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                    onNodeWithText("Review save…").performClick()
                    awaitLabel("Save over SSH")
                    assertEquals(updated, file.readText())
                    onNodeWithText("Save over SSH").performClick()
                    awaitLabel("Saved and verified over SSH.")
                    assertEquals(initial, file.readText())
                    assertEquals(2, host.uploads)
                    assertFalse(local.exists())
                }
            }
        }
    }

    @Test
    fun conflictBlocksSaveAndOffersDraftRecovery() =
        withExplorer {
            val fixture = this
            val file = remote.resolve("Cart.kt").apply { writeText("one") }
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                val field = onNode(hasSetTextAction())
                field.performTextReplacement("two")
                file.writeText("three")
                onNodeWithText("Review save…").performClick()
                awaitLabel("Use latest as base")
                onNodeWithText("Save over SSH").assertDoesNotExist()
                onRoot().saveUiArtifacts("remote-edit-conflict")
                onNodeWithText("Use latest as base").performClick()
                awaitLabel("Keep draft locally")
                assertEquals("two", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                onNodeWithText("Keep draft locally").performClick()
                awaitLabel("Draft kept in Edit history.")
                onNodeWithText("Edit history…").performClick()
                awaitLabel("Open draft")
                onNodeWithText("Open draft").performClick()
                assertEquals("two", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                onNodeWithText("Back to preview").performClick()
                onNodeWithText("Discard edits").performClick()
                onNodeWithText("three").assertIsDisplayed()
                assertEquals("three", file.readText())
                assertEquals(0, host.uploads)
            }
        }
}
