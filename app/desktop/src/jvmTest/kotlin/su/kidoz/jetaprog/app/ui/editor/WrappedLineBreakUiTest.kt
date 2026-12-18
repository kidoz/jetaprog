package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WrappedLineBreakUiTest {
    @Test
    fun splitAndJoinedRowsMatchFullMeasurementIncludingTheGutter() =
        runComposeUiTest {
            val text = ("val name = \"café 東京 🧭 and some more words\"".repeat(2) + "\r\n").repeat(2200)
            val index = EditorLineIndex(text)
            val position = index.start(1680) + 32
            setContent {
                JetaProgTheme {
                    val style = editorTextStyle()
                    val height = with(LocalDensity.current) { style.lineHeight.roundToPx().toSp() }
                    val measurer = rememberTextMeasurer()
                    val bounds = Constraints(maxWidth = 340)

                    fun measure(paragraphs: EditorParagraphs) =
                        measurer.measure(paragraphs.highlight(emptyList()), style, constraints = bounds)

                    fun full(lines: EditorLineIndex) =
                        WrappedRows.measure(lines, measure(assertNotNull(editorParagraphs(lines, measureWrap = true))))

                    fun edit(
                        previous: WrappedRows,
                        lines: EditorLineIndex,
                        caret: Int,
                        expected: WrappedRows,
                    ) {
                        val draft = assertNotNull(previous.withLineBreakEdit(lines, caret))
                        val active = lines.lineOfOffset(caret)
                        val required = requiredEditorRows(100..140, active, pageLines = 25, wraps = draft)
                        val paragraphs = assertNotNull(editorParagraphs(lines, required, height, wraps = draft))
                        val viewport = assertNotNull(paragraphs.viewport)
                        assertTrue(viewport.length < lines.text.length / 2)
                        val result = draft.reflow(measure(paragraphs), viewport, lines, null)
                        assertEquals(lines.text.length, expected.start(expected.size - 1))
                        assertEquals(lines.text.length, result.start(result.size - 1))
                        assertEquals(expected.size, result.size)
                        assertEquals(expected.grid.numbers, result.grid.numbers)
                        for (row in 0 until result.size) {
                            assertEquals(expected.start(row), result.start(row))
                            assertEquals(expected.top(row), result.top(row))
                        }
                        assertEquals(expected.top(expected.size), result.top(result.size))
                    }

                    val original = full(index)
                    val edits = listOf(position to "\r\n", position to "{\r\n    \r\n}", text.length to "\r\n")
                    for ((offset, insert) in edits) {
                        val next = EditorLineIndex(text.replaceRange(offset, offset, insert))
                        val caret = offset + insert.substringBeforeLast("\r\n}").length
                        val split = full(next)
                        edit(original, next, caret, split)
                        edit(split, index, offset, original)
                    }
                    val unrelated = EditorLineIndex("x" + text.replaceRange(position, position, "\n"))
                    assertNull(original.withLineBreakEdit(unrelated, position + 2))
                    assertNull(original.withLineBreakEdit(EditorLineIndex(text + "\n\n\n"), text.length + 3))
                }
            }
        }

    @Test
    fun enterAndBackspaceKeepTheDeepCaretAndLineNumbersTogether() {
        for (face in listOf("JetBrains Mono", "Iosevka", "Fira Code")) {
            checkWrappedEditing(face)
        }
    }

    private fun checkWrappedEditing(face: String) =
        runComposeUiTest {
            val source = ("val label = \"" + "wrapped text ".repeat(11) + "\"\r\n").repeat(2500)
            val offset = EditorLineIndex(source).start(1999) + 12
            val state =
                mutableStateOf(
                    EditorState(
                        content = source,
                        cursor = Cursor(TextPosition(1999, 12)),
                        caretSyncVersion = 1L,
                        caretSyncScroll = CaretScroll.Center,
                    ),
                )
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalAppearance provides AppearanceSettings(fontFamily = face)) {
                        CodeEditor(
                            state = state.value,
                            settings = EditorSettings(wordWrap = true),
                            onContentChange = { state.value = state.value.copy(content = it) },
                        )
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()

            fun selection() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            val axis = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val height = axis.maxValue()
            assertEquals(TextRange(offset), selection())
            onRoot().saveUiArtifacts(if (face == "JetBrains Mono") "break-before" else "break-before-$face")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(TextRange(offset + 2), selection())
            assertTrue(state.value.content == source.replaceRange(offset, offset, "\r\n"))
            onNodeWithText("2001").assertIsDisplayed()
            onRoot().saveUiArtifacts(if (face == "JetBrains Mono") "break-after" else "break-after-$face")
            field.performKeyInput { pressKey(Key.Backspace) }
            assertEquals(TextRange(offset), selection())
            assertTrue(state.value.content == source)
            assertEquals(height, axis.maxValue())
            field.performTextInput("x")
            assertEquals(TextRange(offset + 1), selection())
            assertTrue(state.value.content == source.replaceRange(offset, offset, "x"))
        }
}
