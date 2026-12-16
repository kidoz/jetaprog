package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import java.awt.datatransfer.DataFlavor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FoldedEditingUiTest {
    private class RecordingClipboard : Clipboard {
        val writes = mutableListOf<String>()

        @Deprecated("Use awtClipboard")
        override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("folds")

        override suspend fun getClipEntry(): ClipEntry? = null

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            writes += checkNotNull(clipEntry?.asAwtTransferable).getTransferData(DataFlavor.stringFlavor) as String
        }
    }

    @Test
    fun backwardSelectionSurvivesFirstBackspace() = checkCommand(Key.Backspace, reverse = true)

    @Test
    fun forwardSelectionSurvivesFirstDelete() = checkCommand(Key.Delete)

    @Test
    fun cutRevealsBeforeWritingTheClipboard() = checkCommand(Key.X, reverse = true)

    @Test
    fun copyReadsTheOriginalSourceWithoutExpanding() = checkCommand(Key.C)

    @Test
    fun deleteAfterRapidWordLeftRevealsInsteadOfDeletingAfterTheFold() = checkCommand(Key.Delete, edge = true)

    private fun checkCommand(
        key: Key,
        reverse: Boolean = false,
        edge: Boolean = false,
    ) = runComposeUiTest {
        val imports = "import demo.A\r\nimport demo.B"
        val suffix = "\r\n\r\nfun main() {}"
        val state =
            EditorState(
                content = imports + suffix,
                languageId = LanguageId.KOTLIN,
                cursor = Cursor(TextPosition(1, "import demo.B".length)),
            )
        val changes = mutableListOf<String>()
        val clipboard = RecordingClipboard()
        setContent {
            JetaProgTheme {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    CodeEditor(state, onContentChange = changes::add)
                }
            }
        }
        val field = onNode(hasSetTextAction())
        field.requestFocus()
        val root = checkNotNull(field.fetchSemanticsNode().root)

        fun move(
            direction: Key,
            select: Boolean,
        ) {
            root.sendKeyEvent(
                KeyEvent(
                    direction,
                    KeyEventType.KeyDown,
                    isShiftPressed = select,
                    isAltPressed = DefaultKeymap.isMac,
                    isCtrlPressed = !DefaultKeymap.isMac,
                ),
            )
        }

        fun command() {
            root.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = key.isClipboardKey()))
        }

        assertTrue("imports … (2)" in displayedEditorText().text)
        runOnIdle {
            move(Key.DirectionLeft, reverse)
            if (!edge && !reverse) move(Key.DirectionRight, true)
            command()
        }
        val selection =
            when {
                edge -> TextRange.Zero
                reverse -> TextRange(imports.length, 0)
                else -> TextRange(0, imports.length)
            }
        assertEquals(selection, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        assertEquals(emptyList(), changes)
        if (key == Key.C) {
            assertTrue("imports … (2)" in displayedEditorText().text)
            assertEquals(listOf(imports), clipboard.writes)
        } else {
            assertEquals(state.content, displayedEditorText().text)
            assertEquals(emptyList(), clipboard.writes)
            runOnIdle { command() }
            runOnIdle {
                assertEquals(listOf(if (edge) state.content.drop(1) else suffix), changes)
                assertEquals(if (key == Key.X) listOf(imports) else emptyList(), clipboard.writes)
            }
        }
    }

    @Test
    fun forwardDeletePreservesUtf16AndCrLfBoundaries() {
        val expected = TextFieldValue("xy", TextRange(1))
        assertEquals(expected, TextFieldValue("x🧭y", TextRange(1)).deleteForward())
        assertEquals(expected, TextFieldValue("x\r\ny", TextRange(1)).deleteForward())
        assertEquals(expected, TextFieldValue("xoldy", TextRange(4, 1)).deleteForward())
        val eof = TextFieldValue("x", TextRange(1))
        assertEquals(eof, eof.deleteForward())
    }
}
