package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.navigation.UsageHighlight
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Highlight Usages in File had a shortcut, but the editor painted nothing and F3 / Shift+F3
 * did not move the caret. The usages are washed like find matches and each step selects its
 * usage, placed as F3 places it in IntelliJ IDEA: a target on screen before the third line, in
 * the direction of the step, stays where it is.
 */
@OptIn(ExperimentalTestApi::class)
class CodeEditorUsageHighlightsUiTest {
    private val file = "/w/A.kt"
    private val content = (1..300).joinToString(separator = "\n") { "line $it" }

    /** Lines are 21sp tall; density 1 in the headless test makes that 21px, below 4px padding. */
    private fun yForLine(line: Int): Float = 4f + (line * 21f) + 10f

    /** Scroll offset that leaves a third of the 300px viewport above [line]. */
    private fun offsetForJumpTo(line: Int): Float = (line * 21 - 100).coerceAtLeast(0).toFloat()

    private fun SemanticsNodeInteraction.scrollOffset(): Float =
        fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** Offset of the first character of (0-based) [line]. */
    private fun offsetOf(line: Int): Int = content.lines().take(line).sumOf { it.length + 1 }

    /** "line", the word every line of the test document starts with. */
    private fun usage(line: Int): UsageHighlight =
        UsageHighlight(
            startLine = line,
            startColumn = 0,
            endLine = line,
            endColumn = 4,
            kind = UsageKind.READ,
        )

    private fun rangeOf(line: Int): TextRange = TextRange(TextPosition(line, 0), TextPosition(line, 4))

    private fun highlighted(
        ranges: List<UsageHighlight>,
        currentIndex: Int,
        stepVersion: Int,
        path: String = file,
    ) = EditorUsageHighlights(
        filePath = path,
        ranges = ranges,
        currentIndex = currentIndex,
        stepVersion = stepVersion,
        onCleared = {},
    )

    private fun editorState(): MutableState<EditorState> =
        mutableStateOf(EditorState(activeDocumentUri = DocumentUri.file(file), content = content))

    /**
     * Shows the editor over the two states its view models own, the editor's and the
     * navigation one's highlighted usages, which a test then plays by hand.
     */
    private fun ComposeUiTest.showEditor(
        state: MutableState<EditorState>,
        usageHighlights: MutableState<EditorUsageHighlights?>,
        onIntent: (EditorIntent) -> Unit = {},
        onCleared: () -> Unit = {},
    ) {
        setContent {
            JetaProgTheme(darkTheme = true) {
                Box(Modifier.size(400.dp, 300.dp)) {
                    CodeEditor(
                        state = state.value,
                        onContentChange = {},
                        onIntent = onIntent,
                        usageHighlights = usageHighlights.value?.copy(onCleared = onCleared),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    /** The editor view model's share of a step: it records the selection and asks the field to follow. */
    private fun MutableState<EditorState>.selectLikeViewModel(intent: EditorIntent) {
        val select = intent as EditorIntent.Select
        value =
            value.copy(
                cursor = Cursor(position = select.range.end, anchor = select.range.start),
                caretSyncVersion = value.caretSyncVersion + 1,
                caretSyncScroll = select.scroll,
            )
    }

    /** Ranges of the painted text that carry the usage wash. */
    private fun ComposeUiTest.washedRanges(): List<Pair<Int, Int>> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { it.config[SemanticsProperties.Text] }
            .maxBy { it.text.length }
            .spanStyles
            .filter { it.item.background == IntelliJColors.accentMuted }
            .map { it.start to it.end }

    @Test
    fun usagesArePaintedIntoTheDocument() =
        runComposeUiTest {
            val state = editorState()
            val usageHighlights = mutableStateOf<EditorUsageHighlights?>(null)
            showEditor(state, usageHighlights)

            // Highlight Usages in File arrives while the editor is already showing the file.
            runOnIdle {
                usageHighlights.value = highlighted(listOf(usage(2), usage(5)), currentIndex = -1, stepVersion = 0)
            }
            waitForIdle()

            assertEquals(
                listOf(offsetOf(2) to offsetOf(2) + 4, offsetOf(5) to offsetOf(5) + 4),
                washedRanges(),
            )
        }

    @Test
    fun aStepSelectsItsUsageAndIsPlacedInTheDirectionItTakes() =
        runComposeUiTest {
            val state = editorState()
            val usageHighlights =
                mutableStateOf<EditorUsageHighlights?>(
                    highlighted(listOf(usage(2), usage(200), usage(205)), currentIndex = 0, stepVersion = 1),
                )
            val selected = mutableListOf<TextRange>()
            val directions = mutableListOf<CaretScroll>()
            showEditor(
                state,
                usageHighlights,
                onIntent = { intent ->
                    (intent as? EditorIntent.Select)?.let { selection ->
                        selected += selection.range
                        directions += selection.scroll
                        state.selectLikeViewModel(intent)
                    }
                },
            )
            val field = onNode(hasSetTextAction())
            waitForIdle()

            // The first usage is on screen, above the third line: the viewport stays at the top.
            assertEquals(listOf(rangeOf(2)), selected)
            assertEquals(listOf(CaretScroll.Forward), directions)
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)

            fun stepTo(index: Int) {
                runOnIdle {
                    usageHighlights.value =
                        usageHighlights.value?.copy(currentIndex = index, stepVersion = index + 2)
                }
                waitForIdle()
            }

            // Line 200 is far below: it is placed a third of the way down, like a jump.
            stepTo(1)
            assertEquals(listOf(rangeOf(2), rangeOf(200)), selected)
            assertEquals(offsetForJumpTo(200), field.scrollOffset(), absoluteTolerance = 0.5f)

            // Line 205 is on screen at that position, but below the third line. As F3 in IntelliJ
            // IDEA, a step down brings its target up to that line instead of leaving it low.
            stepTo(2)
            assertEquals(listOf(rangeOf(2), rangeOf(200), rangeOf(205)), selected)
            assertEquals(offsetForJumpTo(205), field.scrollOffset(), absoluteTolerance = 0.5f)

            // Back to the first one, far above: a third down from the top of the document, as a
            // step up since the target lies behind the caret.
            stepTo(0)
            assertEquals(4, selected.size)
            assertEquals(listOf(CaretScroll.Forward, CaretScroll.Forward, CaretScroll.Backward), directions.drop(1))
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun aStepUpLeavesAUsageOnScreenBelowTheThirdLineWhereItIs() =
        runComposeUiTest {
            val state = editorState()
            val usageHighlights = mutableStateOf<EditorUsageHighlights?>(null)
            val directions = mutableListOf<CaretScroll>()
            showEditor(
                state,
                usageHighlights,
                onIntent = { intent ->
                    (intent as? EditorIntent.Select)?.let { directions += it.scroll }
                    state.selectLikeViewModel(intent)
                },
            )
            val field = onNode(hasSetTextAction())
            waitForIdle()

            // The caret was clicked onto line 13. Shift+F3 goes back to the usage on line 10,
            // which is on screen below the third line: the viewport stays.
            runOnIdle { state.value = state.value.copy(cursor = Cursor(TextPosition(13, 0))) }
            runOnIdle { usageHighlights.value = highlighted(listOf(usage(10)), currentIndex = 0, stepVersion = 1) }
            waitForIdle()

            assertEquals(listOf(CaretScroll.Backward), directions)
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun aStepOntoTheSameUsageSelectsItOnceMore() =
        runComposeUiTest {
            val state = editorState()
            val usageHighlights = mutableStateOf<EditorUsageHighlights?>(null)
            val selected = mutableListOf<TextRange>()
            showEditor(
                state,
                usageHighlights,
                onIntent = { intent -> (intent as? EditorIntent.Select)?.let { selected += it.range } },
            )
            runOnIdle { usageHighlights.value = highlighted(listOf(usage(2)), currentIndex = 0, stepVersion = 1) }
            waitForIdle()
            assertEquals(listOf(rangeOf(2)), selected)

            // The caret was moved away by a click; F3 brings it back although the index is the same.
            runOnIdle { usageHighlights.value = usageHighlights.value?.copy(stepVersion = 2) }
            waitForIdle()

            assertEquals(listOf(rangeOf(2), rangeOf(2)), selected)
        }

    @Test
    fun escapeDropsTheUsages() =
        runComposeUiTest {
            val state = editorState()
            val usageHighlights = mutableStateOf<EditorUsageHighlights?>(null)
            var cleared = 0
            showEditor(state, usageHighlights, onCleared = { cleared += 1 })
            runOnIdle { usageHighlights.value = highlighted(listOf(usage(2)), currentIndex = -1, stepVersion = 0) }
            val field = onNode(hasSetTextAction())

            // The shortcut needs the field focused, as it does for the user.
            field.performMouseInput { click(Offset(right - 40f, yForLine(line = 3))) }
            field.performKeyInput { pressKey(Key.Escape) }
            waitForIdle()

            assertEquals(1, cleared)
        }

    @Test
    fun anEditDropsTheUsages() =
        runComposeUiTest {
            val state = editorState()
            val usageHighlights = mutableStateOf<EditorUsageHighlights?>(null)
            var cleared = 0
            showEditor(state, usageHighlights, onCleared = { cleared += 1 })
            runOnIdle { usageHighlights.value = highlighted(listOf(usage(2)), currentIndex = -1, stepVersion = 0) }
            waitForIdle()
            assertEquals(0, cleared, "highlighting must not count as clearing")

            runOnIdle { state.value = state.value.copy(content = "$content\nmore") }
            waitForIdle()

            assertEquals(1, cleared)
        }

    @Test
    fun usagesOfAnotherFileAreNeitherPaintedNorSteppedTo() =
        runComposeUiTest {
            val state = editorState()
            val usageHighlights =
                mutableStateOf<EditorUsageHighlights?>(
                    highlighted(listOf(usage(2)), currentIndex = 0, stepVersion = 1, path = "/w/B.kt"),
                )
            val selected = mutableListOf<TextRange>()
            showEditor(
                state,
                usageHighlights,
                onIntent = { intent -> (intent as? EditorIntent.Select)?.let { selected += it.range } },
            )

            assertTrue(washedRanges().isEmpty())
            assertTrue(selected.isEmpty())
        }
}
