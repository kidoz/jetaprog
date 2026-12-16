package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import java.awt.Canvas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.awt.event.KeyEvent as AwtKeyEvent

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class EditorKeyQueueUiTest {
    private fun typed(char: Char): KeyEvent {
        val event = AwtKeyEvent(Canvas(), AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, char)
        return KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = char.code, nativeEvent = event)
    }

    @Test
    fun smartEnterAndFollowingLettersUseTheSameBufferBeforeTheNextDraw() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(content = "    title\r\n", cursor = Cursor(TextPosition(0, 9))))
            val snapshots = mutableListOf<TextPosition>()
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state.value,
                        onContentChange = {
                            val before = state.value
                            snapshots.add(before.cursor.position)
                            state.value = before.copy(content = it, documentVersion = before.documentVersion + 1)
                        },
                        onCursorMove = { state.value = state.value.copy(cursor = Cursor(it)) },
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
                root.sendKeyEvent(typed('a'))
                root.sendKeyEvent(KeyEvent(Key.Backspace, KeyEventType.KeyDown))
                root.sendKeyEvent(typed('b'))
            }
            waitForIdle()
            assertEquals("    title\r\n    b\r\n", state.value.content)
            assertEquals(TextPosition(0, 9), snapshots.first())
            assertEquals(TextPosition(1, 5), state.value.cursor.position)
            assertEquals(TextRange(16), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun typingWaitsForUndoAndUsesTheRestoredCaret() =
        runComposeUiTest {
            val model = mutableStateOf(EditorState(content = "ab!", cursor = Cursor(TextPosition(0, 2))))
            val restore = CompletableDeferred<Unit>()
            val history =
                EditorHistory { _, intent ->
                    assertEquals(EditorIntent.Undo, intent)
                    restore.await()
                    val cursor = Cursor(TextPosition(0, 1))
                    model.value = model.value.copy(content = "a!", cursor = cursor, documentVersion = 2)
                    model.value
                }
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalEditorHistory provides history) {
                        CodeEditor(
                            model.value,
                            onContentChange = { model.value = model.value.copy(content = it, documentVersion = 3) },
                        )
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true))
                root.sendKeyEvent(typed('c'))
            }
            runOnIdle {
                assertEquals("ab!", model.value.content)
                restore.complete(Unit)
            }
            waitUntil(timeoutMillis = 3000) { model.value.content == "ac!" }
            assertEquals(TextRange(2), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun changingDocumentsCancelsQueuedTyping() =
        runComposeUiTest {
            val original = DocumentUri.file("/a.kt")
            val model = mutableStateOf(EditorState(activeDocumentUri = original, content = "first"))
            val started = CompletableDeferred<Unit>()
            val restore = CompletableDeferred<Unit>()
            val changes = mutableListOf<String>()
            val history =
                EditorHistory { _, _ ->
                    started.complete(Unit)
                    restore.await()
                    model.value
                }
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalEditorHistory provides history) {
                        CodeEditor(model.value, onContentChange = changes::add)
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true))
                root.sendKeyEvent(typed('x'))
            }
            waitUntil(timeoutMillis = 3000) { started.isCompleted }
            runOnIdle { model.value = EditorState(activeDocumentUri = DocumentUri.file("/b.kt"), content = "second") }
            runOnIdle { restore.complete(Unit) }
            waitForIdle()
            assertTrue(changes.isEmpty())
            assertEquals("second", displayedEditorText().text)
        }

    @Test
    fun backspaceAndReplacementRespectUtf16BoundariesAndReversedSelections() {
        assertEquals(TextFieldValue("x", TextRange(1)), TextFieldValue("x\r\n", TextRange(3)).backspace())
        assertEquals(TextFieldValue("x", TextRange(1)), TextFieldValue("x🧭", TextRange(3)).backspace())
        val selection = TextFieldValue("pasted", TextRange(5, 1))
        assertEquals(TextFieldValue("pd", TextRange(1)), selection.backspace())
        assertEquals(TextFieldValue("pλd", TextRange(2)), selection.insertCharacter('λ'))
    }
}
