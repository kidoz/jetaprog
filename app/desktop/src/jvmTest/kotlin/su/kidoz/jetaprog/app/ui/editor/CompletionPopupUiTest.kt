package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.editor.state.CompletionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Rendered tests for the completion popup: a row shows the parameter list after the name
 * and the type on the right, on both palettes.
 */
@OptIn(ExperimentalTestApi::class)
class CompletionPopupUiTest {
    private val padTail = "(text: String, width: Int)"
    private val joinTail = "(separator: CharSequence, prefix: CharSequence, postfix: CharSequence)"

    @Test
    fun showsTheParameterListAfterTheNameAndTheTypeOnTheRight() =
        runComposeUiTest {
            show(smartCompletion)
            assertRows()
            onNodeWithTag(POPUP).saveUiArtifacts("completion-popup-dark")
        }

    @Test
    fun showsTheSameRowsOnTheLightPalette() =
        runComposeUiTest {
            show(smartCompletion, darkTheme = false)
            assertRows()
            onNodeWithTag(POPUP).saveUiArtifacts("completion-popup-light")
        }

    @Test
    fun prefersTheServersDetailOverTheProvidersType() =
        runComposeUiTest {
            // A server that spells the whole signature into `detail` is the richer text.
            val signature = "fn pad(text: &str, width: usize) -> String"
            val item =
                CompletionItem(
                    label = "pad",
                    kind = CompletionItemKind.Function,
                    detail = signature,
                    returnTypeName = "String",
                )
            show(CompletionState(isVisible = true, items = listOf(item)))

            onNodeWithText("pad").assertTextEquals("pad", signature)
        }

    @Test
    fun showsNothingBesideTheNameWhenTheItemCarriesNoTypeOrTail() =
        runComposeUiTest {
            val item = CompletionItem(label = "title", kind = CompletionItemKind.Variable)
            show(CompletionState(isVisible = true, items = listOf(item)))

            onNodeWithText("title").assertTextEquals("title")
        }

    /**
     * Smart completion narrowed to `String`: Kotlin's own providers type their items and
     * give functions their parameter list.
     */
    private val smartCompletion =
        CompletionState(
            isVisible = true,
            smartTypeName = "String",
            items =
                listOf(
                    CompletionItem(
                        label = "pad",
                        kind = CompletionItemKind.Function,
                        tailText = padTail,
                        returnTypeName = "String",
                    ),
                    CompletionItem(
                        label = "joinToString",
                        kind = CompletionItemKind.Function,
                        tailText = joinTail,
                        returnTypeName = "String",
                    ),
                ),
        )

    private fun ComposeUiTest.assertRows() {
        onNodeWithText("Expected type: String").assertIsDisplayed()
        onNodeWithText("pad$padTail").assertTextEquals("pad$padTail", "String")
        // The long parameter list is cut by the layout; the text itself stays whole.
        onNodeWithText("joinToString$joinTail").assertTextEquals("joinToString$joinTail", "String")
    }

    private fun ComposeUiTest.show(
        state: CompletionState,
        darkTheme: Boolean = true,
    ) {
        setContent {
            JetaProgTheme(darkTheme = darkTheme) {
                CompletionPopup(
                    state = state,
                    onItemSelect = {},
                    onDismiss = {},
                    modifier = Modifier.testTag(POPUP),
                )
            }
        }
    }

    private companion object {
        const val POPUP = "completion-popup"
    }

    @Test
    fun arrowNavigationOnlyScrollsWhenTheSelectionCrossesAnEdge() =
        runComposeUiTest {
            val items =
                List(2000) { i ->
                    CompletionItem(
                        label = "findUser$i",
                        kind = CompletionItemKind.Method,
                        tailText = "(id: Long)",
                        returnTypeName = "User?",
                        documentation = "Find account $i by ID. Returns null when no user is found.",
                    )
                }
            val popup = mutableStateOf(CompletionState(isVisible = true, items = items, filterText = "fu"))
            var accepted: CompletionItem? = null
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CompletionPopup(popup.value, { accepted = it }, {}, modifier = Modifier.testTag(POPUP))
                }
            }

            fun row(i: Int) = onNodeWithText("findUser$i(id: Long)")
            val first = row(0).getBoundsInRoot().top
            runOnIdle { popup.value = popup.value.copy(selectedIndex = 5) }
            assertEquals(first, row(0).assertIsDisplayed().getBoundsInRoot().top)
            row(5).assertIsSelected()
            onNodeWithText("6 / 2000").assertIsDisplayed()
            onNodeWithTag(POPUP).saveUiArtifacts("completion-navigation")
            runOnIdle { popup.value = popup.value.copy(selectedIndex = 12) }
            row(12).assertIsDisplayed().assertIsSelected()
            assertEquals(first, row(1).assertIsDisplayed().getBoundsInRoot().top)
            runOnIdle { popup.value = popup.value.copy(selectedIndex = 1800) }
            row(1800).assertIsDisplayed().assertIsSelected()
            onNodeWithText("Find account 1800", substring = true).assertIsDisplayed()
            runOnIdle { popup.value = popup.value.copy(items = items.take(8), selectedIndex = 0) }
            row(0).assertIsDisplayed().assertIsSelected()
            row(3).performClick()
            assertEquals(items[3], accepted)
        }

    @Test
    fun aLongServerDetailLeavesTheMethodNameReadableAndTheDocumentIntact() =
        runComposeUiTest {
            val doc = "x".repeat(1023) + "😀" + "more".repeat(5000)
            assertEquals("x".repeat(1023) + "…", documentationPreview(doc))
            val signature = "fun fetchAccount(id: AccountId, scope: Workspace): AccountDetails"
            val item =
                CompletionItem(
                    label = "fetchAccount",
                    detail = signature,
                    kind = CompletionItemKind.Method,
                    documentation =
                        "Load account details for the active workspace.\n\n" +
                            "Uses the cached profile when available. Returns null when the account is inactive.\n\n" +
                            "Parameters\n    id — Account identifier\n    scope — Current workspace\n\n" + doc,
                )
            show(CompletionState(isVisible = true, items = listOf(item), filterText = "fetch"), darkTheme = false)
            val name = onNodeWithText(item.label, useUnmergedTree = true).assertIsDisplayed()
            val detail = onNodeWithText(signature, useUnmergedTree = true).assertIsDisplayed()
            assertTrue(
                name.fetchSemanticsNode().boundsInRoot.width >= detail.fetchSemanticsNode().boundsInRoot.width * 0.6f,
            )
            onNodeWithText("Load account details", substring = true).assertIsDisplayed()
            assertTrue(item.documentation.orEmpty().endsWith(doc))
            onNodeWithTag(POPUP).saveUiArtifacts("completion-preview")
        }
}
