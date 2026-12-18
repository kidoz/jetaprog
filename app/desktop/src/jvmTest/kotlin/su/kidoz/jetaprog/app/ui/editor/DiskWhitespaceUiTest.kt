package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.text.style.TextDecoration
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DiskWhitespaceUiTest {
    private val source = "package atlas\n\nfun connect() {\n\tclient.open()  \n\ttrace()\n}\n"
    private val revision = "package atlas\n\nfun connect() {\n    client.open()\n\ttrace()\r\n}\n"

    private fun ComposeUiTest.show(
        left: String = source,
        right: String = revision,
        dark: Boolean = true,
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                DiskComparison("/atlas/src/Connect.kt", left, right, false, {}, {})
            }
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts(name)
    }

    @Test
    fun showsTabsAndTrailingSpacesOnDemand() =
        runComposeUiTest {
            show()
            onNodeWithText("Line endings differ").assertIsDisplayed()
            capture("spaces-off")
            onNodeWithText("Show whitespace").assertIsOff().performClick().assertIsOn()
            onNodeWithText("→client.open()··").assertIsDisplayed()
            onNodeWithText("····client.open()").assertIsDisplayed()
            capture("spaces-dark")
            onNodeWithText("Show whitespace").performClick().assertIsOff()
            onNodeWithText("\tclient.open()  ").assertIsDisplayed()
        }

    @Test
    fun distinguishesMixedEndingsAndEndOfFile() =
        runComposeUiTest {
            show("a\r\nb\rc", "a\nb\nc", dark = false)
            onNodeWithText("Only line endings differ").assertIsDisplayed()
            onNodeWithText("Show whitespace").performClick()
            onNodeWithText("CRLF").assertIsDisplayed()
            onNodeWithText("CR").assertIsDisplayed()
            assertEquals(2, onAllNodesWithText("LF").fetchSemanticsNodes().size)
            assertEquals(2, onAllNodesWithText("EOF").fetchSemanticsNodes().size)
            capture("spaces-mixed")
        }

    @Test
    fun navigatesChangesThatOnlyAffectLineEndings() =
        runComposeUiTest {
            show("a\nb\nc\nd", "a\r\nb\nc\rd")
            onNodeWithText("Show whitespace").performClick()
            onNodeWithText("Difference 1 of 2").assertIsDisplayed()
            onNodeWithText("Keep editing").performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            capture("spaces-next")
        }

    @Test
    fun keyboardTogglePreservesInlineRangesAndUnderlinesOnlyTheTrailingRun() =
        runComposeUiTest {
            show("→\tx  ", "→\ty", dark = false)
            val toggle = onNodeWithText("Show whitespace")
            toggle.performSemanticsAction(SemanticsActions.RequestFocus)
            toggle.performKeyInput { pressKey(Key.Spacebar) }
            toggle.assertIsOn().assertIsFocused()
            val node = onNodeWithText("→→x··").fetchSemanticsNode()
            val marked = node.config[SemanticsProperties.Text].single()
            val underline = marked.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }
            assertEquals(3, underline.start)
            assertEquals(5, underline.end)
            val tab = marked.spanStyles.single { it.item.color != Color.Unspecified }
            assertEquals(1, tab.start)
            assertEquals(2, tab.end)
            val edit = marked.spanStyles.single { it.item.background != Color.Unspecified }
            assertEquals("x··", marked.text.substring(edit.start, edit.end))
            toggle.performKeyInput { pressKey(Key.Spacebar) }
            toggle.assertIsOff()
            onNodeWithText("→\tx  ").assertIsDisplayed()
        }

    @Test
    fun showsAMissingFinalNewlineWithoutLabellingTheGap() =
        runComposeUiTest {
            show("fun run() = start()", "fun run() = start()\n", dark = false)
            onNodeWithText("Show whitespace").performClick()
            onNodeWithText("LF").assertIsDisplayed()
            assertEquals(2, onAllNodesWithText("EOF").fetchSemanticsNodes().size)
            capture("spaces-final")
        }

    @Test
    fun exposesDistantEndingChangeInALargeFile() =
        runComposeUiTest {
            val prefix = "val keep = true\n".repeat(1500)
            show(prefix + "last\nend", prefix + "last\r\nend")
            waitUntilExactlyOneExists(hasText("Only line endings differ"), timeoutMillis = 5000)
            onNodeWithText("Show whitespace").performClick()
            onNodeWithText("CRLF").assertIsDisplayed()
            onNodeWithText("First difference at line 1501").assertIsDisplayed()
        }
}
