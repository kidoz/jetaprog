package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import java.awt.datatransfer.StringSelection
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class EditorClipboardUiTest {
    private class TestClipboard : Clipboard {
        val read = CompletableDeferred<ClipEntry?>()

        @Deprecated("Use awtClipboard")
        override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("test")

        val started = CompletableDeferred<Unit>()

        override suspend fun getClipEntry(): ClipEntry? {
            started.complete(Unit)
            return read.await()
        }

        override suspend fun setClipEntry(clipEntry: ClipEntry?): Unit = error("Clipboard is busy")
    }

    private val selected = EditorState(content = "xold!", cursor = Cursor(TextPosition(0, 1), TextPosition(0, 4)))

    @Test
    fun shiftLeftAfterPasteSelectsOneWholeCharacterBeforeBackspace() =
        runComposeUiTest {
            val board = TestClipboard()
            val changes = mutableListOf<String>()
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        CodeEditor(selected, onContentChange = changes::add)
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.V, KeyEventType.KeyDown, isMetaPressed = true))
                root.sendKeyEvent(KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown, isShiftPressed = true))
                root.sendKeyEvent(KeyEvent(Key.Backspace, KeyEventType.KeyDown))
            }
            waitUntil(timeoutMillis = 3000) { board.started.isCompleted }
            runOnIdle { board.read.complete(ClipEntry(StringSelection("e\u0301🧭"))) }
            waitUntil(timeoutMillis = 3000) { changes.size == 2 }
            assertEquals(listOf("xe\u0301🧭!", "xe\u0301!"), changes)
            assertEquals(TextRange(3), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun losingFocusCancelsASuspendedPasteAndAllowsFreshInput() =
        runComposeUiTest {
            val board = TestClipboard()
            val changes = mutableListOf<String>()
            lateinit var focus: FocusManager
            setContent {
                JetaProgTheme {
                    focus = LocalFocusManager.current
                    CompositionLocalProvider(LocalClipboard provides board) {
                        CodeEditor(EditorState(content = "abc"), onContentChange = changes::add)
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle { root.sendKeyEvent(KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true)) }
            waitUntil(timeoutMillis = 3000) { board.started.isCompleted }
            runOnIdle { focus.clearFocus(force = true) }
            field.requestFocus()
            runOnIdle {
                board.read.complete(ClipEntry(StringSelection("late")))
                root.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            }
            waitForIdle()
            assertEquals(listOf("\nabc"), changes)
        }

    @Test
    fun switchingDocumentsDuringPasteDropsItsQueuedSelection() =
        runComposeUiTest {
            val board = TestClipboard()
            val changes = mutableListOf<String>()
            val model = mutableStateOf(selected.copy(activeDocumentUri = DocumentUri.file("/a.kt")))
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        CodeEditor(model.value, onContentChange = changes::add)
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true))
                root.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyDown, isShiftPressed = true))
            }
            waitUntil(timeoutMillis = 3000) { board.started.isCompleted }
            runOnIdle { model.value = EditorState(content = "second", activeDocumentUri = DocumentUri.file("/b.kt")) }
            runOnIdle { board.read.complete(ClipEntry(StringSelection("late"))) }
            waitForIdle()
            assertEquals(emptyList(), changes)
            assertEquals("second", displayedEditorText().text)
            assertEquals(TextRange.Zero, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun slowPasteReplacesTheReversedSelectionBeforeEnter() =
        runComposeUiTest {
            val board = TestClipboard()
            val changes = mutableListOf<String>()
            val pastes = mutableListOf<String>()
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        CodeEditor(selected, onContentChange = changes::add, onClipboardChange = pastes::add)
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.V, KeyEventType.KeyDown, isMetaPressed = true))
                root.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            }
            runOnIdle {
                assertEquals(emptyList(), changes)
                board.read.complete(ClipEntry(StringSelection("λ\r\n東京🧭")))
            }
            waitUntil(timeoutMillis = 3000) { changes.isNotEmpty() }
            assertEquals(listOf("xλ\r\n東京🧭!"), pastes)
            assertEquals(listOf("xλ\r\n東京🧭\r\n!"), changes)
            assertEquals(TextRange(10), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun compositionAfterUndoReplacesTheRestoredSelectionOnce() =
        runComposeUiTest {
            val model = mutableStateOf(EditorState(content = "xa!", cursor = Cursor(TextPosition(0, 2))))
            val restore = CompletableDeferred<Unit>()
            val changes = mutableListOf<String>()
            lateinit var input: PlatformTextInputMethodRequest
            val history =
                EditorHistory { _, _ ->
                    restore.await()
                    model.value = selected.copy(documentVersion = 2)
                    model.value
                }
            setContent {
                InterceptPlatformTextInput(
                    interceptor = { request, _ ->
                        input = request
                        awaitCancellation()
                    },
                ) {
                    JetaProgTheme {
                        CompositionLocalProvider(LocalEditorHistory provides history) {
                            CodeEditor(model.value, onContentChange = changes::add)
                        }
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                root.sendKeyEvent(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true))
                input.editText { setComposingText("きょう", 1) }
                input.editText { commitText("京都", 1) }
            }
            runOnIdle {
                assertEquals(emptyList(), changes)
                restore.complete(Unit)
            }
            waitUntil(timeoutMillis = 3000) { changes.size >= 2 }
            assertEquals(listOf("xきょう!", "x京都!"), changes)
            assertEquals(TextRange(3), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun unavailableClipboardNeverDeletesASelection() =
        runTest {
            val board = TestClipboard()
            val before = TextFieldValue("xold!", TextRange(4, 1))
            board.read.complete(null)
            for (key in listOf(Key.X, Key.V)) {
                board.editSelection(key, { before }) { error("Unexpected edit") }
            }
        }
}
