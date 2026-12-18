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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.CompletableDeferred
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.awt.datatransfer.StringSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class EditorNavigationUiTest {
    private val wordKey = if (DefaultKeymap.isMac) Key.AltLeft else Key.CtrlLeft

    @Test
    fun pageSelectionCrossesCollapsedImportsInVisualRows() =
        runComposeUiTest {
            val prefix = "// before\n".repeat(100)
            val imports = (1..30).joinToString("\n") { "import demo.Item$it" }
            val text = "$prefix$imports\n" + "// after\n".repeat(120)
            val start = text.indexOf("// after") + 3
            val state =
                EditorState(
                    content = text,
                    languageId = LanguageId.KOTLIN,
                    cursor = Cursor(TextPosition(130, 3)),
                    caretSyncVersion = 1L,
                    caretSyncScroll = CaretScroll.Center,
                )
            setContent { JetaProgTheme { CodeEditor(state, onContentChange = {}) } }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val layouts = mutableListOf<TextLayoutResult>()
            field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
            val layout = layouts.single()
            val height = field.fetchSemanticsNode().boundsInWindow.height
            val input = layout.layoutInput
            val rowHeight = with(input.density) { input.style.lineHeight.toPx() }
            val page = (height / rowHeight).toInt()
            val target = layout.getLineStart(101 - page) + 3
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.PageUp) } }
            val cfg = field.fetchSemanticsNode().config
            assertEquals(TextRange(start, target), cfg[SemanticsProperties.TextSelectionRange])
            assertTrue("imports … (30)" in displayedEditorText().text)
            val top = layout.getCursorRect(target).top - cfg[SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue(top in 0f..height)
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.PageDown) } }
            assertEquals(TextRange(start), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun wordMovementTreatsTheFoldAsOneUnit() =
        runComposeUiTest {
            val imports = "import demo.A\nimport demo.B"
            val state = EditorState(content = "$imports\n\nfun main() {}", languageId = LanguageId.KOTLIN)
            setContent { JetaProgTheme { CodeEditor(state, onContentChange = {}) } }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performKeyInput { withKeyDown(wordKey) { pressKey(Key.DirectionRight) } }
            val after = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            assertEquals(TextRange(imports.length), after)
            field.performKeyInput { withKeyDown(wordKey) { pressKey(Key.DirectionLeft) } }
            assertEquals(TextRange.Zero, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            assertTrue("imports … (2)" in displayedEditorText().text)
        }

    @Test
    fun homeAndEndUseTheCurrentWrappedRow() =
        runComposeUiTest {
            val text = "one two three four ".repeat(120)
            val state = EditorState(content = text, cursor = Cursor(TextPosition(0, text.length / 2)))
            setContent {
                JetaProgTheme {
                    CodeEditor(state, onContentChange = {}, settings = EditorSettings(wordWrap = true))
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val layouts = mutableListOf<TextLayoutResult>()
            field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
            val layout = layouts.single()
            val row = layout.getLineForOffset(text.length / 2)
            assertTrue(row > 0)
            field.performKeyInput { pressKey(Key.MoveHome) }
            val start = TextRange(layout.getLineStart(row))
            assertEquals(start, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.performKeyInput { pressKey(Key.MoveEnd) }
            val end = TextRange(layout.getLineEnd(row, visibleEnd = true))
            assertEquals(end, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun wordSelectionWaitsForPasteAndUsesTheNewAnchor() =
        runComposeUiTest {
            val pending = CompletableDeferred<ClipEntry?>()
            val board =
                object : Clipboard {
                    @Deprecated("Use awtClipboard")
                    override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("test")

                    override suspend fun getClipEntry(): ClipEntry? = pending.await()

                    override suspend fun setClipEntry(clipEntry: ClipEntry?): Unit = error("Unexpected write")
                }
            val original = EditorState(content = "old tail", cursor = Cursor(TextPosition(0, 3), TextPosition.Zero))
            val edits = mutableListOf<String>()
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        CodeEditor(original, onContentChange = edits::add)
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true))
                root.sendKeyEvent(
                    KeyEvent(
                        Key.DirectionLeft,
                        KeyEventType.KeyDown,
                        isShiftPressed = true,
                        isAltPressed = DefaultKeymap.isMac,
                        isCtrlPressed = !DefaultKeymap.isMac,
                    ),
                )
            }
            runOnIdle { pending.complete(ClipEntry(StringSelection("one two"))) }
            waitUntil(timeoutMillis = 3000) { edits.isNotEmpty() }
            waitForIdle()
            assertEquals(listOf("one two tail"), edits)
            assertEquals(TextRange(7, 4), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }
}
