package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Inspect the actual field layout, including visual transformations, independently of the source buffer. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.displayedEditorText(): AnnotatedString = editorLayout().layoutInput.text

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.editorLayout(): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
    return layouts.single()
}

@OptIn(ExperimentalTestApi::class)
class CodeEditorRenderingUiTest {
    private val keyword = Token(TokenType.KEYWORD, 0, 3)

    @Test
    fun switchingToAMediumWindowsDocumentKeepsTheCaretAndEditsWholeLineEndings() =
        runComposeUiTest {
            val line = "    \"setting\": \"example value\",\r\n"
            val text = line.repeat(1_220)
            val state = mutableStateOf(EditorState(activeDocumentUri = DocumentUri.file("/w/project.csproj")))
            setContent {
                JetaProgTheme {
                    CodeEditor(state = state.value, onContentChange = { state.value = state.value.copy(content = it) })
                }
            }
            runOnIdle {
                state.value =
                    EditorState(
                        activeDocumentUri = DocumentUri.file("/w/settings.json"),
                        content = text,
                        cursor = Cursor(position = TextPosition(900, 0)),
                    )
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val start = 900 * line.length
            assertEquals(text, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            assertEquals(TextRange(start), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.performKeyInput { pressKey(Key.Backspace) }
            runOnIdle { assertEquals(text.removeRange(start - 2, start), state.value.content) }
            field.performTextInput("X")
            runOnIdle { assertEquals(text.replaceRange(start - 2, start, "X"), state.value.content) }
        }

    @Test
    fun largeEditsRotateLayoutCachesWithoutChangingGlyphWidthsOrTheSelection() =
        runComposeUiTest {
            // Exercise the per-document cache with a large buffer below the paging row threshold.
            val content = "val target = 42 // unpaged document\n".repeat(2_000)
            val file =
                EditorState(
                    activeDocumentUri = DocumentUri.file("/w/large.kt"),
                    content = content,
                    cursor = Cursor(position = TextPosition(0, 4), anchor = TextPosition(0, 10)),
                    tokens = TokenList(listOf(keyword)),
                )
            val state = mutableStateOf(file)
            var edited = ""
            setContent { JetaProgTheme { CodeEditor(state = state.value, onContentChange = { edited = it }) } }

            val first = editorLayout()
            runOnIdle { state.value = file.copy(documentVersion = 2, content = content + "a") }
            assertSame(first.layoutInput.fontFamilyResolver, editorLayout().layoutInput.fontFamilyResolver)
            runOnIdle { state.value = file.copy(documentVersion = 16, content = content + "ab") }
            val next = editorLayout()
            assertNotSame(first.layoutInput.fontFamilyResolver, next.layoutInput.fontFamilyResolver)
            assertEquals(first.getBoundingBox(5), next.getBoundingBox(5))
            assertEquals(first.layoutInput.text.spanStyles, next.layoutInput.text.spanStyles)
            onNode(hasSetTextAction()).performTextInput("answer")
            runOnIdle { assertEquals(content.replaceFirst("target", "answer") + "ab", edited) }
        }

    @Test
    fun paragraphBoundariesPreserveSourceRowsClicksAndKeyboardEdits() =
        runComposeUiTest {
            val line = "val target = 42\n"
            val content = line.repeat(12_000)
            val state =
                mutableStateOf(EditorState(activeDocumentUri = DocumentUri.file("/w/input.kt"), content = content))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CodeEditor(
                        state = state.value,
                        onContentChange = { state.value = state.value.copy(content = it) },
                    )
                }
            }

            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val layout = editorLayout()
            assertEquals(12_001, layout.lineCount)
            assertEquals(content, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            val breaks =
                layout.layoutInput.text.paragraphStyles
                    .map { it.end }
                    .filter { it < content.length }
            assertTrue(breaks.size >= 2)
            for (next in breaks) {
                val row = next / line.length - 1
                assertEquals(next, layout.getLineStart(row + 1))
                assertEquals(next - 1, layout.getLineEnd(row, visibleEnd = true))
                assertEquals(row, layout.getLineForOffset(next - 1))
                assertEquals(row + 1, layout.getLineForOffset(next))
                val middle = (layout.getLineTop(row) + layout.getLineBottom(row)) / 2
                assertEquals(next - 1, layout.getOffsetForPosition(Offset(layout.size.width + 10f, middle)))
            }
            val next = breaks.first()
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(next - 1, next - 1, true).let { } }
            field.performKeyInput { pressKey(Key.DirectionRight) }
            assertEquals(TextRange(next), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.performKeyInput { pressKey(Key.Backspace) }
            val joined = content.removeRange(next - 1, next)
            runOnIdle { assertEquals(joined, state.value.content) }
            field.performTextInput("\n")
            runOnIdle { assertEquals(content, state.value.content) }
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(next - 2, next + 1, true).let { } }
            field.performTextInput("X")
            runOnIdle { assertEquals(content.replaceRange(next - 2, next + 1, "X"), state.value.content) }
        }

    @Test
    fun largeTabsReuseBoundedLayoutsUntilRotationAndRespectDisplaySettings() =
        runComposeUiTest {
            val file =
                EditorState(activeDocumentUri = DocumentUri.file("/w/input.kt"), content = "val x = 1\n".repeat(12_000))
            val state = mutableStateOf(file)
            val settings = mutableStateOf(EditorSettings.DEFAULT)
            setContent {
                JetaProgTheme {
                    CodeEditor(state = state.value, settings = settings.value, onContentChange = {})
                }
            }

            val first = editorLayout().layoutInput
            assertTrue(first.text.paragraphStyles.isNotEmpty())
            val second = file.copy(activeDocumentUri = DocumentUri.file("/w/other.kt"), content = file.content + "end")
            runOnIdle { state.value = second }
            val switched = editorLayout().layoutInput
            assertSame(first.fontFamilyResolver, switched.fontFamilyResolver)
            assertEquals(
                second.content,
                onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
            )
            runOnIdle { state.value = second.copy(documentVersion = 64) }
            assertNotSame(first.fontFamilyResolver, editorLayout().layoutInput.fontFamilyResolver)

            runOnIdle { settings.value = EditorSettings.DEFAULT.copy(wordWrap = true) }
            assertEquals(second.content, displayedEditorText().text)
            runOnIdle { settings.value = EditorSettings.DEFAULT.copy(wordWrap = true, showWhitespace = true) }
            assertEquals(second.content.replace(' ', '·'), displayedEditorText().text)
            assertEquals(
                second.content,
                onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
            )
            runOnIdle { settings.value = EditorSettings.DEFAULT.copy(showWhitespace = true) }
            assertTrue(displayedEditorText().paragraphStyles.isEmpty())
        }

    @Test
    fun navigatingBeyondTheOpeningRowsKeepsColumnsSelectionsAndTheFinalLineEditable() =
        runComposeUiTest {
            val text = "val target = 42\n".repeat(12_000) + "last"
            val start = text.indexOf("val", text.length / 2)
            val state = mutableStateOf(EditorState(content = text))
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state = state.value,
                        onContentChange = { state.value = state.value.copy(content = it) },
                    )
                }
            }

            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val first = editorLayout()
            assertEquals(text.length, first.layoutInput.text.length)
            assertTrue(first.getBoundingBox(start).top > first.getBoundingBox(0).top)
            assertEquals(
                "last",
                first.layoutInput.text.text
                    .takeLast(4),
            )
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(start + 5, start + 5, false).let { } }
            val middle = editorLayout()
            assertEquals(first.size, middle.size)
            assertEquals(
                "val target = 42",
                middle.layoutInput.text.text
                    .substring(start, start + 15),
            )
            field.performKeyInput { pressKey(Key.DirectionDown) }
            assertEquals(
                TextRange(start + 21),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(text.length, text.length, true).let { } }
            assertEquals(first.size, editorLayout().size)
            field.performTextInput("!")
            runOnIdle { assertEquals(text + "!", state.value.content) }
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, 0, true).let { } }
            waitForIdle()
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -first.size.height.toFloat()).let { } }
            assertEquals(text.length + 1, displayedEditorText().length)
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(start + 10, 4, false).let { } }
            field.performTextInput("X")
            runOnIdle { assertEquals(text.replaceRange(4, start + 10, "X") + "!", state.value.content) }
        }

    @Test
    fun fullGeometryAndDeferredEditsAgreeOnTabsEmojiAndWindowsLineOffsets() =
        runComposeUiTest {
            val text = "a\tλéя\r\n".repeat(10_999) + "東京🧭\r\n" + "a\tλéя\r\n".repeat(1_000)
            val index = EditorLineIndex(text)
            val state = mutableStateOf(EditorState(content = text))
            setContent {
                JetaProgTheme {
                    CodeEditor(state = state.value, onContentChange = { state.value = state.value.copy(content = it) })
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val layout = editorLayout()
            assertEquals(text, layout.layoutInput.text.text)
            assertEquals(index.lineCount, layout.lineCount)
            val cell = layout.getCursorRect(1).left
            for (column in 2..5) {
                assertEquals(column * cell, layout.getCursorRect(column).left, absoluteTolerance = 0.1f)
            }
            for (row in listOf(255, 511, 10_999)) {
                val end = index.end(row)
                assertEquals(end, layout.getLineEnd(row, visibleEnd = true))
                assertEquals(end + 2, layout.getLineStart(row + 1))
                field.performSemanticsAction(SemanticsActions.SetSelection) { it(end, end, true).let { } }
                field.performKeyInput { pressKey(Key.DirectionRight) }
                assertEquals(
                    TextRange(end + 2),
                    field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
                )
            }
            val emoji = text.indexOf("🧭")
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(emoji, emoji, true).let { } }
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionRight) } }
            assertEquals(
                TextRange(emoji, emoji + 2),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            field.performTextInput("λ")
            runOnIdle { assertEquals(text.replace("🧭", "λ"), state.value.content) }
        }

    @Test
    fun compactParagraphsPreserveRowGeometryAtFractionalAndRetinaScales() =
        runComposeUiTest {
            val text =
                (0 until 12_000).joinToString("\r\n", postfix = "\r\n") { row ->
                    when (row) {
                        500 -> "short 東京"
                        5000 -> "x".repeat(80) + " 東京"
                        9000 -> "another 東京"
                        else -> "val café\t= 42"
                    }
                }
            val index = EditorLineIndex(text)
            val rows = requiredEditorRows(4000..4063, 10_999, 3000)
            val scales = listOf(1f, 1.25f, 2f)
            val layouts = mutableMapOf<Float, Pair<EditorViewport, TextLayoutResult>>()
            val references = mutableMapOf<Float, TextLayoutResult>()
            // Compare row heights against an independent full layout. A single raw 12,000-line
            // CRLF paragraph stalls Skia on Windows, so verify LF parity on a smaller sample.
            val referenceText = AnnotatedString(text.replace("\r\n", "\n"))
            val sample = AnnotatedString(text.substring(0, index.start(512)))
            val widest = 5000
            val wideText = AnnotatedString(text.substring(index.start(widest), index.end(widest)))
            val isolated = mutableMapOf<Float, TextLayoutResult>()
            setContent {
                JetaProgTheme {
                    for (scale in scales) {
                        CompositionLocalProvider(LocalDensity provides Density(scale)) {
                            val style = editorTextStyle()
                            val paragraphs = assertNotNull(editorParagraphs(index, rows, style.lineHeight))
                            val layout =
                                rememberTextMeasurer().measure(
                                    paragraphs.highlight(emptyList()),
                                    style,
                                    softWrap = false,
                                )
                            val measurer = rememberTextMeasurer()
                            // Raw CRLF can add width beyond the last glyph.
                            isolated[scale] = measurer.measure(wideText, style, softWrap = false)
                            val reference = measurer.measure(referenceText, style, softWrap = false)
                            val windows = measurer.measure(sample, style, softWrap = false)
                            assertEquals(reference.getLineTop(512), windows.getLineTop(512))
                            references[scale] = reference
                            layouts[scale] = assertNotNull(paragraphs.viewport) to layout
                        }
                    }
                }
            }
            runOnIdle {
                for ((scale, height) in scales.zip(listOf(21, 26, 42))) {
                    val (viewport, layout) = layouts.getValue(scale)
                    val reference = references.getValue(scale)
                    val line = isolated.getValue(scale)
                    val end = viewport.originalToTransformed(index.end(widest))
                    assertEquals(line.size.width, layout.size.width)
                    assertEquals(line.getCursorRect(wideText.length).left, layout.getCursorRect(end).left)
                    val right = Offset(layout.size.width + 10f, (widest + 0.5f) * height)
                    assertEquals(index.end(widest), viewport.transformedToOriginal(layout.getOffsetForPosition(right)))
                    assertEquals(reference.size.height, layout.size.height)
                    assertTrue(layout.lineCount < 1000)
                    assertEquals(viewport.displayLineCount, layout.lineCount)
                    assertEquals(index.lineCount * height, layout.size.height)
                    for (row in listOf(0, 31, 63, 3000, 4000, 4063, 5000, 10_999, 12_000)) {
                        val start = viewport.originalToTransformed(index.start(row))
                        val visual = layout.getLineForOffset(start)
                        assertEquals(
                            reference.getLineTop(row),
                            layout.getLineTop(visual),
                            absoluteTolerance = 0.5f,
                            message = "row $row at $scale",
                        )
                        assertEquals(
                            reference.getLineBottom(row),
                            layout.getLineBottom(visual),
                            absoluteTolerance = 0.5f,
                            message = "row $row at $scale",
                        )
                        val point = Offset(0f, (row + 0.5f) * height)
                        assertEquals(
                            index.start(row),
                            viewport.transformedToOriginal(layout.getOffsetForPosition(point)),
                        )
                    }
                }
            }
        }

    @Test
    fun pageKeysKeepTheColumnAcrossDistantWindows() =
        runComposeUiTest {
            val line = "val target = 42\r\n"
            val text = line.repeat(12_000)
            setContent { JetaProgTheme { CodeEditor(state = EditorState(content = text), onContentChange = {}) } }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val first = 8999 * line.length + 8
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(first, first, true).let { } }
            var previous = first
            for (key in listOf(Key.PageDown, Key.PageDown, Key.PageUp, Key.PageUp)) {
                field.performKeyInput { pressKey(key) }
                val next = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
                assertTrue(next.collapsed)
                assertEquals(first % line.length, next.end % line.length)
                assertTrue(if (key == Key.PageDown) next.end > previous else next.end < previous)
                previous = next.end
            }
            assertEquals(first, previous)
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.PageUp) } }
            val range = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            assertEquals(first, range.start)
            assertTrue(range.end < first)
            assertEquals(first % line.length, range.end % line.length)
        }

    @Test
    fun deepArrowKeysRetainThePreferredColumnAcrossShortAndEmptyRows() =
        runComposeUiTest {
            val prefix = "val target = 42\n".repeat(10_999)
            val text = prefix + "abcdefghijk\nab\n\nabcdefghijk\n" + "val target = 42\n".repeat(1_000)
            val state = mutableStateOf(EditorState(content = text))
            setContent {
                JetaProgTheme {
                    CodeEditor(state = state.value, onContentChange = { state.value = state.value.copy(content = it) })
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val first = prefix.length + 8
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(first, first, true).let { } }

            fun selection() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            for (relative in listOf(14, 15, 24)) {
                field.performKeyInput { pressKey(Key.DirectionDown) }
                assertEquals(TextRange(prefix.length + relative), selection())
            }
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { repeat(3) { pressKey(Key.DirectionUp) } } }
            assertEquals(TextRange(prefix.length + 24, first), selection())
            field.performTextInput("!")
            runOnIdle { assertEquals(text.replaceRange(first, prefix.length + 24, "!"), state.value.content) }
        }

    @Test
    fun wordNavigationAtDocumentEndStaysInTheSourceBuffer() =
        runComposeUiTest {
            val text = "val target = 42\n".repeat(12_000)
            setContent { JetaProgTheme { CodeEditor(state = EditorState(content = text), onContentChange = {}) } }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(text.length, text.length, true).let { } }
            field.performKeyInput {
                withKeyDown(if (DefaultKeymap.isMac) Key.AltLeft else Key.CtrlLeft) { pressKey(Key.DirectionRight) }
            }
            assertEquals(
                TextRange(text.length),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
        }

    @Test
    fun localEditsKeepTheirCaretAndExternalReplacementsAdoptTheRequestedSelection() =
        runComposeUiTest {
            val state =
                mutableStateOf(
                    EditorState(activeDocumentUri = DocumentUri.file("/w/input.kt"), content = "ab"),
                )
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state = state.value,
                        onContentChange = { state.value = state.value.copy(content = it) },
                    )
                }
            }

            val field = onNode(hasSetTextAction())
            field.performTextInput("1")
            field.performTextInput("2")
            assertEquals("12ab", displayedEditorText().text)
            runOnIdle {
                state.value =
                    state.value.copy(
                        content = "xy",
                        cursor = Cursor(position = TextPosition(0, 1), anchor = TextPosition(0, 2)),
                    )
            }
            assertEquals("xy", displayedEditorText().text)
            field.performTextInput("3")
            assertEquals("x3", displayedEditorText().text)
        }

    @Test
    fun aDelayedModelEchoCannotUndoNewerTyping() =
        runComposeUiTest {
            val model = mutableStateOf(EditorState(content = "title"))
            val updates = mutableListOf<String>()
            setContent {
                JetaProgTheme {
                    CodeEditor(state = model.value, onContentChange = { updates.add(it) })
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performTextInput("a")
            field.performTextInput("b")
            field.performTextInput("c")
            assertEquals("abctitle", displayedEditorText().text)
            // The state flow can skip one of the emitted states and still trail the field.
            runOnIdle { model.value = model.value.copy(content = updates[1], documentVersion = 3) }
            assertEquals("abctitle", displayedEditorText().text)
            field.performTextInput("d")
            assertEquals("abcdtitle", updates.last())
            runOnIdle { model.value = model.value.copy(content = updates.last(), documentVersion = 5) }
            assertEquals(TextRange(4), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.performTextInput("e")
            field.performTextInput("f")
            // If undo overtakes a model echo, it can reuse an earlier String object.
            runOnIdle { model.value = model.value.copy(content = updates[4], documentVersion = 8) }
            assertEquals("abcdetitle", displayedEditorText().text)
        }

    @Test
    fun rapidTabChangesRestoreTheLastDocumentsTextStyleAndSelection() =
        runComposeUiTest {
            val large =
                EditorState(activeDocumentUri = DocumentUri.file("/w/large.txt"), content = "line\n".repeat(2400))
            val plain = EditorState(activeDocumentUri = DocumentUri.file("/w/plain.txt"), content = "val target = 42")
            val kotlin =
                plain.copy(
                    activeDocumentUri = DocumentUri.file("/w/code.kt"),
                    tokens = TokenList(listOf(keyword)),
                    cursor = Cursor(position = TextPosition(0, 4), anchor = TextPosition(0, 10)),
                )
            val state = mutableStateOf(large)
            var edited = ""
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CodeEditor(state = state.value, onContentChange = { edited = it })
                }
            }
            assertEquals(large.content, displayedEditorText().text)
            runOnIdle { state.value = plain }
            assertTrue(displayedEditorText().spanStyles.isEmpty())
            runOnIdle {
                repeat(20) {
                    state.value = large
                    state.value = plain
                }
                state.value = kotlin
            }
            val displayed = displayedEditorText()
            assertEquals(kotlin.content, displayed.text)
            assertEquals(DarkSyntaxTheme.styleFor(TokenType.KEYWORD).toSpanStyle(), displayed.spanStyles.single().item)
            onNode(hasSetTextAction()).performTextInput("answer")
            runOnIdle { assertEquals("val answer = 42", edited) }
        }

    @Test
    fun staleAndOverlappingTokensCannotDuplicateOrTruncateTheBuffer() =
        runComposeUiTest {
            val tokens =
                TokenList(
                    listOf(
                        keyword,
                        Token(TokenType.STRING, 2, 4),
                        Token(TokenType.NUMBER, 8, 8),
                        Token(TokenType.STRING, 20, 1),
                    ),
                )
            val state = EditorState(content = "val x = 1", tokens = tokens)
            setContent { JetaProgTheme { CodeEditor(state = state, onContentChange = {}) } }

            val displayed = displayedEditorText()
            assertEquals(state.content, displayed.text)
            assertEquals(listOf(0 to 3, 2 to 6, 8 to 9), displayed.spanStyles.map { it.start to it.end })
        }

    @Test
    fun wrappedGapsMatchTheFullLayoutAcrossScalesAndSectionBoundaries() =
        runComposeUiTest {
            val text =
                (0 until 2600).joinToString("\r\n", postfix = "\r\n") { row ->
                    if (row % 64 == 63) "" else "café\t東京 🧭 " + "words to wrap ".repeat(row % 7)
                }
            val index = EditorLineIndex(text)
            val required = requiredEditorRows(1990..2040, 2048, 320)
            setContent {
                JetaProgTheme {
                    for (scale in listOf(1f, 1.25f, 2f)) {
                        val density = Density(scale)
                        CompositionLocalProvider(LocalDensity provides density) {
                            val style = editorTextStyle()
                            val height = with(density) { style.lineHeight.roundToPx().toSp() }
                            val measurer = rememberTextMeasurer()
                            val bounds = Constraints(maxWidth = (320 * scale).toInt())

                            fun layout(paragraphs: EditorParagraphs) =
                                measurer.measure(paragraphs.highlight(emptyList()), style, constraints = bounds)
                            val full = layout(assertNotNull(editorParagraphs(index, measureWrap = true)))
                            assertTrue(full.layoutInput.text.paragraphStyles.size > 1)
                            val rows = WrappedRows.measure(index, full)
                            val paragraphs = assertNotNull(editorParagraphs(index, required, height, wraps = rows))
                            val viewport = assertNotNull(paragraphs.viewport)
                            val compact = layout(paragraphs)
                            assertTrue(compact.lineCount < full.lineCount / 2)
                            assertEquals(full.size.height, compact.size.height, "height at $scale")
                            for (line in listOf(0, 319, 320, 1990, 2019, 2047, 2048, 2600)) {
                                val offset = index.start(line)
                                val display = viewport.originalToTransformed(offset)
                                assertEquals(offset, viewport.transformedToOriginal(display))
                                assertEquals(
                                    full.getCursorRect(offset).top,
                                    compact.getCursorRect(display).top,
                                    absoluteTolerance = 0.5f,
                                    message = "line $line at $scale",
                                )
                            }
                        }
                    }
                }
            }
        }

    @Test
    fun wrappedPagesKeepBothSelectionEndsReachableWithoutLayingOutFullSourcePages() =
        runComposeUiTest {
            val text = ("a long wrapped line ".repeat(10) + "end\r\n").repeat(2500)
            val index = EditorLineIndex(text)
            val screen = 29
            val syntax = 1100..1120
            val caret = 2010
            val anchor = 318
            setContent {
                JetaProgTheme {
                    val style = editorTextStyle()
                    val height = with(LocalDensity.current) { style.lineHeight.roundToPx().toSp() }
                    val measurer = rememberTextMeasurer()
                    val bounds = Constraints(maxWidth = 320)

                    fun layout(paragraphs: EditorParagraphs) =
                        measurer.measure(paragraphs.highlight(emptyList()), style, constraints = bounds)
                    val full = layout(assertNotNull(editorParagraphs(index, measureWrap = true)))
                    val rows = WrappedRows.measure(index, full)
                    val required = requiredEditorRows(syntax, caret, anchor, screen, rows)
                    val paragraphs = assertNotNull(editorParagraphs(index, required, height, wraps = rows))
                    val viewport = assertNotNull(paragraphs.viewport)
                    val compact = layout(paragraphs)
                    assertEquals(full.size.height, compact.size.height)
                    assertTrue(viewport.length < index.start(4 * screen))
                    for (line in listOf(caret, anchor)) {
                        val first = rows.row(index.start(line)) - screen
                        val last = rows.row(index.end(line)) + screen
                        for (row in first..last) {
                            val offset = rows.start(row)
                            val display = viewport.originalToTransformed(offset)
                            assertEquals(offset, viewport.transformedToOriginal(display))
                            assertEquals(full.getCursorRect(offset).top, compact.getCursorRect(display).top, 0.5f)
                        }
                    }
                }
            }
        }

    @Test
    fun wrappedRowsPreserveDeepSelectionsThroughTypingAndResizing() =
        runComposeUiTest {
            val text =
                (1..3000).joinToString("\r\n", postfix = "\r\n") { line ->
                    "val message$line = \"" + "the quick brown fox jumps over the lazy dog ".repeat(5) + "again\""
                }
            val first = EditorLineIndex(text).start(2399) + 130
            val state =
                mutableStateOf(
                    EditorState(
                        content = text,
                        cursor = Cursor(TextPosition(2399, 130)),
                        caretSyncVersion = 1L,
                        caretSyncScroll = CaretScroll.Center,
                        tokens = KotlinLexer().tokenize(text),
                    ),
                )
            var requested: TextPosition? = null
            val width = mutableStateOf(1f)
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    CodeEditor(
                        state = state.value,
                        modifier = Modifier.fillMaxWidth(width.value),
                        onGoToDefinition = { requested = it },
                        settings = EditorSettings(wordWrap = true),
                        onContentChange = { state.value = state.value.copy(content = it) },
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val axis = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val full = editorLayout()
            val height = axis.maxValue()

            fun selection() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            assertEquals(TextRange(first), selection())
            val visibleHeight = field.fetchSemanticsNode().boundsInWindow.height
            assertTrue(full.getCursorRect(first).top - axis.value() in 0f..visibleHeight)
            onNodeWithText("2400").assertIsDisplayed()
            onNodeWithText("2401").assertIsDisplayed()
            val hit = full.getBoundingBox(first).center - Offset(0f, axis.value())
            field.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    field.performMouseInput { click(hit) }
                }
            }
            runOnIdle { assertEquals(TextPosition(2399, 130), requested) }
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionDown) } }
            val range = selection()
            assertEquals(first, range.start)
            assertEquals(full.getLineForOffset(first) + 1, full.getLineForOffset(range.end))
            for (theme in listOf("dark", "light")) {
                runOnIdle { dark.value = theme == "dark" }
                assertEquals(range, selection())
                onRoot().saveUiArtifacts("wrap-$theme")
            }
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionUp) } }
            assertEquals(TextRange(first), selection())
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.PageDown) } }
            val page = selection()
            assertEquals(first, page.start)
            assertTrue(full.getCursorRect(page.end).top - axis.value() in 0f..visibleHeight)
            assertTrue(full.getLineForOffset(page.end) > full.getLineForOffset(first) + 1)
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.PageUp) } }
            assertEquals(TextRange(first), selection())
            val extra = "extra words ".repeat(24)
            field.performTextInput(extra)
            runOnIdle {
                assertTrue(text.replaceRange(first, first, extra) == state.value.content)
                assertTrue(axis.maxValue() > height)
            }
            field.performSemanticsAction(SemanticsActions.SetSelection) {
                it(first, first + extra.length, true).let { }
            }
            field.performTextInput("x")
            runOnIdle {
                assertTrue(text.replaceRange(first, first, "x") == state.value.content)
                assertEquals(height, axis.maxValue())
                width.value = 0.65f
            }
            mainClock.advanceTimeBy(500)
            val narrow = editorLayout()
            assertTrue(narrow.lineCount > full.lineCount)
            val expectedHeight = height + narrow.size.height - full.size.height
            waitUntil(timeoutMillis = 5000) { axis.maxValue() == expectedHeight }
            assertEquals(TextRange(first + 1), selection())
            onNodeWithText("2400").assertIsDisplayed()
            // A width change followed by input must invalidate the pending measurement.
            runOnIdle { width.value = 0.8f }
            waitForIdle()
            field.performTextInput("ab")
            runOnIdle { width.value = 0.55f }
            mainClock.advanceTimeBy(500)
            val finalLayout = editorLayout()
            val finalHeight = height + finalLayout.size.height - full.size.height
            waitUntil(timeoutMillis = 5000) { axis.maxValue() == finalHeight }
            assertEquals(TextRange(first + 3), selection())
            assertTrue(finalLayout.getCursorRect(first + 3).top - axis.value() in 0f..visibleHeight)
            val paste = "\r\nnext line\r\n"
            field.performTextInput(paste)
            val after = first + 3 + paste.length
            assertEquals(TextRange(after), selection())
            runOnIdle { assertTrue(state.value.content == text.replaceRange(first, first, "xab$paste")) }
            assertTrue(editorLayout().getCursorRect(after).top - axis.value() in 0f..visibleHeight)
        }

    @Test
    fun resizingKeepsTheSelectionInViewAndRespectsManualScrolling() =
        runComposeUiTest {
            val text =
                (1..2500).joinToString("\r\n") { line ->
                    "val title$line = \"" + "editor window width ".repeat(10) + "\""
                }
            val index = EditorLineIndex(text)
            val caret = index.start(1999) + 77
            val file =
                EditorState(
                    content = text,
                    cursor = Cursor(TextPosition(1999, 77)),
                    caretSyncVersion = 1L,
                    caretSyncScroll = CaretScroll.Center,
                    tokens = KotlinLexer().tokenize(text),
                )
            val width = mutableStateOf(1f)
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state = file,
                        settings = EditorSettings(wordWrap = true),
                        modifier = Modifier.fillMaxWidth(width.value),
                        onContentChange = {},
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            val axis = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val original = editorLayout()
            val y = original.getCursorRect(caret).top - axis.value()
            val range = TextRange(caret - 30, caret)
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(range.start, range.end, true).let { } }
            onRoot().saveUiArtifacts("resize-wide")
            val fullHeight = axis.maxValue()
            for (size in listOf(0.9f, 0.8f, 0.7f, 0.6f)) {
                runOnIdle { width.value = size }
                onNodeWithText("2000").assertIsDisplayed()
                assertEquals(range, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            }
            mainClock.advanceTimeBy(500)
            val narrow = editorLayout()
            val expected = fullHeight + narrow.size.height - original.size.height
            waitUntil(timeoutMillis = 5000) { axis.maxValue() == expected }
            assertEquals(y, narrow.getCursorRect(caret).top - axis.value(), absoluteTolerance = 1f)
            onNodeWithText("2000").assertIsDisplayed()
            onRoot().saveUiArtifacts("resize-narrow")

            // A user reading another page should stay there even while the caret has focus.
            val away = index.start(1249)
            val target = narrow.getCursorRect(away).top
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, target - axis.value()).let { } }
            mainClock.advanceTimeBy(1000)
            onNodeWithText("1250").assertIsDisplayed()
            runOnIdle { width.value = 1f }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            waitUntil(timeoutMillis = 5000) { axis.maxValue() == fullHeight }
            onNodeWithText("1250").assertIsDisplayed()
            assertEquals(range, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            assertTrue(field.fetchSemanticsNode().config[SemanticsProperties.Focused])
        }

    @Test
    fun wrappingAndBareReturnsKeepStylesOutsideTheEstimatedViewport() =
        runComposeUiTest {
            val text = "val a = 1\n".repeat(500)
            val last = keyword.copy(start = text.lastIndexOf("val"))
            val wrap = mutableStateOf(true)
            val editor = mutableStateOf(EditorState(content = text, tokens = TokenList(listOf(last))))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CodeEditor(
                        state = editor.value,
                        settings = EditorSettings(wordWrap = wrap.value),
                        onContentChange = {},
                    )
                }
            }
            assertEquals(last.start, displayedEditorText().spanStyles.single().start)
            runOnIdle {
                wrap.value = false
                editor.value = editor.value.copy(content = text.replace('\n', '\r'))
            }
            assertEquals(last.start, displayedEditorText().spanStyles.single().start)
        }

    @Test
    fun showingWhitespacePreservesSourceAndCaretOffsets() =
        runComposeUiTest {
            val state = EditorState(content = "val x\t= 1", cursor = Cursor(TextPosition(0, 6)))
            var edited = ""
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state = state,
                        settings = EditorSettings.DEFAULT.copy(showWhitespace = true),
                        onContentChange = { edited = it },
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            assertEquals(state.content, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            assertEquals("val·x→=·1", displayedEditorText().text)
            field.performTextInput("a")
            runOnIdle { assertEquals("val x\ta= 1", edited) }
        }

    @Test
    fun togglingMarkersAfterAJumpPreservesSourceScrollAndSelection() =
        runComposeUiTest {
            val text =
                (1..12_000).joinToString("\r\n") { line ->
                    when (line % 5) {
                        4 -> "fun format$line(name: String): String {"
                        0 -> if (line == 9000) "\tval label = \"café 東京 🧭\"  " else "\tval label = \"item $line\""
                        1 -> "\treturn label + name"
                        2 -> "}"
                        else -> ""
                    }
                }
            val start = EditorLineIndex(text).start(8999)
            val state =
                EditorState(
                    content = text,
                    cursor = Cursor(TextPosition(8999, 5)),
                    caretSyncVersion = 1L,
                    caretSyncScroll = CaretScroll.Center,
                    tokens = KotlinLexer().tokenize(text),
                )
            val settings = mutableStateOf(EditorSettings.DEFAULT)
            val dark = mutableStateOf(true)
            var edited = ""
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    CodeEditor(state = state, settings = settings.value, onContentChange = { edited = it })
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(start + 5, start + 10, true).let { } }
            val selection = TextRange(start + 5, start + 10)
            val axis = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val top = axis.value()
            assertTrue(top > 0f)
            for (theme in listOf("dark", "light")) {
                runOnIdle { dark.value = theme == "dark" }
                for (show in listOf(false, true)) {
                    runOnIdle { settings.value = settings.value.copy(showWhitespace = show) }
                    val config = field.fetchSemanticsNode().config
                    assertEquals(text, config[SemanticsProperties.EditableText].text)
                    assertEquals(selection, config[SemanticsProperties.TextSelectionRange])
                    assertTrue(config[SemanticsProperties.Focused])
                    assertEquals(top, axis.value())
                    val mode = if (show) "visible" else "hidden"
                    onRoot().saveUiArtifacts("whitespace-$theme-$mode")
                }
            }
            assertEquals("→val·label", displayedEditorText().text.substring(start, start + 10))
            field.performTextInput("title")
            runOnIdle { assertEquals(text.replaceRange(selection.start, selection.end, "title"), edited) }
        }

    @Test
    fun firstEditNearTheEndOfAVeryLongLinePreservesTheFollowingLines() =
        runComposeUiTest {
            val prefix = "x".repeat(47_999)
            val suffix = "x" + "\nshort".repeat(1_800)
            val state = EditorState(content = prefix + suffix, cursor = Cursor(TextPosition(0, prefix.length)))
            var edited = ""
            setContent { JetaProgTheme { CodeEditor(state = state, onContentChange = { edited = it }) } }

            onNode(hasSetTextAction()).performTextInput("a")
            runOnIdle { assertEquals(prefix + "a" + suffix, edited) }
        }
}
