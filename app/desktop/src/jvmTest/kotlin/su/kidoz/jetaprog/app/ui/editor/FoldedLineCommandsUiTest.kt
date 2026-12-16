package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.components.MenuBarItem
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FoldedLineCommandsUiTest {
    private val imports = "import demo.A\r\nimport demo.B\r\nimport demo.C"
    private val suffix = "\r\nfun main() {}"

    @Test
    fun codeMenuDeleteRevealsBeforeEditing() = checkCommand(Key.Y, "Delete Line")

    @Test
    fun codeMenuDuplicateRevealsBeforeEditing() = checkCommand(Key.D, "Duplicate Line")

    @Test
    fun codeMenuCommentRevealsBeforeEditing() = checkCommand(Key.Slash, "Toggle Line Comment")

    @Test
    fun contextMenuDeleteRevealsBeforeEditing() = checkCommand(Key.Y, "Delete Line", context = true)

    @Test
    fun contextMenuDuplicateRevealsBeforeEditing() = checkCommand(Key.D, "Duplicate Line", context = true)

    @Test
    fun contextMenuCommentRevealsBeforeEditing() = checkCommand(Key.Slash, "Toggle Line Comment", context = true)

    @Test
    fun rightClickingAnUnselectedLabelKeepsItFoldedUntilTheCommand() =
        runComposeUiTest {
            val prefix = "package demo\r\n\r\n"
            val state = EditorState(content = prefix + imports + suffix, languageId = LanguageId.KOTLIN)
            val changes = mutableListOf<String>()
            setContent { JetaProgTheme { CodeEditor(state, onContentChange = changes::add) } }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performMouseInput { click(Offset(20f, 56f), button = MouseButton.Secondary) }
            val expected = TextRange(prefix.length, prefix.length + imports.length)
            assertTrue("imports … (3)" in displayedEditorText().text)
            assertEquals(expected, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            onNodeWithText("Delete Line").performClick()
            assertEquals(state.content, displayedEditorText().text)
            assertEquals(expected, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            assertEquals(emptyList(), changes)
        }

    private fun checkCommand(
        key: Key,
        label: String,
        context: Boolean = false,
    ) = runComposeUiTest {
        val state =
            EditorState(
                content = imports + suffix,
                languageId = LanguageId.KOTLIN,
                cursor = Cursor(TextPosition(2, "import demo.C".length)),
            )
        val changes = mutableListOf<String>()
        val menu = EditorLineCommands()
        setContent {
            JetaProgTheme {
                CompositionLocalProvider(LocalEditorLineCommands provides menu) {
                    Column {
                        MenuBarItem("Code", menu.entries)
                        CodeEditor(
                            state,
                            onContentChange = { error("Line operations need their own undo step") },
                            onClipboardChange = changes::add,
                        )
                    }
                }
            }
        }
        val field = onNode(hasSetTextAction())
        field.requestFocus()
        field.performKeyInput {
            withKeyDown(if (DefaultKeymap.isMac) Key.AltLeft else Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionLeft) }
            }
        }
        val reversed = TextRange(imports.length, 0)
        assertEquals(reversed, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        assertTrue("imports … (3)" in displayedEditorText().text)
        if (context) {
            field.performMouseInput { click(Offset(20f, 12f), button = MouseButton.Secondary) }
        } else {
            onNodeWithText("Code").performClick()
        }
        onNodeWithText(label).performClick()
        assertEquals(state.content, displayedEditorText().text)
        assertEquals(reversed, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        assertEquals(emptyList(), changes)
        field.assertIsFocused()
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }
        val expected =
            when (key) {
                Key.Y -> "fun main() {}"
                Key.D -> "$imports\r\n$imports$suffix"
                else -> imports.replace("import", "// import") + suffix
            }
        assertEquals(expected, displayedEditorText().text)
        assertEquals(listOf(expected), changes)
    }
}
