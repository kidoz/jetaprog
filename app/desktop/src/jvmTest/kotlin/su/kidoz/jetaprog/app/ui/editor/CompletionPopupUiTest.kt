package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.editor.state.CompletionState
import kotlin.test.Test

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
}
