package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.editor.EditorLineIndex
import su.kidoz.jetaprog.app.ui.editor.FoldProjection
import su.kidoz.jetaprog.app.ui.editor.inlineDebugHints
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.dap.service.DebugOutput
import su.kidoz.jetaprog.dap.service.DotNetExceptionFilter
import java.awt.datatransfer.DataFlavor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DebuggerPanelUiTest {
    private val source = SourceLocation("/src/Worker.kt", 71)
    private val long = "Processing " + "event ".repeat(35) + "finished"
    private val paused =
        DebugUiState(
            status = DebugStatus.PAUSED,
            hasSession = true,
            threads = listOf(ThreadView(1, "main"), ThreadView(2, "worker")),
            selectedThreadId = 2,
            frames =
                listOf(
                    FrameView(1, "process", "Worker.kt:71", true, source),
                    FrameView(2, "readBatch", "Stream.kt:28", false, SourceLocation("/src/Stream.kt", 28)),
                    FrameView(3, "run", "App.kt:12", false),
                ),
            selectedFrameId = 1,
            stoppedAt = source,
            variables =
                listOf(
                    VarView(10, "batch", "Batch", 0, true, true, VarKind.OBJECT),
                    VarView(0, "size", "128", 1, false, false, VarKind.NUMBER),
                    VarView(0, "message", long, 1, false, false, VarKind.STRING),
                    VarView(11, "entries", "List", 1, true, false, VarKind.ARRAY),
                ),
            watches =
                listOf(
                    WatchView("count", "batch.size", "128", false),
                    WatchView("next", "queue.first()", "Queue is empty", true),
                ),
        )

    @Test
    fun debugConsoleShowsOutputAndOpensItsSourceInBothThemes() =
        runComposeUiTest {
            val output = DebugOutput("console", "Processed 42\n", source.path, source.line)
            val dark = mutableStateOf(true)
            val opened = mutableListOf<SourceLocation>()
            val state = DebugUiState(console = listOf(output))
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(680.dp, 200.dp)
                            .background(LocalIntelliJColors.current.toolWindowHeader)
                            .testTag("console"),
                    ) {
                        DebugBottomContent(state, {}, {}, {}, onOpenLocation = opened::add)
                    }
                }
            }
            onNodeWithContentDescription("Debug Console").performClick()
            onNodeWithTag("console").performMouseInput { moveTo(center) }
            onNodeWithText("Processed 42").assertIsDisplayed()
            onNodeWithTag("console").saveUiArtifacts("debug-console-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("console").saveUiArtifacts("debug-console-light")
            onNodeWithText("Worker.kt:71").performClick()
            runOnIdle { assertEquals(listOf(source), opened) }
            onNodeWithContentDescription("Show variables and watches").performClick()
            onNodeWithText("Processed 42").assertDoesNotExist()
        }

    @Test
    fun openQuickEvaluateUsesTheFocusedDotNetRowWithoutExecutingOrExpandingIt() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val local = paused.variables[0].copy(evaluateName = "batch")
            val missing = paused.variables[2].copy(evaluateName = " ")
            val root = local.copy(name = "order", evaluateName = null)
            val child = paused.variables[1].copy(evaluateName = "order.Items[0].size")
            val tree =
                WatchView(
                    "tree",
                    "order",
                    root.value,
                    false,
                    listOf(root, child),
                    evaluation = WatchEvaluation.COMPLETE,
                )
            val manual = WatchView("manual", "data.Next", "—", false, enabled = false)
            val state = mutableStateOf(paused.copy(variables = listOf(local, missing), watches = listOf(tree, manual)))
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("open-row"),
                    ) {
                        DebugBottomContent(state.value, commands::add, {}, {})
                    }
                }
            }
            val action = onNodeWithContentDescription("Open in Quick Evaluate", substring = true)
            action.assertDoesNotExist()
            state.value = state.value.copy(dotNetSession = true)
            onNodeWithTag("open-row").saveUiArtifacts("open-row-dark")
            onNodeWithContentDescription("Open in Quick Evaluate · batch", substring = true).performClick()
            onNodeWithText("size").requestFocus().performKeyInput {
                withKeyDown(Key.AltLeft) { pressKey(Key.F8) }
            }
            dark.value = false
            onNodeWithTag("open-row").saveUiArtifacts("open-row-light")
            onNodeWithContentDescription("Open in Quick Evaluate · data.Next", substring = true).performClick()
            onNodeWithContentDescription("Evaluate watch data.Next automatically").assertIsOff()
            onNodeWithText("order").requestFocus().performKeyInput {
                withKeyDown(Key.AltLeft) { pressKey(Key.F8) }
            }
            onNodeWithText("message").requestFocus().performKeyInput {
                withKeyDown(Key.AltLeft) { pressKey(Key.F8) }
            }
            assertEquals(
                listOf<DebugIntent>(
                    DebugIntent.OpenQuickEvaluate("batch"),
                    DebugIntent.OpenQuickEvaluate("order.Items[0].size"),
                    DebugIntent.OpenQuickEvaluate("data.Next"),
                    DebugIntent.OpenQuickEvaluate("order"),
                ),
                commands,
            )
            state.value = state.value.copy(pendingCommand = "Stepping…")
            action.assertDoesNotExist()
            state.value = state.value.copy(pendingCommand = null, selectedFrameId = null)
            action.assertDoesNotExist()
        }

    @Test
    fun openingAQuickEvaluateChildPrefillsTheSameDialogUntilExplicitEvaluation() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val root = VarView(8, "items", "{int[1]}", 0, true, true, VarKind.ARRAY)
            val item = VarView(0, "[0]", "42", 1, false, false, VarKind.NUMBER, evaluateName = "items[0]")
            val result = mutableStateOf(QuickEvaluation("items", result = root.value, variables = listOf(root, item)))
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.OpenQuickEvaluate) result.value = QuickEvaluation(intent.expression)
            }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(result.value, dispatch, emptySet()) { error("Unexpected navigation") }
                }
            }
            onNodeWithContentDescription("Open in Quick Evaluate", substring = true).performClick()
            val field = onNodeWithContentDescription("C# expression")
            field.assertIsFocused().assertTextEquals("items[0]")
            onNodeWithText("42").assertDoesNotExist()
            assertEquals(DebugIntent.OpenQuickEvaluate("items[0]"), commands.single())
            field.performTextReplacement("items[0] + 1")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.EvaluateExpression("items[0] + 1"), commands.last())
            assertEquals(2, commands.size)
        }

    @Test
    fun historyPreservesDraftOnEscapeAndRecallsWithoutEvaluating() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val history = listOf("count + 1", "data.Next", "missing")
            val dark = mutableStateOf(true)
            val result = mutableStateOf(QuickEvaluation("count + 1", result = "42"))
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.OpenQuickEvaluate) result.value = QuickEvaluation(intent.expression)
            }
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(result.value, dispatch, emptySet(), history) { error("Unexpected navigation") }
                }
            }
            val field = onNodeWithContentDescription("C# expression")
            val button = onNodeWithContentDescription("Expression history")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("Clear History")))
            val previous = onNodeWithText("data.Next")
            field.performTextReplacement("draft")
            field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            val search = onNodeWithContentDescription("Search history")
            onNodeWithText("count + 1").assertIsSelected()
            search.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            previous.assertIsSelected()
            popup.saveUiArtifacts("history-dark")
            search.performKeyInput { pressKey(Key.Escape) }
            field.assertIsFocused().assertTextEquals("draft")
            assertEquals(emptyList<DebugIntent>(), commands)
            field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            search.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            field.assertIsFocused().assertTextEquals("count + 1")
            assertEquals(DebugIntent.OpenQuickEvaluate("count + 1"), commands.single())
            dark.value = false
            button.performClick()
            popup.saveUiArtifacts("history-light")
            previous.performClick()
            field.assertIsFocused().assertTextEquals("data.Next")
            assertEquals(2, commands.size)
            assertEquals(DebugIntent.OpenQuickEvaluate("data.Next"), commands.last())
            field.performTextReplacement("data.Next + 1")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.EvaluateExpression("data.Next + 1"), commands.last())
        }

    @Test
    fun historySearchKeepsTheDraftAndFiltersInRecencyOrderWithoutRunningExpressions() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val history = listOf("counter", "data.Next + 1", "offset", "other.next + 2")
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(QuickEvaluation("draft"), commands::add, emptySet(), history) {
                        error("Unexpected navigation")
                    }
                }
            }
            val field = onNodeWithContentDescription("C# expression")
            val button = onNodeWithContentDescription("Expression history")
            val search = onNodeWithContentDescription("Search history")
            val first = onNodeWithText("data.Next + 1")
            val second = onNodeWithText("other.next + 2")
            button.performClick()
            search.assertIsFocused().performTextReplacement(".nExT +")
            onNodeWithText("counter").assertDoesNotExist()
            onNodeWithText("offset").assertDoesNotExist()
            onNodeWithText("Clear History").assertDoesNotExist()
            first.assertIsSelected()
            search.performKeyInput { pressKey(Key.DirectionDown) }
            second.assertIsSelected()
            onNode(isRoot() and hasAnyDescendant(hasText("other.next + 2"))).saveUiArtifacts("history-search-dark")
            search.assertIsFocused().performTextReplacement("no match")
            search.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("No matching expressions").assertIsDisplayed()
            onNodeWithText("Clear History").assertDoesNotExist()
            search.performKeyInput { pressKey(Key.Escape) }
            field.assertIsFocused().assertTextEquals("draft")
            assertEquals(emptyList<DebugIntent>(), commands)

            dark.value = false
            button.performClick()
            onNodeWithText("counter").assertIsSelected()
            search.performTextReplacement("NEXT")
            search.performKeyInput { pressKey(Key.DirectionDown) }
            second.assertIsSelected()
            search.performTextReplacement("next + 1")
            first.assertIsSelected()
            second.assertDoesNotExist()
            onNode(isRoot() and hasAnyDescendant(hasText("data.Next + 1"))).saveUiArtifacts("history-search-light")
            search.performKeyInput { pressKey(Key.NumPadEnter) }
            field.assertIsFocused().assertTextEquals("data.Next + 1")
            assertEquals(DebugIntent.OpenQuickEvaluate("data.Next + 1"), commands.single())
        }

    private fun SemanticsNodeInteraction.historyHighlights(): List<String> {
        val text = fetchSemanticsNode().config[SemanticsProperties.Text].single()
        return text.spanStyles.map { text.text.substring(it.start, it.end) }
    }

    @Test
    fun clearHistorySearchRestoresAllEntriesAndKeepsOptionsFocusAndDraft() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft", result = "42"),
                        commands::add,
                        emptySet(),
                        history = listOf("item.count", "item.Count"),
                        pins = listOf("other"),
                    ) { error("Unexpected navigation") }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val clear = onNodeWithContentDescription("Clear search")
            val case = onNodeWithContentDescription("Match case")
            val words = onNodeWithContentDescription("Whole words")
            val regex = onNodeWithContentDescription("Regular expression")

            fun awaitText(value: String) {
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
            }

            fun openFilteredPreview() {
                search.performTextReplacement("C.unt")
                awaitText("1 of 3 expressions")
                search.performKeyInput { pressKey(Key.F1) }
                onNodeWithContentDescription("Expression preview").assertTextEquals("item.Count")
            }

            fun clearByShortcut() {
                search.performKeyInput {
                    withKeyDown(Key.AltLeft) {
                        if (DefaultKeymap.isMac) withKeyDown(Key.MetaLeft) { pressKey(Key.X) } else pressKey(Key.X)
                    }
                }
            }

            fun assertCleared() {
                search.assertIsFocused()
                assertEquals("", search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                clear.assertDoesNotExist()
                onNodeWithText("of 3 expressions", substring = true).assertDoesNotExist()
                onNodeWithContentDescription("Expression preview").assertDoesNotExist()
                onNodeWithText("other").assertIsSelected()
                onNodeWithText("item.count").assertIsDisplayed()
                onNodeWithText("item.Count").assertIsDisplayed()
                case.assertIsOn()
                words.assertIsOn()
                regex.assertIsOn()
                assertTrue(commands.isEmpty())
            }

            onNodeWithContentDescription("Expression history").performClick()
            clear.assertDoesNotExist()
            case.performClick()
            words.performClick()
            regex.performClick()
            openFilteredPreview()
            clear.performMouseInput { click() }
            assertCleared()
            search.performKeyInput { pressKey(Key.F1) }
            clearByShortcut()
            onNodeWithContentDescription("Expression preview").assertTextEquals("other")
            openFilteredPreview()
            clearByShortcut()
            assertCleared()
            search.performTextReplacement("[")
            val error = "Invalid regular expression"
            awaitText(error)
            clearByShortcut()
            onNodeWithText(error).assertDoesNotExist()
            assertCleared()
            search.performTextReplacement("missing")
            awaitText("No matching expressions")
            clear.performClick()
            assertCleared()
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            onNodeWithText("42").assertIsDisplayed()
            assertTrue(commands.isEmpty())
        }

    @Test
    fun resetHistorySearchOptionsKeepsTheQueryAndMatchingPreviewWithoutEvaluating() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val item = "items.Count + Count + count2"
            setContent {
                JetaProgTheme(darkTheme = false) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft", result = "42"),
                        commands::add,
                        emptySet(),
                        history = listOf(item, "items[0]"),
                        pins = listOf("counter"),
                    ) { error("Unexpected navigation") }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val reset = onNodeWithContentDescription("Reset search options")
            val preview = onNodeWithContentDescription("Expression preview")
            val case = onNodeWithContentDescription("Match case")
            val words = onNodeWithContentDescription("Whole words")
            val regex = onNodeWithContentDescription("Regular expression")

            fun awaitText(value: String) {
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
            }

            fun assertDefaults() {
                search.assertIsFocused()
                reset.assertIsNotEnabled()
                case.assertIsOff()
                words.assertIsOff()
                regex.assertIsOff()
                assertTrue(commands.isEmpty())
            }

            onNodeWithContentDescription("Expression history").performClick()
            assertDefaults()
            words.performClick()
            reset.assertIsEnabled().performClick()
            assertDefaults()
            case.performClick()
            words.performClick()
            regex.performClick()
            search.performTextReplacement("Count")
            awaitText("1 of 3 expressions")
            search.performKeyInput { pressKey(Key.F1) }
            search.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2").assertIsDisplayed()
            reset.assertIsEnabled().performMouseInput { click() }
            assertDefaults()
            search.assertTextEquals("Count")
            onNodeWithText("2 of 3 expressions").assertIsDisplayed()
            onNodeWithText("counter").assertIsDisplayed()
            onNodeWithText("1 of 3").assertIsDisplayed()
            assertEquals(listOf("Count", "Count", "count"), preview.historyHighlights())
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText(item).assertIsSelected()

            regex.performClick()
            search.performTextReplacement("[")
            awaitText("Invalid regular expression")
            search.performKeyInput {
                withKeyDown(Key.AltLeft) {
                    withKeyDown(Key.ShiftLeft) {
                        if (DefaultKeymap.isMac) withKeyDown(Key.MetaLeft) { pressKey(Key.X) } else pressKey(Key.X)
                    }
                }
            }
            assertDefaults()
            search.assertTextEquals("[")
            onNodeWithText("Invalid regular expression").assertDoesNotExist()
            onNodeWithText("items[0]").assertIsSelected()
            preview.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            onNodeWithText("42").assertIsDisplayed()
            assertTrue(commands.isEmpty())
        }

    @Test
    fun invalidHistoryRegexClearsStaleActionsAndRecoversWithoutChangingTheDraft() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val item = "items[12]"
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft", result = "42"),
                        commands::add,
                        emptySet(),
                        history = listOf("other"),
                        pins = listOf(item),
                    ) { error("Unexpected navigation") }
                }
            }

            fun awaitText(value: String) {
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
            }

            val button = onNodeWithContentDescription("Expression history")
            val search = onNodeWithContentDescription("Search history")
            val regex = onNodeWithContentDescription("Regular expression")
            val invalid = "Invalid regular expression"
            val popup = onNode(isRoot() and hasAnyDescendant(hasText(invalid)))
            button.performClick()
            regex.assertIsOff()
            search.performTextReplacement("[")
            onNodeWithText("1 of 2 expressions").assertIsDisplayed()
            onNodeWithText(item).assertIsSelected()
            search.performKeyInput { pressKey(Key.F1) }
            regex.performClick().assertIsOn()
            awaitText(invalid)
            onNodeWithText("of 2 expressions", substring = true).assertDoesNotExist()
            search.assertIsFocused().assertTextEquals("[")
            onNodeWithContentDescription("Expression preview").assertDoesNotExist()
            onNodeWithText(item).assertDoesNotExist()
            onNodeWithText("No matching expressions").assertDoesNotExist()
            popup.saveUiArtifacts("history-regex-invalid")
            search.performKeyInput {
                pressKey(Key.Enter)
                withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) }
                withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) }
            }
            search.performTextReplacement("(?=items)")
            awaitText("No matching expressions")
            onNodeWithText("0 of 2 expressions").assertIsDisplayed()
            onNodeWithText(invalid).assertDoesNotExist()
            search.performTextReplacement("""items\[\d+\]""")
            awaitText(item)
            assertEquals(listOf(item), onNodeWithText(item).historyHighlights())
            search.performTextReplacement("[")
            awaitText(invalid)
            regex.performClick().assertIsOff()
            onNodeWithText(invalid).assertDoesNotExist()
            onNodeWithText(item).assertIsSelected()
            search.assertIsFocused().assertTextEquals("[")
            regex.performClick()
            awaitText(invalid)
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            onNodeWithText("42").assertIsDisplayed()
            button.performClick()
            regex.assertIsOff()
            onNodeWithText(item).assertIsSelected()
            assertTrue(commands.isEmpty())
        }

    @Test
    fun historyRegexUsesNonEmptyMatchesForFilteringHighlightingAndPreviewNavigation() =
        runComposeUiTest {
            val mixed = "preCount2 + data.Count3 + count7 + Count42"
            val commands = mutableListOf<DebugIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft"),
                        commands::add,
                        emptySet(),
                        history = listOf(mixed, "Count", "Count5x"),
                        pins = listOf("items.count1"),
                    ) { error("Unexpected navigation") }
                }
            }

            fun awaitText(value: String) {
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
            }

            val search = onNodeWithContentDescription("Search history")
            val preview = onNodeWithContentDescription("Expression preview")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText(mixed)))
            onNodeWithContentDescription("Expression history").performClick()
            search.performKeyInput {
                withKeyDown(Key.AltLeft) {
                    if (DefaultKeymap.isMac) withKeyDown(Key.MetaLeft) { pressKey(Key.R) } else pressKey(Key.R)
                }
            }
            onNodeWithContentDescription("Regular expression").assertIsOn()
            val pattern = "(?=data)|Count[0-9]+"
            search.performTextReplacement(pattern)
            awaitText("items.count1")
            onNodeWithText("items.count1").assertIsSelected()
            onNodeWithText("Count").assertDoesNotExist()
            val hits = listOf("Count2", "Count3", "count7", "Count42")
            assertEquals(hits, onNodeWithText(mixed).historyHighlights())
            search.performKeyInput { pressKey(Key.DirectionDown) }
            search.performKeyInput { pressKey(Key.F1) }
            assertEquals(hits, preview.historyHighlights())
            search.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 4").assertIsDisplayed()
            onNodeWithText("3 of 4 expressions").assertIsDisplayed()
            popup.saveUiArtifacts("history-regex-dark")
            onNodeWithContentDescription("Match case").performClick()
            awaitText("1 of 3")
            onNodeWithText("2 of 4 expressions").assertIsDisplayed()
            onNodeWithText("items.count1").assertDoesNotExist()
            onNodeWithContentDescription("Whole words").performClick()
            awaitText("1 of 2")
            onNodeWithText("1 of 4 expressions").assertIsDisplayed()
            onNodeWithText("Count5x").assertDoesNotExist()
            assertEquals(listOf("Count3", "Count42"), preview.historyHighlights())
            dark.value = false
            popup.saveUiArtifacts("history-regex-light")
            search.assertIsFocused().assertTextEquals(pattern)
            search.performKeyInput { pressKey(Key.Enter) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals(mixed)
            assertEquals(DebugIntent.OpenQuickEvaluate(mixed), commands.single())
        }

    @Test
    fun historyWholeWordsCombinesWithMatchCaseForRowsAndPreviewNavigation() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val mixed = "data.Count + _Count + count + Count2 + COUNT"
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft", result = "42"),
                        commands::add,
                        emptySet(),
                        history = listOf("itemCount", "Count_extra", mixed, "dataXCount"),
                        pins = listOf("Count2", "input.Count"),
                    ) { error("Unexpected navigation") }
                }
            }
            val button = onNodeWithContentDescription("Expression history")
            val search = onNodeWithContentDescription("Search history")
            val words = onNodeWithContentDescription("Whole words")
            val case = onNodeWithContentDescription("Match case")
            val preview = onNodeWithContentDescription("Expression preview")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("input.Count")))
            val row = onNodeWithText(mixed)
            val hits = listOf("Count", "count", "COUNT")
            button.performClick()
            words.assertIsOff()
            search.performTextReplacement("Count")
            onNodeWithText("Count2").assertIsSelected()
            search.performKeyInput { pressKey(Key.F1) }
            words.performClick().assertIsOn()
            preview.assertDoesNotExist()
            search.assertIsFocused().assertTextEquals("Count")
            onNodeWithText("Count2").assertDoesNotExist()
            onNodeWithText("itemCount").assertDoesNotExist()
            onNodeWithText("Count_extra").assertDoesNotExist()
            onNodeWithText("input.Count").assertIsSelected()
            assertEquals(hits, row.historyHighlights())
            search.performKeyInput { pressKey(Key.DirectionDown) }
            search.performKeyInput { pressKey(Key.F1) }
            assertEquals(hits, preview.historyHighlights())
            search.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 3").assertIsDisplayed()
            popup.saveUiArtifacts("history-words-dark")
            case.performClick().assertIsOn()
            words.assertIsOn()
            onNodeWithText("1 of 1").assertIsDisplayed()
            assertEquals(listOf("Count"), preview.historyHighlights())
            dark.value = false
            popup.saveUiArtifacts("history-words-light")
            search.performKeyInput {
                withKeyDown(Key.AltLeft) {
                    if (DefaultKeymap.isMac) withKeyDown(Key.MetaLeft) { pressKey(Key.W) } else pressKey(Key.W)
                }
            }
            words.assertIsOff()
            case.assertIsOn()
            search.assertIsFocused().assertTextEquals("Count")
            onNodeWithText("1 of 3").assertIsDisplayed()
            words.performClick().assertIsOn()
            search.performTextReplacement("data.Count")
            onNodeWithText("dataXCount").assertDoesNotExist()
            assertEquals(listOf("data.Count"), row.historyHighlights())
            search.performTextReplacement("extra")
            onNodeWithText("No matching expressions").assertIsDisplayed()
            search.performKeyInput { pressKey(Key.Enter) }
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            onNodeWithText("42").assertIsDisplayed()
            button.performClick()
            words.assertIsOff()
            case.assertIsOff()
            onNodeWithText("Count2").assertIsSelected()
            assertTrue(commands.isEmpty())
        }

    @Test
    fun historyMatchCaseUpdatesPinsAndRecentRowsAndKeepsTheMatchingPreview() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val mixed = "data.Count + data.count + other.Count"
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft", result = "42"),
                        dispatch = { error("Unexpected command $it") },
                        watchedExpressions = emptySet(),
                        history = listOf("other.COUNT", mixed),
                        pins = listOf("data.count", "input.Count"),
                    ) { error("Unexpected navigation") }
                }
            }
            val button = onNodeWithContentDescription("Expression history")
            val search = onNodeWithContentDescription("Search history")
            val case = onNodeWithContentDescription("Match case")
            val preview = onNodeWithContentDescription("Expression preview")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("input.Count")))
            val row = onNodeWithText(mixed)
            val exact = listOf(".Count", ".Count")
            button.performClick()
            case.assertIsOff()
            search.performTextReplacement(".Count")
            onNodeWithText("data.count").assertIsSelected()
            search.performKeyInput { pressKey(Key.F1) }
            case.performClick().assertIsOn()
            preview.assertDoesNotExist()
            search.assertIsFocused().assertTextEquals(".Count")
            onNodeWithText("data.count").assertDoesNotExist()
            onNodeWithText("other.COUNT").assertDoesNotExist()
            onNodeWithText("input.Count").assertIsSelected()
            assertEquals(exact, row.historyHighlights())
            search.performKeyInput { pressKey(Key.DirectionDown) }
            search.performKeyInput { pressKey(Key.F1) }
            assertEquals(exact, preview.historyHighlights())
            search.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2").assertIsDisplayed()
            popup.saveUiArtifacts("history-case-dark")
            search.performKeyInput {
                withKeyDown(Key.AltLeft) {
                    if (DefaultKeymap.isMac) withKeyDown(Key.MetaLeft) { pressKey(Key.C) } else pressKey(Key.C)
                }
            }
            case.assertIsOff()
            search.assertIsFocused().assertTextEquals(".Count")
            onNodeWithText("1 of 3").assertIsDisplayed()
            assertEquals(listOf(".Count", ".count", ".Count"), preview.historyHighlights())
            onNodeWithText("other.COUNT").assertIsDisplayed()
            case.performClick().assertIsOn()
            onNodeWithText("1 of 2").assertIsDisplayed()
            dark.value = false
            popup.saveUiArtifacts("history-case-light")
            search.performTextReplacement(".cOuNt")
            onNodeWithText("No matching expressions").assertIsDisplayed()
            search.performKeyInput { pressKey(Key.Enter) }
            case.performClick().assertIsOff()
            onNodeWithText("data.count").assertIsSelected()
            case.performClick().assertIsOn()
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            onNodeWithText("42").assertIsDisplayed()
            button.performClick()
            case.assertIsOff()
            search.assertIsFocused().performTextReplacement(".cOuNt")
            onNodeWithText("data.count").assertIsSelected()
        }

    @Test
    fun historyHighlightsLiteralMatchesInRowsAndPreviewsAndRecallsTheOriginalExpression() =
        runComposeUiTest {
            val pinned = "items[0].Name + items[0].NAME"
            val recent = "root." + "Parent.".repeat(80) + "items[0].name"
            val commands = mutableListOf<DebugIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft"),
                        commands::add,
                        emptySet(),
                        history = listOf(recent),
                        pins = listOf(pinned),
                    ) { error("Unexpected navigation") }
                }
            }

            val search = onNodeWithContentDescription("Search history")
            val preview = onNodeWithContentDescription("Expression preview")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText(pinned)))
            val pin = onNodeWithText(pinned)
            val row = onNodeWithText(recent)
            val hits = listOf("[0].Name", "[0].NAME")
            onNodeWithContentDescription("Expression history").performClick()
            assertTrue(pin.historyHighlights().isEmpty())
            search.performTextReplacement("[0].nAmE")
            assertEquals(hits, pin.historyHighlights())
            search.performTextReplacement("[0].NAME")
            onNodeWithContentDescription("Preview $pinned").assertDoesNotExist()
            assertEquals(listOf("[0].name"), row.historyHighlights())
            search.performKeyInput { pressKey(Key.F1) }
            assertEquals(hits, preview.historyHighlights())
            popup.saveUiArtifacts("history-highlight-dark")
            search.performKeyInput { pressKey(Key.DirectionDown) }
            row.assertIsSelected()
            search.performKeyInput { pressKey(Key.F1) }
            preview.assertTextEquals(recent)
            assertEquals(listOf("[0].name"), preview.historyHighlights())
            val range = preview.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue(range.value() > 0f)
            dark.value = false
            popup.saveUiArtifacts("history-highlight-light")
            search.performKeyInput { pressKey(Key.PageUp) }
            assertTrue(range.value() < range.maxValue())
            onNodeWithText("1 of 1").assertIsDisplayed()
            search.performKeyInput { pressKey(Key.F3) }
            preview.assertIsDisplayed()
            assertEquals(range.maxValue(), range.value())
            search.performTextReplacement("items")
            assertEquals(listOf("items", "items"), pin.historyHighlights())
            search.performTextReplacement("")
            assertTrue(pin.historyHighlights().isEmpty())
            search.performTextReplacement("[0].name")
            row.performClick()
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals(recent)
            assertEquals(DebugIntent.OpenQuickEvaluate(recent), commands.single())
        }

    @Test
    fun previewMatchNavigationWrapsWithinOneExpressionAndKeepsSearchFocused() =
        runComposeUiTest {
            val path = ".Children[0]".repeat(55)
            val pinned = "root.Name + root$path.NAME + root$path.name"
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("count", result = "42"),
                        dispatch = { error("Unexpected command $it") },
                        watchedExpressions = emptySet(),
                        history = listOf("other.Name"),
                        pins = listOf(pinned),
                    ) { error("Unexpected navigation") }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val preview = onNodeWithContentDescription("Expression preview")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("other.Name")))
            val next = onNodeWithContentDescription("Next match (F3)")
            val previous = onNodeWithContentDescription("Previous match (Shift+F3)")

            fun assertCurrent(position: Int): Float {
                search.assertIsFocused().assertTextEquals(".nAmE")
                onNodeWithText("$position of 3").assertIsDisplayed()
                val config = preview.assertTextEquals(pinned).fetchSemanticsNode().config
                val spans = config[SemanticsProperties.Text].single().spanStyles
                val current = spans.single { it.item.background == IntelliJColors.findMatchStripe }
                assertEquals(position - 1, spans.indexOf(current))
                return config[SemanticsProperties.VerticalScrollAxisRange].value()
            }

            onNodeWithContentDescription("Expression history").performClick()
            search.performKeyInput { pressKey(Key.F1) }
            next.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.F3) }
            preview.assertTextEquals(pinned)
            search.performTextReplacement(".nAmE")
            preview.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.F3) }
            preview.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.F1) }
            assertEquals(0f, assertCurrent(1))
            search.performKeyInput { pressKey(Key.F3) }
            val middle = assertCurrent(2)
            assertTrue(middle > 0f)
            popup.saveUiArtifacts("preview-navigation-dark")
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            assertEquals(0f, assertCurrent(1))
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            assertTrue(assertCurrent(3) > middle)
            search.performKeyInput { pressKey(Key.F3) }
            assertEquals(0f, assertCurrent(1))
            previous.performClick()
            assertTrue(assertCurrent(3) > middle)
            next.performClick()
            assertEquals(0f, assertCurrent(1))
            next.performClick()
            assertTrue(assertCurrent(2) > 0f)
            dark.value = false
            popup.saveUiArtifacts("preview-navigation-light")
            search.performKeyInput { pressKey(Key.Escape) }
            search.performKeyInput { pressKey(Key.F1) }
            onNodeWithText("1 of 3").assertIsDisplayed()
            search.performKeyInput { pressKey(Key.Escape) }
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("count")
            onNodeWithText("42").assertIsDisplayed()
        }

    @Test
    fun historySearchScrollsToTheSelectionAndSupportsPointerRecall() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val history = List(20) { "values[$it]" }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(QuickEvaluation("draft"), commands::add, emptySet(), history) {
                        error("Unexpected navigation")
                    }
                }
            }
            onNodeWithContentDescription("Expression history").performClick()
            val search = onNodeWithContentDescription("Search history")
            search.performTextReplacement("values[")
            search.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("values[19]").assertIsSelected().assertIsDisplayed()
            search.assertIsFocused().performTextReplacement("[1")
            onNodeWithText("values[1]").assertIsDisplayed().assertIsSelected()
            search.performTextReplacement("")
            onNodeWithText("values[0]").assertIsDisplayed().assertIsSelected()
            search.performTextReplacement("[17]")
            onNodeWithText("values[17]").performClick()
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("values[17]")
            assertEquals(DebugIntent.OpenQuickEvaluate("values[17]"), commands.single())
        }

    @Test
    fun historyPreviewsClippedRowsWithoutRecallingOrRunningThem() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val recent = "data.Orders.Where(o => o.IsOpen).Select(o => o.Customer.Address.City).ToList()"
            val pinned = "data.Items\n    .FirstOrDefault(item => item.Name == \"東京\")"
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("count", result = "42"),
                        dispatch = { error("Unexpected command $it") },
                        watchedExpressions = emptySet(),
                        history = listOf(recent, "other"),
                        pins = listOf(pinned, "data.Id"),
                    ) { error("Unexpected navigation") }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val preview = onNodeWithContentDescription("Expression preview")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("data.Id")))
            onNodeWithContentDescription("Expression history").performClick()
            search.performTextReplacement("DATA")
            preview.assertDoesNotExist()
            onNodeWithContentDescription("Preview data.Id").assertDoesNotExist()
            onNodeWithContentDescription("Preview $pinned").assertIsDisplayed()
            onNodeWithContentDescription("Preview $recent").performClick()
            preview.assertIsDisplayed().assertTextEquals(recent)
            search.assertIsFocused().assertTextEquals("DATA")
            popup.saveUiArtifacts("history-preview-dark")
            onNodeWithContentDescription("Hide preview of $recent").performClick()
            preview.assertDoesNotExist()
            onNodeWithText(recent).assertIsSelected()
            search.performKeyInput { pressKey(Key.F1) }
            preview.assertTextEquals(recent)
            search.performKeyInput { pressKey(Key.DirectionUp) }
            preview.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.DirectionUp) }
            search.performKeyInput { pressKey(Key.F1) }
            preview.assertTextEquals(pinned)
            dark.value = false
            popup.saveUiArtifacts("history-preview-light")
            search.performKeyInput { pressKey(Key.Escape) }
            preview.assertDoesNotExist()
            search.assertIsFocused().assertTextEquals("DATA")
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("count")
            onNodeWithText("42").assertIsDisplayed()
        }

    @Test
    fun historyPreviewPagesLongExpressionsAndResetsWhenFiltering() =
        runComposeUiTest {
            val expression = "data" + ".Children[0]".repeat(90) + ".Name"
            val history = List(19) { "data[$it]" } + expression
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft"),
                        { error("Unexpected command $it") },
                        emptySet(),
                        history,
                    ) {
                        error("Unexpected navigation")
                    }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val preview = onNodeWithContentDescription("Expression preview")

            fun offset() = preview.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

            onNodeWithContentDescription("Expression history").performClick()
            search.performKeyInput { pressKey(Key.MoveEnd) }
            search.performKeyInput { pressKey(Key.F1) }
            preview.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.DirectionUp) }
            search.performKeyInput { pressKey(Key.F1) }
            onNodeWithContentDescription("Hide preview of $expression").assertIsDisplayed()
            preview.assertIsDisplayed().assertTextEquals(expression)
            search.performKeyInput { pressKey(Key.PageDown) }
            assertTrue(offset() > 0f)
            search.performKeyInput { pressKey(Key.PageUp) }
            assertEquals(0f, offset())
            search.performKeyInput { pressKey(Key.PageDown) }
            search.performTextReplacement("missing")
            preview.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.F1) }
            preview.assertDoesNotExist()
            search.performTextReplacement("Children")
            search.performKeyInput { pressKey(Key.F1) }
            assertEquals(0f, offset())
            search.performKeyInput { pressKey(Key.F1) }
            preview.assertDoesNotExist()
            search.assertIsFocused().assertTextEquals("Children")
            search.performTextReplacement(".Name")
            search.performKeyInput { pressKey(Key.F1) }
            assertTrue(offset() > 0f)
            search.performKeyInput { pressKey(Key.PageUp) }
            onNodeWithContentDescription("Match case").performClick()
            val range = preview.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals(range.maxValue(), offset())
        }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun historyCopiesFullExpressionsAndRetriesWithoutRecallingOrEvaluating() =
        runComposeUiTest {
            val clipboard = DebugClipboard(busy = true)
            val dark = mutableStateOf(true)
            val recent = "data." + "Parent.".repeat(15) + "Lookup(\"東京\", 2)"
            val pinned = "data.Values[1]"
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    CompositionLocalProvider(LocalClipboard provides clipboard) {
                        Box(Modifier.width(Dimensions.dialogNewProjectWidth.dp)) {
                            QuickEvaluateContent(
                                QuickEvaluation("count", result = "42"),
                                dispatch = { error("Unexpected command $it") },
                                watchedExpressions = setOf(pinned),
                                history = listOf("other", recent),
                                pins = listOf("data.First", pinned),
                            ) { error("Unexpected navigation") }
                        }
                    }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText(pinned)))

            fun copySelected(modifier: Key) {
                search.performKeyInput {
                    withKeyDown(modifier) { withKeyDown(Key.ShiftLeft) { pressKey(Key.C) } }
                }
            }

            onNodeWithContentDescription("Expression history").performClick()
            search.performTextReplacement("DATA")
            val copy = onNodeWithContentDescription("Copy expression $recent (", substring = true)
            copy.performClick()
            val retry = onNodeWithContentDescription("Clipboard busy. Retry copying expression $recent")
            retry.assertIsDisplayed()
            onNodeWithText(recent).assertIsSelected()
            search.assertIsFocused().assertTextEquals("DATA")
            assertEquals(emptyList(), clipboard.writes)
            popup.saveUiArtifacts("history-copy-dark")
            clipboard.busy = false
            retry.performClick()
            copy.assertIsDisplayed()
            val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
            search.performKeyInput { withKeyDown(primary) { pressKey(Key.C) } }
            search.performKeyInput { pressKey(Key.DirectionUp) }
            copySelected(Key.CtrlLeft)
            onNodeWithText(pinned).assertIsSelected()
            dark.value = false
            popup.saveUiArtifacts("history-copy-light")
            search.performKeyInput { pressKey(Key.DirectionDown) }
            copySelected(Key.MetaLeft)
            search.assertIsFocused().assertTextEquals("DATA")
            search.performTextReplacement("missing")
            copySelected(Key.CtrlLeft)
            search.performTextReplacement("")
            search.performKeyInput { pressKey(Key.MoveEnd) }
            copySelected(Key.MetaLeft)
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("count")
            onNodeWithText("42").assertIsDisplayed()
            assertEquals(listOf(recent, pinned, recent), clipboard.writes)
        }

    @Test
    fun historyAddsDisabledWatchesWithoutRecallingOrRunningExpressions() =
        runComposeUiTest {
            val watched = mutableStateOf(setOf("data.next"))
            val dark = mutableStateOf(true)
            val commands = mutableListOf<DebugIntent>()
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.AddWatch) watched.value += intent.expr
            }
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("count", result = "42"),
                        dispatch,
                        watched.value,
                        history = listOf("other", "data.Next", "data.next"),
                        pins = listOf("data.Total", "data.First"),
                    ) { error("Unexpected navigation") }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("data.Next")))
            onNodeWithContentDescription("Expression history").performClick()
            search.performTextReplacement("DATA")
            onNodeWithContentDescription("data.next already in Watches").assertIsNotEnabled()
            onNodeWithContentDescription("Add data.Next as disabled watch").performClick()
            search.assertIsFocused().assertTextEquals("DATA")
            onNodeWithText("data.Next").assertIsSelected()
            onNodeWithContentDescription("data.Next already in Watches").assertIsNotEnabled()
            popup.saveUiArtifacts("history-watch-dark")
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            search.performKeyInput { pressKey(Key.DirectionUp) }
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.NumPadEnter) } }
            search.assertIsFocused().assertTextEquals("DATA")
            onNodeWithText("data.First").assertIsSelected()
            onNodeWithContentDescription("data.First already in Watches").assertIsNotEnabled()
            dark.value = false
            popup.saveUiArtifacts("history-watch-light")
            search.performKeyInput { pressKey(Key.DirectionUp) }
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            search.performTextReplacement("missing")
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            search.performTextReplacement("")
            search.performKeyInput { pressKey(Key.MoveEnd) }
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("count")
            onNodeWithText("42").assertIsDisplayed()
            assertEquals(
                listOf<DebugIntent>(
                    DebugIntent.AddWatch("data.Next", enabled = false),
                    DebugIntent.AddWatch("data.First", enabled = false),
                    DebugIntent.AddWatch("data.Total", enabled = false),
                ),
                commands,
            )
        }

    @Test
    fun pinningFilteredHistoryKeepsTheSelectionAndSearchWithoutChangingTheDraft() =
        runComposeUiTest {
            val history = mutableStateOf(listOf("other", "data.First", "data.Next"))
            val pins = mutableStateOf(listOf("data.Count"))
            val dark = mutableStateOf(true)
            val modifier = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
            val commands = mutableListOf<DebugIntent>()
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.SetEvaluationHistoryPinned) {
                    if (intent.pinned) {
                        pins.value = listOf(intent.expression) + pins.value
                        history.value -= intent.expression
                    } else {
                        pins.value -= intent.expression
                        history.value = listOf(intent.expression) + history.value
                    }
                }
            }
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(QuickEvaluation("draft"), dispatch, emptySet(), history.value, pins.value) {
                        error("Unexpected navigation")
                    }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("data.Count")))
            onNodeWithContentDescription("Expression history").performClick()
            search.performTextReplacement("DATA")
            onNodeWithText("data.Count").assertIsSelected()
            onNodeWithContentDescription("Pin data.Next").performClick()
            search.assertIsFocused().assertTextEquals("DATA")
            onNodeWithContentDescription("Unpin data.Next").assertIsDisplayed()
            onNodeWithText("data.Next").assertIsSelected()
            popup.saveUiArtifacts("history-pins-dark")
            search.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("data.Count").assertIsSelected()
            search.performKeyInput { pressKey(Key.DirectionUp) }
            search.performKeyInput { withKeyDown(modifier) { pressKey(Key.P) } }
            search.assertIsFocused().assertTextEquals("DATA")
            onNodeWithContentDescription("Pin data.Next").assertIsDisplayed()
            onNodeWithText("data.Next").assertIsSelected()
            dark.value = false
            popup.saveUiArtifacts("history-pins-light")
            search.performTextReplacement("missing")
            search.performKeyInput { withKeyDown(modifier) { pressKey(Key.P) } }
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            assertEquals(
                listOf<DebugIntent>(
                    DebugIntent.SetEvaluationHistoryPinned("data.Next", true),
                    DebugIntent.SetEvaluationHistoryPinned("data.Next", false),
                ),
                commands,
            )
        }

    @Test
    fun filteredPinMovesFollowTheExpressionAndSkipHiddenAndRecentRows() =
        runComposeUiTest {
            val original = listOf("data.First", "hidden", "data.Next")
            val pins = mutableStateOf(original)
            val dark = mutableStateOf(true)
            val commands = mutableListOf<DebugIntent>()
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.SwapPinnedEvaluations) pins.value = pins.value.reversed()
            }
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft"),
                        dispatch,
                        emptySet(),
                        history = listOf("data.Recent"),
                        pins = pins.value,
                    ) { error("Unexpected navigation") }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("data.Recent")))
            val first = onNodeWithText("data.First")
            val next = onNodeWithText("data.Next")
            onNodeWithContentDescription("Expression history").performClick()
            search.performTextReplacement("DATA")
            onNodeWithText("hidden").assertDoesNotExist()
            onNodeWithContentDescription("Move pin data.Recent up").assertDoesNotExist()
            onNodeWithContentDescription("Move pin data.First up").assertIsNotEnabled()
            onNodeWithContentDescription("Move pin data.Next down").assertIsNotEnabled()
            search.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            first.assertIsSelected()
            onNodeWithContentDescription("Move pin data.Next up").assertIsEnabled().performClick()
            assertEquals(DebugIntent.SwapPinnedEvaluations("data.First", "data.Next"), commands.single())
            search.assertIsFocused().assertTextEquals("DATA")
            next.assertIsSelected()
            onNodeWithContentDescription("Move pin data.Next up").assertIsNotEnabled()
            popup.saveUiArtifacts("history-order-dark")
            search.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            next.assertIsSelected()
            onNodeWithContentDescription("Move pin data.Next down").assertIsNotEnabled()
            assertEquals(DebugIntent.SwapPinnedEvaluations("data.Next", "data.First"), commands.last())
            dark.value = false
            popup.saveUiArtifacts("history-order-light")
            search.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            next.assertIsSelected()
            search.performKeyInput { pressKey(Key.DirectionDown) }
            search.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            onNodeWithText("data.Recent").assertIsSelected()
            search.performTextReplacement("First")
            onNodeWithContentDescription("Move pin data.First down").assertDoesNotExist()
            search.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            assertEquals(2, commands.size)
        }

    @Test
    fun draggingFilteredPinsCommitsOnDropAndPreservesSearchSelectionAndDraft() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val pins = mutableStateOf(listOf("data.First", "hidden", "data.Next", "data.Last"))
            val commands = mutableListOf<DebugIntent>()
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.MovePinnedEvaluation) {
                    pins.value = listOf("data.Next", "hidden", "data.Last", "data.First")
                }
            }
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft"),
                        dispatch,
                        emptySet(),
                        history = listOf("data.Recent"),
                        pins = pins.value,
                    ) { error("Unexpected navigation") }
                }
            }
            onNodeWithContentDescription("Expression history").performClick()
            val search = onNodeWithContentDescription("Search history")
            search.performTextReplacement("DATA")
            search.performKeyInput { pressKey(Key.DirectionDown) }
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("data.Recent")))
            val handle = onNodeWithContentDescription("Reorder pin data.First")
            val source = handle.fetchSemanticsNode().boundsInRoot.center
            val target = onNodeWithText("data.Last").fetchSemanticsNode().boundsInRoot.center
            onNodeWithContentDescription("Reorder pin data.Recent").assertDoesNotExist()
            handle.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center + (target - source))
            }
            waitForIdle()
            assertEquals(emptyList(), commands)
            onNodeWithText("data.First").assertIsSelected()
            onNodeWithText("data.Next").assertIsNotSelected()
            popup.saveUiArtifacts("history-drag-dark")
            handle.performMouseInput { release() }
            waitForIdle()
            val visible = listOf("data.First", "data.Next", "data.Last")
            assertEquals(DebugIntent.MovePinnedEvaluation("data.First", "data.Last", visible), commands.single())
            search.assertIsFocused().assertTextEquals("DATA")
            onNodeWithText("data.First").assertIsSelected()
            onNodeWithContentDescription("Move pin data.First down").assertIsNotEnabled()
            dark.value = false
            popup.saveUiArtifacts("history-drag-light")
            search.performTextReplacement("First")
            handle.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("draft")
            assertEquals(1, commands.size)
        }

    @Test
    fun pinDragIgnoresClicksAndDropsOutsidePinsAndScrollsToTheLastPin() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val pins = mutableStateOf(listOf("p0", "p1"))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft"),
                        commands::add,
                        emptySet(),
                        history = listOf("recent"),
                        pins = pins.value,
                    ) { error("Unexpected navigation") }
                }
            }
            onNodeWithContentDescription("Expression history").performClick()
            val list = onNode(hasScrollToIndexAction())
            val grip = onNodeWithContentDescription("Reorder pin p0")
            onNodeWithContentDescription("Search history").performKeyInput { pressKey(Key.DirectionDown) }
            for (target in listOf("p0", "recent", "Clear Unpinned History", "Clear All History")) {
                val origin = grip.fetchSemanticsNode().boundsInRoot.center
                val end = onNodeWithText(target).fetchSemanticsNode().boundsInRoot.center
                grip.performMouseInput {
                    updatePointerTo(center)
                    press()
                    moveTo(center + (end - origin))
                    release()
                }
            }
            grip.performMouseInput {
                updatePointerTo(center)
                press()
                release()
                press()
                moveTo(center.copy(x = -center.x))
                release()
            }
            waitForIdle()
            assertEquals(emptyList(), commands)
            onNodeWithText("p1").assertIsSelected()
            pins.value = List(25) { "p$it" }
            val start = grip.fetchSemanticsNode().boundsInRoot.center - list.fetchSemanticsNode().boundsInRoot.topLeft
            list.performMouseInput {
                updatePointerTo(start)
                press()
                moveTo(bottomCenter)
            }
            mainClock.advanceTimeBy(2_000)
            onNodeWithText("p24").assertIsDisplayed()
            list.performMouseInput { release() }
            waitForIdle()
            assertEquals(DebugIntent.MovePinnedEvaluation("p0", "p24", pins.value), commands.single())
        }

    @Test
    fun movingAPinKeepsItVisibleAndLeavesHistoryCommandsAlone() =
        runComposeUiTest {
            val pins = mutableStateOf(List(20) { "item[$it]" })
            val commands = mutableListOf<DebugIntent>()
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.SwapPinnedEvaluations) {
                    pins.value = pins.value.dropLast(2) + listOf(intent.later, intent.earlier)
                }
            }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(QuickEvaluation("draft"), dispatch, emptySet(), pins = pins.value) {
                        error("Unexpected navigation")
                    }
                }
            }
            val search = onNodeWithContentDescription("Search history")
            onNodeWithContentDescription("Expression history").performClick()
            search.performKeyInput { pressKey(Key.MoveEnd) }
            search.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            onNodeWithText("Clear History").assertIsSelected()
            search.performKeyInput { pressKey(Key.DirectionUp) }
            search.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            onNodeWithText("item[19]").assertIsSelected().assertIsDisplayed()
            assertEquals(DebugIntent.SwapPinnedEvaluations("item[18]", "item[19]"), commands.single())
            search.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("item[19]")
            assertEquals(DebugIntent.OpenQuickEvaluate("item[19]"), commands.last())
        }

    @Test
    fun pinnedOnlyHistorySupportsRecallAndIgnoresPinShortcutOnClear() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val modifier = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(
                        QuickEvaluation("draft"),
                        commands::add,
                        emptySet(),
                        pins = listOf("data.Next"),
                    ) {
                        error("Unexpected navigation")
                    }
                }
            }
            onNodeWithContentDescription("Expression history").assertIsEnabled().performClick()
            val search = onNodeWithContentDescription("Search history")
            val count = onNodeWithText("1 of 1 expression")
            count.assertDoesNotExist()
            search.performTextReplacement("next")
            count.assertIsDisplayed()
            search.performTextReplacement("")
            count.assertDoesNotExist()
            search.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Clear History").assertIsSelected()
            search.performKeyInput { withKeyDown(modifier) { pressKey(Key.P) } }
            search.performKeyInput {
                pressKey(Key.MoveHome)
                pressKey(Key.Enter)
            }
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("data.Next")
            assertEquals(DebugIntent.OpenQuickEvaluate("data.Next"), commands.single())
        }

    @Test
    fun removingFilteredHistoryKeepsTheSearchAndDraftWithoutRecallingAnExpression() =
        runComposeUiTest {
            val history = mutableStateOf(listOf("other", "data.Next", "Data.next", "last"))
            val commands = mutableListOf<DebugIntent>()
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.RemoveEvaluationHistoryEntry) history.value -= intent.expression
            }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(QuickEvaluation("draft"), dispatch, emptySet(), history.value) {
                        error("Unexpected navigation")
                    }
                }
            }
            val field = onNodeWithContentDescription("C# expression")
            val search = onNodeWithContentDescription("Search history")
            onNodeWithContentDescription("Expression history").performClick()
            search.performTextReplacement("next")
            onNodeWithText("2 of 4 expressions").assertIsDisplayed()
            search.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Data.next").assertIsSelected()
            onNodeWithContentDescription("Remove data.Next from history").performClick()
            onNodeWithText("1 of 3 expressions").assertIsDisplayed()
            search.assertIsFocused().assertTextEquals("next")
            onNodeWithText("data.Next").assertDoesNotExist()
            onNodeWithText("Data.next").assertIsSelected()
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
            onNodeWithText("No matching expressions").assertIsDisplayed()
            onNodeWithText("0 of 2 expressions").assertIsDisplayed()
            search.assertIsFocused().assertTextEquals("next")
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
            search.performKeyInput { pressKey(Key.Escape) }
            field.assertIsFocused().assertTextEquals("draft")
            assertEquals(listOf("other", "last"), history.value)
            assertEquals(
                listOf<DebugIntent>(
                    DebugIntent.RemoveEvaluationHistoryEntry("data.Next"),
                    DebugIntent.RemoveEvaluationHistoryEntry("Data.next"),
                ),
                commands,
            )
        }

    @Test
    fun deletingHistorySkipsClearAndReturnsFocusAfterTheLastEntry() =
        runComposeUiTest {
            val history = mutableStateOf(listOf("one", "two", "three"))
            val result = QuickEvaluation("three", result = "42")
            val dispatch: (DebugIntent) -> Unit = { intent ->
                check(intent is DebugIntent.RemoveEvaluationHistoryEntry)
                history.value -= intent.expression
            }
            setContent {
                JetaProgTheme(darkTheme = false) {
                    QuickEvaluateDialog(result, dispatch, emptySet(), history.value) { error("Unexpected navigation") }
                }
            }
            val button = onNodeWithContentDescription("Expression history")
            val search = onNodeWithContentDescription("Search history")
            button.performClick()
            search.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Clear History").assertIsSelected()
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
            assertEquals(listOf("one", "two", "three"), history.value)
            search.performKeyInput { pressKey(Key.DirectionUp) }
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
            onNodeWithText("two").assertIsSelected()
            search.performKeyInput { pressKey(Key.Delete) }
            assertEquals(listOf("one", "two"), history.value)
            onNodeWithContentDescription("Remove two from history").performClick()
            onNodeWithText("one").assertIsSelected()
            onNodeWithContentDescription("Remove one from history").performClick()
            search.assertDoesNotExist()
            button.assertIsNotEnabled()
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("three")
            onNodeWithText("42").assertIsDisplayed()
        }

    @Test
    fun keyboardClearsOnlyUnpinnedExpressionsAndLeavesTheResultAndPinsAvailable() =
        runComposeUiTest {
            val history = mutableStateOf(List(20) { "items[$it]" })
            val pins = listOf("data.Next", "count")
            val result = QuickEvaluation("items[0]", result = "42")
            val commands = mutableListOf<DebugIntent>()
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent == DebugIntent.ClearUnpinnedEvaluationHistory) history.value = emptyList()
            }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(
                        result,
                        dispatch,
                        emptySet(),
                        history.value,
                        pins,
                    ) { error("Unexpected navigation") }
                }
            }
            val button = onNodeWithContentDescription("Expression history")
            val search = onNodeWithContentDescription("Search history")
            val clearUnpinned = onNodeWithText("Clear Unpinned History")
            button.performClick()
            search.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Clear All History").assertIsSelected().assertIsDisplayed()
            search.performKeyInput { pressKey(Key.DirectionUp) }
            clearUnpinned.assertIsSelected().assertIsDisplayed()
            search.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
            search.performKeyInput { pressKey(Key.NumPadEnter) }
            search.assertDoesNotExist()
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("items[0]")
            onNodeWithText("42").assertIsDisplayed()
            button.assertIsEnabled().performClick()
            clearUnpinned.assertDoesNotExist()
            onNodeWithText("Clear History").assertIsDisplayed()
            onNodeWithText("data.Next").assertIsSelected()
            onNodeWithText("count").assertIsDisplayed()
            onNodeWithText("items[1]").assertDoesNotExist()
            assertEquals(DebugIntent.ClearUnpinnedEvaluationHistory, commands.single())
        }

    @Test
    fun mixedHistoryShowsDistinctClearActionsOnlyWithoutAFilterAndPreservesTheDraft() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    QuickEvaluateDialog(
                        QuickEvaluation("count"),
                        commands::add,
                        emptySet(),
                        history = listOf("data.Next", "count"),
                        pins = listOf("data.Total"),
                    ) { error("Unexpected navigation") }
                }
            }
            val button = onNodeWithContentDescription("Expression history")
            val field = onNodeWithContentDescription("C# expression")
            val search = onNodeWithContentDescription("Search history")
            val clearUnpinned = onNodeWithText("Clear Unpinned History")
            val clearAll = onNodeWithText("Clear All History")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("Clear Unpinned History")))
            field.performTextReplacement("draft")
            button.performClick()
            search.performTextReplacement("data")
            clearUnpinned.assertDoesNotExist()
            clearAll.assertDoesNotExist()
            search.performTextReplacement("")
            popup.saveUiArtifacts("history-clear-dark")
            clearUnpinned.performClick()
            field.assertIsFocused().assertTextEquals("draft")
            assertEquals(DebugIntent.ClearUnpinnedEvaluationHistory, commands.single())
            dark.value = false
            button.performClick()
            popup.saveUiArtifacts("history-clear-light")
            clearAll.performClick()
            field.assertIsFocused().assertTextEquals("draft")
            assertEquals(
                listOf<DebugIntent>(DebugIntent.ClearUnpinnedEvaluationHistory, DebugIntent.ClearEvaluationHistory),
                commands,
            )
        }

    @Test
    fun historyButtonAndKeyboardClearKeepTheResultWithoutReevaluation() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val history = mutableStateOf(emptyList<String>())
            val result = mutableStateOf(QuickEvaluation("count", loading = true))
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent == DebugIntent.ClearEvaluationHistory) history.value = emptyList()
            }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    QuickEvaluateDialog(
                        result.value,
                        dispatch,
                        emptySet(),
                        history.value,
                    ) { error("Unexpected navigation") }
                }
            }
            val button = onNodeWithContentDescription("Expression history")
            history.value = listOf("count", "data.Next")
            button.assertIsNotEnabled()
            result.value = QuickEvaluation("count", result = "42")
            button.assertIsEnabled().requestFocus().performKeyInput { pressKey(Key.Enter) }
            val search = onNodeWithContentDescription("Search history")
            search.assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Clear History").assertIsSelected()
            search.performKeyInput { pressKey(Key.Enter) }
            button.assertIsNotEnabled()
            onNodeWithContentDescription("C# expression").assertIsFocused().assertTextEquals("count")
            onNodeWithText("42").assertIsDisplayed()
            assertEquals(DebugIntent.ClearEvaluationHistory, commands.single())
        }

    @Test
    fun quickEvaluateUsesSelectionAndShowsErrorsAndResults() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val state = mutableStateOf(paused.copy(dotNetSession = true))
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    val evaluation = state.value.quickEvaluation
                    if (evaluation == null) {
                        DebugBottomContent(state.value, commands::add, {}, {}, evaluationSeed = { "count + 1" })
                    } else {
                        Box(
                            Modifier
                                .width(Dimensions.dialogMinWidth.dp)
                                .background(LocalIntelliJColors.current.toolWindowBackground)
                                .testTag("evaluation"),
                        ) {
                            QuickEvaluateContent(
                                evaluation,
                                commands::add,
                                state.value.watches
                                    .map { it.expr }
                                    .toSet(),
                                onFocusWatch = { error("Unexpected navigation") },
                            )
                        }
                    }
                }
            }
            onNodeWithContentDescription("Quick Evaluate").performClick()
            assertEquals(DebugIntent.OpenQuickEvaluate("count + 1"), commands.single())
            val opened = QuickEvaluation("count + 1")
            state.value = state.value.copy(quickEvaluation = opened)
            onNodeWithText("Evaluate").performClick()
            assertEquals(DebugIntent.EvaluateExpression("count + 1"), commands.last())
            state.value = state.value.copy(quickEvaluation = opened.copy(loading = true))
            onNodeWithText("Evaluate").assertIsNotEnabled()
            onNodeWithText("Add to Watches").assertIsNotEnabled()
            onNodeWithText("Add as Disabled Watch").assertIsNotEnabled()
            state.value = state.value.copy(quickEvaluation = opened.copy(result = "42", type = "int"))
            onNodeWithText("Result · int").assertIsDisplayed()
            onNodeWithText("42").assertIsDisplayed()
            onNodeWithTag("evaluation").saveUiArtifacts("quick-evaluate-dark")
            onNodeWithText("Add to Watches").performClick()
            assertEquals(DebugIntent.AddWatch("count + 1"), commands.last())
            val watch = WatchView("count + 1", "count + 1", "42", false)
            state.value = state.value.copy(watches = listOf(watch))
            onNodeWithText("Focus Existing Watch").assertIsEnabled()
            onNodeWithText("Add to Watches").assertDoesNotExist()
            onNodeWithText("Add as Disabled Watch").assertDoesNotExist()
            onNodeWithTag("evaluation").saveUiArtifacts("focus-watch-dark")
            onNodeWithText("42").assertIsDisplayed()
            dark.value = false
            val field = onNodeWithContentDescription("C# expression")
            field.performTextReplacement("  ")
            onNodeWithText("Add to Watches").assertIsNotEnabled()
            onNodeWithText("Add as Disabled Watch").assertIsNotEnabled()
            field.performTextReplacement("  count + 2  ")
            onNodeWithText("Add to Watches").performClick()
            assertEquals(DebugIntent.AddWatch("count + 2"), commands.last())
            field.performTextReplacement("missing")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.EvaluateExpression("missing"), commands.last())
            val error = QuickEvaluation("missing", error = "Unknown name")
            state.value = state.value.copy(quickEvaluation = error)
            onNodeWithText("Unknown name").assertIsDisplayed()
            onNodeWithTag("evaluation").saveUiArtifacts("quick-evaluate-light")
            onNodeWithText("Close").performClick()
            assertEquals(DebugIntent.CloseQuickEvaluate, commands.last())
        }

    @Test
    fun quickEvaluateCanSaveADisabledWatchBeforeOrAfterEvaluationWithoutRunningIt() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val watched = mutableStateOf(emptySet<String>())
            val result = QuickEvaluation("data.Next", result = "1", type = "int")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(
                        Modifier
                            .width(Dimensions.dialogNewProjectWidth.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("saveDisabled"),
                    ) {
                        QuickEvaluateContent(result, commands::add, watched.value) { error("Unexpected navigation") }
                    }
                }
            }
            val save = onNodeWithText("Add as Disabled Watch")
            onNodeWithTag("saveDisabled").saveUiArtifacts("quick-evaluate-wide")
            save.assertIsDisplayed().performClick()
            assertEquals(DebugIntent.AddWatch("data.Next", enabled = false), commands.single())
            watched.value = setOf("data.Next")
            save.assertDoesNotExist()
            onNodeWithText("Focus Existing Watch").assertIsEnabled()
            onNodeWithText("1").assertIsDisplayed()
            onNodeWithText("Evaluate").assertIsEnabled()
            onNodeWithContentDescription("C# expression").performTextReplacement("  expensive()  ")
            onNodeWithText("1").assertDoesNotExist()
            save.assertIsEnabled().requestFocus().performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.AddWatch("expensive()", enabled = false), commands.last())
            assertEquals(2, commands.size)
        }

    @Test
    fun quickEvaluateClosesBeforeFocusingExistingWatchWithoutEvaluatingIt() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val manual =
                WatchView("manual", "data.Next", "42", false, enabled = false, evaluation = WatchEvaluation.COMPLETE)
            val state =
                mutableStateOf(
                    paused.copy(watches = listOf(manual), quickEvaluation = QuickEvaluation("  data.Next  ")),
                )
            val pending = mutableStateOf<String?>(null)
            val panelOpen = mutableStateOf(false)
            var handled = 0
            setContent {
                JetaProgTheme(darkTheme = false) {
                    if (panelOpen.value) {
                        DebugBottomContent(
                            state.value,
                            commands::add,
                            {},
                            {},
                            watchFocusId = pending.value,
                            onWatchFocusHandled = {
                                pending.value = null
                                handled++
                            },
                        )
                    }
                    state.value.quickEvaluation?.let { evaluation ->
                        QuickEvaluateDialog(evaluation, commands::add, setOf(manual.expr)) { expression ->
                            assertEquals(manual.expr, expression)
                            pending.value = manual.id
                            panelOpen.value = true
                        }
                    }
                }
            }
            onNodeWithText("Focus Existing Watch").requestFocus().performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(DebugIntent.CloseQuickEvaluate, commands.single())
            assertEquals(manual.id, pending.value)
            state.value = state.value.copy(quickEvaluation = null)
            onNodeWithText("data.Next").assertIsDisplayed().assertIsFocused()
            onNodeWithText("42").assertIsDisplayed()
            onNodeWithContentDescription("Evaluate watch data.Next automatically").assertIsOff()
            assertEquals(1, handled)
            assertEquals(1, commands.size)
        }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun quickEvaluateNavigatesObjectAndArrayRows() =
        runComposeUiTest {
            val clipboard = DebugClipboard()
            val commands = mutableListOf<DebugIntent>()
            val root = VarView(10, "data", "{Sample}", 0, true, false, VarKind.OBJECT)
            val array = VarView(11, "Values", "{int[2]}", 1, true, false, VarKind.ARRAY)
            val result = QuickEvaluation("data", result = root.value, type = "Sample")
            val rows = mutableStateOf(listOf(root))
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .width(Dimensions.dialogMinWidth.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("tree"),
                    ) {
                        CompositionLocalProvider(LocalClipboard provides clipboard) {
                            QuickEvaluateContent(
                                result.copy(variables = rows.value),
                                commands::add,
                            ) { error("Unexpected navigation") }
                        }
                    }
                }
            }
            onNodeWithText("Result · Sample").assertIsDisplayed()
            onNodeWithText("{Sample}").performClick()
            assertEquals(DebugIntent.ToggleEvaluationVariable(10), commands.single())
            rows.value = listOf(root.copy(expanded = true), array)
            onNodeWithText("Values").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
            assertEquals(DebugIntent.ToggleEvaluationVariable(11), commands.last())
            rows.value =
                listOf(
                    root.copy(expanded = true),
                    array.copy(expanded = true),
                    VarView(0, "[0]", "20", 2, false, false, VarKind.NUMBER),
                    VarView(0, "[1]", "22", 2, false, false, VarKind.NUMBER, evaluateName = "data.Values[1]"),
                )
            onNodeWithText("[0]").assertIsDisplayed()
            onNodeWithText("22").assertIsDisplayed()
            onNodeWithTag("tree").saveUiArtifacts("quick-tree-dark")
            dark.value = false
            onNodeWithTag("tree").saveUiArtifacts("quick-tree-light")
            onNodeWithContentDescription("Copy value of Values", substring = true).performClick()
            onNodeWithText("[0]").performClick().assertIsFocused().performKeyInput {
                withKeyDown(Key.MetaLeft) { pressKey(Key.C) }
            }
            onNodeWithContentDescription("Copy value of [1]", substring = true).performClick()
            onNodeWithText("22").assertIsDisplayed()
            assertEquals(listOf(array.value, "20", "22"), clipboard.writes)
            onNodeWithContentDescription("Copy expression data (", substring = true).performClick()
            onNodeWithContentDescription("Copy expression [0]", substring = true).assertDoesNotExist()
            onNodeWithText("[0]").requestFocus().performKeyInput {
                withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.C) } }
            }
            onNodeWithContentDescription("Copy expression data.Values[1]", substring = true).performClick()
            waitForIdle()
            assertEquals(listOf(array.value, "20", "22", "data", "data.Values[1]"), clipboard.writes)
            assertEquals(2, commands.size)
            onNodeWithText("Values").requestFocus().performKeyInput { pressKey(Key.DirectionLeft) }
            assertEquals(3, commands.size)
            assertEquals(DebugIntent.ToggleEvaluationVariable(11), commands.last())
            onNodeWithContentDescription("C# expression").performTextReplacement("other")
            onNodeWithText("Values").assertDoesNotExist()
        }

    @Test
    fun breakpointGroupsSupportBulkEditingUndoAndStagedRemovalInBothThemes() =
        runComposeUiTest {
            val first = BreakpointView("/src/Cart.kt", 8, true, true, null, hitCount = 3, group = "Checkout")
            val log = BreakpointView("/src/Tax.kt", 4, false, false, null, logMessage = "tax={tax}", group = "Checkout")
            val other = BreakpointView("/src/Cache.kt", 11, true, true, null, group = "Storage")
            val state = DebugUiState(breakpoints = listOf(first, other, log))
            val commands = mutableListOf<DebugIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .width(Dimensions.dialogMinWidth.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("groups"),
                    ) {
                        BreakpointEditor(state, commands::add, {}, dotNetWorkspace = false)
                    }
                }
            }
            onNodeWithText("1/2").assertIsDisplayed()
            onNodeWithContentDescription("Collapse group Storage").performClick()
            onNodeWithTag("groups").saveUiArtifacts("breakpoint-groups-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("groups").saveUiArtifacts("breakpoint-groups-light")
            onNodeWithContentDescription("Hit count for Cart.kt:8").performTextReplacement("0")
            onNodeWithContentDescription("Collapse group Checkout").performClick()
            onNodeWithText("Check Cart.kt:8 in Checkout").assertIsDisplayed()
            onNodeWithText("Apply").assertIsNotEnabled()
            onNodeWithContentDescription("Expand group Checkout").performClick()
            onNodeWithContentDescription("Hit count for Cart.kt:8").performTextReplacement("3")
            onNodeWithContentDescription("Disable all in Checkout").performClick()
            onNodeWithText("Cart.kt:8").assertIsOff()
            onNodeWithText("Tax.kt:4").assertIsOff()
            onNodeWithContentDescription("Enable all in Checkout").performClick()
            onNodeWithText("Cart.kt:8").assertIsOn()
            onNodeWithText("Tax.kt:4").assertIsOn()
            onNodeWithContentDescription("Remove all breakpoints in Checkout").performClick()
            onNodeWithText("2 breakpoints marked for removal").assertIsDisplayed()
            onNodeWithText("Undo").performClick()
            onNodeWithText("Tax.kt:4").assertIsOn()
            onNodeWithContentDescription("Remove all breakpoints in Storage").performClick()
            assertEquals(emptyList(), commands)
            onNodeWithText("Apply").performClick()
            val changes = listOf(first, log.copy(enabled = true))
            assertEquals(DebugIntent.ApplyBreakpoints(changes, emptySet(), setOf(other.id)), commands.single())
        }

    @Test
    fun breakpointGroupsMoveLogpointsAndCreateGroupsOnlyOnApply() =
        runComposeUiTest {
            val log = BreakpointView("/src/Tax.kt", 4, true, false, null, logMessage = "tax={tax}")
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme {
                    BreakpointEditor(DebugUiState(breakpoints = listOf(log)), commands::add, {}, false)
                }
            }
            onNodeWithContentDescription("Move Tax.kt:4 to group").performClick()
            onNodeWithContentDescription("Group").assertIsFocused().performTextReplacement("  Checkout  ")
            onNodeWithText("Move").performClick()
            onNodeWithContentDescription("Collapse group Checkout").performClick()
            onNodeWithText("Tax.kt:4").assertDoesNotExist()
            onNodeWithContentDescription("Expand group Checkout").performClick()
            onNodeWithText("Tax.kt:4").assertIsOn()
            assertEquals(emptyList(), commands)
            onNodeWithText("Apply").performClick()
            val expected = DebugIntent.ApplyBreakpoints(listOf(log.copy(group = "Checkout")), emptySet())
            assertEquals(expected, commands.single())
        }

    @Test
    fun breakpointLinksNavigateBothWaysWithoutTogglingOrResuming() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val root = BreakpointView("/src/Cart.kt", 8, true, true, null, triggerKey = "start")
            val child = BreakpointView("/src/Charge.kt", 12, true, false, null, dependsOn = "start")
            val state = mutableStateOf(paused.copy(breakpoints = listOf(root, child)))
            val opened = mutableListOf<SourceLocation>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    DebugSidePanel(
                        state.value,
                        { error("Unexpected debug action $it") },
                        Modifier.size(300.dp, 424.dp).testTag("breakpoint-links"),
                        onOpenLocation = opened::add,
                    )
                }
            }
            onNodeWithTag("breakpoint-links").saveUiArtifacts("breakpoint-links-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("breakpoint-links").saveUiArtifacts("breakpoint-links-light")
            onNodeWithText("Activates · Charge.kt:12").performClick()
            onNodeWithText("Trigger · Cart.kt:8").requestFocus().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Charge.kt:12").performClick()
            runOnIdle {
                assertEquals(listOf(child.location, root.location, child.location), opened)
                state.value = paused.copy(breakpoints = listOf(root, child, child.copy(line = 19)))
            }
            onNodeWithText("Activates · 2 breakpoints…").performClick()
            onNode(hasText("Charge.kt:19") and hasAnyAncestor(isPopup())).performClick()
            runOnIdle {
                assertEquals(SourceLocation("/src/Charge.kt", 19), opened.last())
                state.value = paused.copy(breakpoints = listOf(child))
            }
            onNodeWithText("Waiting · Missing trigger").assertIsDisplayed()
            onNodeWithText("Trigger · Cart.kt:8").assertDoesNotExist()
        }

    @Test
    fun breakpointGroupsToggleFromTheSidePanelAndKeepUngroupedMarkersVisible() =
        runComposeUiTest {
            val bp = BreakpointView("/src/Cart.kt", 8, true, true, null, group = "Checkout")
            val other = bp.copy(line = 12, group = null)
            val state = DebugUiState(breakpoints = listOf(bp, other))
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme {
                    DebugSidePanel(state, commands::add, Modifier.size(300.dp, 600.dp).testTag("group-panel"))
                }
            }
            onNodeWithTag("group-panel").saveUiArtifacts("breakpoint-group-panel")
            onNodeWithContentDescription("Collapse group Checkout").performClick()
            onNodeWithText("Cart.kt:8").assertDoesNotExist()
            onNodeWithText("Cart.kt:12").assertIsDisplayed()
            onNodeWithContentDescription("Disable all in Checkout").performClick()
            assertEquals(DebugIntent.SetBreakpointGroupEnabled("Checkout", false), commands.single())
        }

    @Test
    fun breakpointDialogLabelsTemporaryStopsAndPreservesTheirLifetime() =
        runComposeUiTest {
            val marker = BreakpointView("/demo/Main.kt", 4, true, false, null, temporaryId = "once")
            val state = DebugUiState(breakpoints = listOf(marker))
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme {
                    BreakpointEditor(state, commands::add, {}, dotNetWorkspace = false)
                }
            }
            onNodeWithText("Temporary · Removed on first hit").assertIsDisplayed()
            onNodeWithText("Main.kt:4").performClick()
            onNodeWithText("Apply").performClick()
            val expected = DebugIntent.ApplyBreakpoints(listOf(marker.copy(enabled = false)), emptySet())
            assertEquals(expected, commands.single())
        }

    @Test
    fun hitCountEditorRejectsInvalidInputAndPreservesOtherSettings() =
        runComposeUiTest {
            val marker = BreakpointView("/demo/Main.kt", 10, true, false, null, temporaryId = "once", hitCount = 3)
            val state = DebugUiState(breakpoints = listOf(marker))
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme {
                    BreakpointEditor(state, commands::add, {}, dotNetWorkspace = false)
                }
            }
            onNodeWithText("Temporary · Removed after pause").assertIsDisplayed()
            val field = onNodeWithContentDescription("Hit count for Main.kt:10")
            field.performTextReplacement("2147483648")
            onNodeWithText("Apply").assertIsNotEnabled()
            field.performTextReplacement("7")
            onNodeWithText("Main.kt:10").performClick()
            onNodeWithText("Apply").performClick()
            val edited = marker.copy(enabled = false, hitCount = 7)
            assertEquals(DebugIntent.ApplyBreakpoints(listOf(edited), emptySet()), commands.single())
        }

    @Test
    fun logMessageEditorShowsUnsupportedAdapterAndRejectsAnEmptyTemplate() =
        runComposeUiTest {
            val error = "The adapter does not support logpoints."
            val log = BreakpointView("/demo/Main.kt", 10, true, false, null, error, "Count {count}")
            val state = DebugUiState(status = DebugStatus.RUNNING, breakpoints = listOf(log))
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme {
                    BreakpointEditor(state, commands::add, {}, dotNetWorkspace = false)
                }
            }
            onNodeWithText(error).assertIsDisplayed()
            val field = onNodeWithContentDescription("Log message for Main.kt:10")
            field.performTextReplacement(" ")
            onNodeWithText("Apply").assertIsNotEnabled()
            field.performTextReplacement("Now {count}")
            onNodeWithText("Apply").performClick()
            val edited = log.copy(logMessage = "Now {count}")
            assertEquals(DebugIntent.ApplyBreakpoints(listOf(edited), emptySet()), commands.single())
        }

    @Test
    fun editCSharpConditionAndExceptionFilters() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val line = BreakpointView("/demo/Worker.cs", 15, true, false, null)
            val state = DebugUiState(breakpoints = listOf(line))
            val dark = mutableStateOf(true)
            var dismissals = 0
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .width(Dimensions.dialogMinWidth.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("breakpoint-editor"),
                    ) {
                        BreakpointEditor(state, commands::add, { dismissals++ }, dotNetWorkspace = true)
                    }
                }
            }
            onNodeWithContentDescription("Condition for Worker.cs:15").performTextReplacement("count > 10")
            onNodeWithText("All thrown exceptions").performClick()
            onNodeWithTag("breakpoint-editor").saveUiArtifacts("dotnet-breakpoints-dark")
            dark.value = false
            onNodeWithText("User-unhandled exceptions").performClick()
            onNodeWithTag("breakpoint-editor").saveUiArtifacts("dotnet-breakpoints-light")
            onNodeWithText("Apply").performClick()
            val expected =
                DebugIntent.ApplyBreakpoints(
                    listOf(line.copy(condition = "count > 10")),
                    DotNetExceptionFilter.entries.toSet(),
                )
            assertEquals(expected, commands.single())
            assertEquals(1, dismissals)
        }

    @Test
    fun duplicateFeedbackTracksTheTrimmedInputAndTheCurrentSavedExpressions() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val watches = mutableStateOf(paused.watches)
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogNewProjectWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("duplicates"),
                    ) {
                        DebugBottomContent(paused.copy(watches = watches.value), commands::add, {}, {})
                    }
                }
            }
            val field = onNodeWithContentDescription("Watch expression")
            val add = onNodeWithContentDescription("Add watch")
            val options = onNodeWithContentDescription("Add watch options")
            val notice = onNodeWithText("Already in Watches")
            field.requestFocus().performTextReplacement("  batch.size  ")
            field.assertIsFocused().assertTextEquals("  batch.size  ")
            notice.assertIsDisplayed()
            add.assertIsNotEnabled()
            options.assertIsNotEnabled()
            onNodeWithTag("duplicates").saveUiArtifacts("duplicate-watch-dark")
            dark.value = false
            onNodeWithTag("duplicates").saveUiArtifacts("duplicate-watch-light")
            field.performTextReplacement("batch.Size")
            notice.assertDoesNotExist()
            options.assertIsEnabled()
            field.performTextReplacement("batch.size")
            notice.assertIsDisplayed()
            watches.value = emptyList()
            notice.assertDoesNotExist()
            add.assertIsEnabled()
            watches.value = paused.watches
            notice.assertIsDisplayed()
            field.performKeyInput { pressKey(Key.Escape) }
            notice.assertDoesNotExist()
            add.assertIsNotEnabled()
            assertEquals(emptyList<DebugIntent>(), commands)
        }

    @Test
    fun duplicateNavigationFocusesOffscreenRootsAndLeavesExpandedChildrenAndDisabledResultsIntact() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val root = VarView(10, "data", "{Sample}", 0, true, true, VarKind.OBJECT)
            val children = List(25) { VarView(0, "item$it", "$it", 1, false, false, VarKind.NUMBER) }
            val tree = WatchView("object", "data", root.value, false, listOf(root) + children)
            val manual =
                WatchView("manual", "data.Next", "42", false, enabled = false, evaluation = WatchEvaluation.COMPLETE)
            val state = paused.copy(watches = listOf(tree, manual))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)) {
                        DebugBottomContent(state, commands::add, {}, {})
                    }
                }
            }
            val field = onNodeWithContentDescription("Watch expression")
            onNodeWithText("data.Next").assertDoesNotExist()
            field.requestFocus().performTextReplacement(" data.Next ")
            onNodeWithText("Focus watch").performClick()
            onNodeWithText("Already in Watches").assertDoesNotExist()
            onNodeWithText("data.Next").assertIsDisplayed().assertIsFocused()
            onNodeWithContentDescription("Evaluate watch data.Next automatically").assertIsOff()
            onNodeWithText("42").assertIsDisplayed()
            field.requestFocus().performTextReplacement("data")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("data").assertIsDisplayed().assertIsFocused()
            onNodeWithText("item0").assertIsDisplayed()
            field.requestFocus().performTextReplacement("data.Next")
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.NumPadEnter) } }
            onNodeWithText("data.Next").assertIsFocused()
            assertEquals(emptyList<DebugIntent>(), commands)
        }

    @Test
    fun watchMenuAddsOnlyTheChosenModeAndEscapeKeepsTheDraft() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground),
                    ) {
                        DebugBottomContent(paused, commands::add, {}, {})
                    }
                }
            }
            val field = onNodeWithContentDescription("Watch expression")
            val options = onNodeWithContentDescription("Add watch options")
            val enabled = onNodeWithText("Add Enabled Watch")
            val disabled = onNodeWithText("Add Disabled Watch")
            val popup = onNode(isRoot() and hasAnyDescendant(hasText("Add Disabled Watch")))
            options.assertIsNotEnabled()
            field.requestFocus().performTextReplacement("   ")
            options.assertIsNotEnabled()
            field.performTextReplacement("  data.Next  ")
            options.assertIsEnabled().performClick()
            enabled.assertIsDisplayed()
            disabled.assertIsDisplayed()
            popup.saveUiArtifacts("watch-menu-dark")
            disabled.performClick()
            assertEquals(DebugIntent.AddWatch("data.Next", enabled = false), commands.single())
            disabled.assertDoesNotExist()
            field.assertIsFocused()
            options.assertIsNotEnabled()

            dark.value = false
            field.performTextReplacement("count")
            // Move the pointer off the last clicked row before testing keyboard navigation.
            field.performMouseInput { moveTo(center) }
            options.requestFocus().performKeyInput { pressKey(Key.DirectionUp) }
            disabled.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            disabled.assertDoesNotExist()
            field.assertTextEquals("count")
            assertEquals(1, commands.size)
            options.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            enabled.assertIsSelected().assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            disabled.assertIsFocused()
            onNodeWithText("Add watch options").assertDoesNotExist()
            popup.saveUiArtifacts("watch-menu-light")
            disabled.performKeyInput { pressKey(Key.DirectionUp) }
            enabled.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            enabled.assertDoesNotExist()
            assertEquals(DebugIntent.AddWatch("count"), commands.last())
            assertEquals(2, commands.size)
            field.assertIsFocused()
            options.assertIsNotEnabled()
        }

    @Test
    fun shiftEnterAddsDisabledWatchesAndKeepsTheInputReadyForAnotherExpression() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DebugBottomContent(paused, commands::add, {}, {})
                }
            }
            val field = onNodeWithContentDescription("Watch expression")
            val add = onNodeWithContentDescription("Add watch")
            field.requestFocus().performTextReplacement("  ")
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            add.assertIsNotEnabled()
            field.performTextReplacement("  report.Total()  ")
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            assertEquals(DebugIntent.AddWatch("report.Total()", enabled = false), commands.single())
            field.assertIsFocused()
            add.assertIsNotEnabled()
            onNodeWithText("Shift+Enter", substring = true).assertIsDisplayed()

            field.performTextReplacement("data.Next")
            field.performKeyInput { withKeyDown(Key.ShiftRight) { pressKey(Key.NumPadEnter) } }
            assertEquals(DebugIntent.AddWatch("data.Next", enabled = false), commands.last())
            field.performTextReplacement("count")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.AddWatch("count"), commands.last())
            field.performTextReplacement("index")
            field.performKeyInput { pressKey(Key.NumPadEnter) }
            assertEquals(DebugIntent.AddWatch("index"), commands.last())
            field.performTextReplacement("size")
            add.performClick()
            assertEquals(DebugIntent.AddWatch("size"), commands.last())
            assertEquals(5, commands.size)
        }

    @Test
    fun keyboardMovesOnlyWatchRootsAndKeepsFocusWithTheExpression() =
        runComposeUiTest {
            val watches = mutableStateOf(paused.watches)
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DebugBottomContent(paused.copy(watches = watches.value), commands::add, {}, {})
                }
            }
            val row = onNodeWithText("batch.size")
            row.requestFocus().performKeyInput {
                withKeyDown(Key.AltLeft) {
                    pressKey(Key.DirectionUp)
                    pressKey(Key.DirectionDown)
                }
            }
            assertEquals(DebugIntent.MoveWatch("count", "next"), commands.single())
            watches.value = paused.watches.reversed()
            waitForIdle()
            row.assertIsFocused().performKeyInput {
                withKeyDown(Key.AltLeft) {
                    pressKey(Key.DirectionDown)
                    pressKey(Key.DirectionUp)
                }
            }
            assertEquals(2, commands.size)
            assertEquals(DebugIntent.MoveWatch("count", "next"), commands.last())
            onNodeWithText("batch").requestFocus().performKeyInput {
                withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) }
            }
            assertEquals(2, commands.size)
        }

    @Test
    fun draggingAcrossAnExpandedWatchMovesTheWholeGroupOnlyOnDrop() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val root = VarView(10, "data", "{Sample}", 0, true, true, VarKind.OBJECT)
            val child = VarView(0, "Count", "2", 1, false, false, VarKind.NUMBER)
            val watch = WatchView("data", "data", root.value, false, listOf(root, child))
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("reorder"),
                    ) {
                        DebugBottomContent(paused.copy(watches = listOf(watch) + paused.watches), commands::add, {}, {})
                    }
                }
            }
            val start = onNodeWithContentDescription("Reorder watch queue.first()")
            val source = start.fetchSemanticsNode().boundsInRoot.center
            val target = onNodeWithText("Count").fetchSemanticsNode().boundsInRoot.center
            start.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center + (target - source))
            }
            waitForIdle()
            assertEquals(emptyList(), commands)
            onNodeWithTag("reorder").saveUiArtifacts("watch-drag-dark")
            start.performMouseInput { release() }
            waitForIdle()
            assertEquals(DebugIntent.MoveWatch("next", "data"), commands.single())
            dark.value = false
            onNodeWithTag("reorder").saveUiArtifacts("watch-order-light")
            onNodeWithContentDescription("Reorder watch Count").assertDoesNotExist()
            val data = onNodeWithContentDescription("Reorder watch data")
            val onStartY =
                data
                    .fetchSemanticsNode()
                    .boundsInRoot.center.y
            data.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center.copy(y = source.y - onStartY + center.y))
                release()
            }
            waitForIdle()
            assertEquals(2, commands.size)
            assertEquals(DebugIntent.MoveWatch("data", "next"), commands.last())
        }

    @Test
    fun watchDragScrollsPastTheSourceAndCancelsOutsideTheList() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val watches = List(20) { WatchView("w$it", "w$it", "$it", false) }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    WatchList(
                        watches,
                        commands::add,
                        Modifier.size(Dimensions.dialogMinWidth.dp, (Dimensions.treeNodeHeight * 4).dp).testTag("list"),
                        canRefresh = false,
                    )
                }
            }
            val list = onNodeWithTag("list")
            val grip = onNodeWithContentDescription("Reorder watch w0").fetchSemanticsNode().boundsInRoot.center
            val start = grip - list.fetchSemanticsNode().boundsInRoot.topLeft
            list.performMouseInput {
                updatePointerTo(start)
                press()
                moveTo(center)
                moveTo(center.copy(x = -center.x))
                release()
            }
            waitForIdle()
            assertEquals(emptyList(), commands)
            list.performMouseInput {
                updatePointerTo(start)
                press()
                moveTo(bottomCenter)
            }
            mainClock.advanceTimeBy(2_000)
            onNodeWithText("w19").assertIsDisplayed()
            list.performMouseInput { release() }
            waitForIdle()
            assertEquals(DebugIntent.MoveWatch("w0", "w19"), commands.single())
        }

    @Test
    fun watchEditingValidatesAndCommitsOnlyOnEnterOrSave() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("editing"),
                    ) {
                        DebugBottomContent(paused, commands::add, {}, {})
                    }
                }
            }
            onNodeWithText("batch.size").requestFocus().performKeyInput { pressKey(Key.F2) }
            val field = onNodeWithContentDescription("Edit watch expression")
            field.assertIsFocused().assertTextEquals("batch.size")
            field.performTextReplacement("  ")
            onNodeWithContentDescription("Save watch").assertIsNotEnabled()
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Enter a watch expression").assertIsDisplayed()
            field.performTextReplacement(" queue.first() ")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Already in Watches").assertIsDisplayed()
            onNodeWithTag("editing").saveUiArtifacts("edit-watch-dark")
            dark.value = false
            field.performTextReplacement("  batch.size + 1  ")
            onNodeWithTag("editing").saveUiArtifacts("edit-watch-light")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.EditWatch("count", "batch.size + 1"), commands.single())
            field.assertDoesNotExist()
            onNodeWithContentDescription("Edit watch queue.first() (F2)").performClick()
            field.performTextReplacement("queue.last()")
            onNodeWithContentDescription("Save watch").performClick()
            assertEquals(DebugIntent.EditWatch("next", "queue.last()"), commands.last())
            assertEquals(2, commands.size)
            field.assertDoesNotExist()
            // Leave the previous button so its tooltip clears the row above.
            onNodeWithTag("editing").performMouseInput { moveTo(center) }
            waitForIdle()
            onNodeWithContentDescription("Edit watch batch.size (F2)").performClick()
            onNodeWithContentDescription("Edit watch expression").assertIsFocused().performTextReplacement("discarded")
            onNodeWithContentDescription("Watch expression").requestFocus()
            field.assertDoesNotExist()
            assertEquals(2, commands.size)
        }

    @Test
    fun doubleClickEditsTheWatchWithoutExpandingAndEscapeRestoresItsTree() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val root = VarView(10, "data", "{Sample}", 0, true, true, VarKind.OBJECT)
            val child = VarView(0, "Count", "2", 1, false, false, VarKind.NUMBER)
            val watch = WatchView("data", "data", root.value, false, listOf(root, child))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DebugBottomContent(paused.copy(watches = listOf(watch)), commands::add, {}, {})
                }
            }
            onNodeWithText("data").performMouseInput { doubleClick() }
            val field = onNodeWithContentDescription("Edit watch expression")
            field.assertIsFocused().assertTextEquals("data")
            onNodeWithText("Count").assertDoesNotExist()
            field.performTextReplacement("replacement")
            field.performKeyInput { pressKey(Key.Escape) }
            field.assertDoesNotExist()
            onNodeWithText("Count").assertIsDisplayed()
            onNodeWithText("data").requestFocus().performKeyInput { pressKey(Key.F2) }
            onNodeWithContentDescription("Cancel watch edit").requestFocus().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Count").assertIsDisplayed()
            assertEquals(emptyList(), commands)
        }

    @Test
    fun variableActionsUseAdapterNamesAndFocusSavedWatchesWithoutChangingThem() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val local = paused.variables.first().copy(evaluateName = "batch")
            val member = paused.variables[1].copy(evaluateName = "batch.size")
            val unnamed = paused.variables[2].copy(evaluateName = " ")
            val child = member.copy(evaluateName = "queue[0].size")
            val root = local.copy(name = "queue[0]", evaluateName = "queue[0]")
            val watch =
                WatchView(
                    "first",
                    "queue[0]",
                    root.value,
                    false,
                    listOf(root, child),
                    evaluation = WatchEvaluation.COMPLETE,
                )
            val saved = WatchView("manual", "batch.size", "—", false, enabled = false)
            val state =
                mutableStateOf(paused.copy(variables = listOf(local, member, unnamed), watches = listOf(watch, saved)))
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("variable-actions"),
                    ) {
                        DebugBottomContent(state.value, commands::add, {}, {})
                    }
                }
            }
            onNodeWithContentDescription("Add message to Watches").assertDoesNotExist()
            onNodeWithContentDescription("Add size to Watches").assertDoesNotExist()
            onNodeWithContentDescription("Add batch.size to Watches").assertDoesNotExist()
            onNodeWithContentDescription("Add watch options for batch.size").assertDoesNotExist()
            onNodeWithContentDescription("Add watch options for message").assertDoesNotExist()
            onNodeWithTag("variable-actions").saveUiArtifacts("add-variable-dark")
            val add = onNodeWithContentDescription("Add batch to Watches")
            add.performClick()
            onNodeWithContentDescription("Add queue[0].size to Watches").requestFocus().performKeyInput {
                pressKey(Key.Enter)
            }
            assertEquals(
                listOf<DebugIntent>(DebugIntent.AddVariableWatch(local), DebugIntent.AddVariableWatch(child)),
                commands,
            )
            dark.value = false
            onNodeWithContentDescription("Focus existing watch batch.size").performClick()
            onNodeWithText("batch.size").assertIsFocused()
            onNodeWithContentDescription("Evaluate watch batch.size automatically").assertIsOff()
            onNodeWithTag("variable-actions").saveUiArtifacts("add-variable-light")
            val options = onNodeWithContentDescription("Add watch options for batch")
            options.performClick()
            onNodeWithText("Add Disabled Watch").performClick()
            assertEquals(DebugIntent.AddVariableWatch(local, enabled = false), commands.last())
            val childOptions = onNodeWithContentDescription("Add watch options for queue[0].size")
            childOptions.requestFocus().performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Add Disabled Watch").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.AddVariableWatch(child, enabled = false), commands.last())
            options.performClick()
            state.value = state.value.copy(pendingCommand = "Stepping…")
            add.assertIsNotEnabled()
            options.assertIsNotEnabled()
            childOptions.assertIsNotEnabled()
            onNodeWithText("Add Disabled Watch").assertDoesNotExist()
            assertEquals(4, commands.size)
        }

    @Test
    fun replacingAVariableClosesItsWatchMenuWithoutSavingAnotherExpression() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val item = paused.variables[1].copy(evaluateName = "first.size")
            val row = mutableStateOf(item)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DebugBottomContent(paused.copy(variables = listOf(row.value)), commands::add, {}, {})
                }
            }
            onNodeWithContentDescription("Add watch options for first.size").performClick()
            val disabled = onNodeWithText("Add Disabled Watch")
            disabled.assertIsDisplayed()
            row.value = item.copy(evaluateName = "second.size")
            onNodeWithContentDescription("Add watch options for second.size").assertIsEnabled()
            disabled.assertDoesNotExist()
            assertEquals(emptyList(), commands)
        }

    @Test
    fun quickEvaluateAddsAnArrayElementAndNavigatesWhenAlreadyWatched() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val focused = mutableListOf<String>()
            val watched = mutableStateOf(emptySet<String>())
            val root = VarView(8, "items", "{int[1]}", 0, true, true, VarKind.ARRAY)
            val item = VarView(0, "[0]", "42", 1, false, false, VarKind.NUMBER, evaluateName = "items[0]")
            val evaluation = QuickEvaluation("items", result = root.value, variables = listOf(root, item))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    QuickEvaluateDialog(evaluation, commands::add, watched.value, onFocusWatch = focused::add)
                }
            }
            onNodeWithContentDescription("Add items to Watches").assertDoesNotExist()
            onNodeWithContentDescription("Add items[0] to Watches").performClick()
            assertEquals(DebugIntent.AddVariableWatch(item), commands.single())
            val options = onNodeWithContentDescription("Add watch options for items[0]")
            options.performClick()
            onNodeWithText("Add Disabled Watch").performClick()
            assertEquals(DebugIntent.AddVariableWatch(item, enabled = false), commands.last())
            watched.value = setOf("items[0]")
            options.assertDoesNotExist()
            onNodeWithText("42").assertIsDisplayed()
            onNodeWithContentDescription("Focus existing watch items[0]").performClick()
            assertEquals(listOf("items[0]"), focused)
            assertEquals(DebugIntent.CloseQuickEvaluate, commands.last())
            assertEquals(3, commands.size)
        }

    @OptIn(ExperimentalComposeUiApi::class)
    private class DebugClipboard(
        var busy: Boolean = false,
    ) : Clipboard {
        val writes = mutableListOf<String>()

        @Deprecated("Use awtClipboard")
        override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("debugger")

        override suspend fun getClipEntry(): ClipEntry? = null

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            check(!busy)
            val data = checkNotNull(clipEntry?.asAwtTransferable)
            writes += data.getTransferData(DataFlavor.stringFlavor) as String
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun copyUsesTheFocusedVariableOrWatchChildAndLeavesTheTreeIntact() =
        runComposeUiTest {
            val clipboard = DebugClipboard()
            val commands = mutableListOf<DebugIntent>()
            val text = "  λ\r\n$long\n東京  "
            val root = VarView(10, "data", "{Sample}", 0, true, true, VarKind.OBJECT)
            val child = VarView(0, "size", "17", 1, false, false, VarKind.NUMBER)
            val watch =
                WatchView(
                    "object",
                    "data",
                    root.value,
                    false,
                    listOf(root, child),
                    evaluation = WatchEvaluation.COMPLETE,
                )
            val variables = paused.variables.map { if (it.name == "message") it.copy(value = text) else it }
            val state = mutableStateOf(paused.copy(variables = variables, watches = listOf(watch)))
            val dark = mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    JetaProgTheme(darkTheme = dark.value) {
                        Box(
                            Modifier
                                .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                                .background(LocalIntelliJColors.current.toolWindowBackground)
                                .testTag("variables"),
                        ) {
                            DebugBottomContent(state.value, commands::add, {}, {})
                        }
                    }
                }
            }
            onNodeWithContentDescription("Copy value of data", substring = true).assertDoesNotExist()
            onNodeWithContentDescription("Copy value of message", substring = true).performClick()
            onNode(hasText("size") and hasText("128")).performClick().assertIsFocused().performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.C) }
            }
            onNodeWithTag("variables").saveUiArtifacts("copy-variable-dark")
            dark.value = false
            val property = onNode(hasText("size") and hasText("17"))
            property.requestFocus().performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.C) } }
            property.assertIsFocused()
            onNodeWithTag("variables").saveUiArtifacts("copy-variable-light")
            assertEquals(listOf(text, "128", "17"), clipboard.writes)
            val batch = variables.first()
            for (row in listOf(batch.copy(loading = true), batch.copy(failure = "Unavailable"))) {
                state.value = state.value.copy(variables = listOf(row))
                onNodeWithContentDescription("Copy value of batch", substring = true).performClick()
            }
            waitForIdle()
            assertEquals(listOf(text, "128", "17", batch.value, batch.value), clipboard.writes)
            assertEquals(emptyList(), commands)
        }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun copyExpressionUsesTheExactPathAndWorksWithoutAWatchResult() =
        runComposeUiTest {
            val clipboard = DebugClipboard(busy = true)
            val commands = mutableListOf<DebugIntent>()
            val local =
                VarView(0, "City", "London", 0, false, false, VarKind.STRING, evaluateName = "customer.Address.City")
            val group = local.copy(name = "Group", evaluateName = " ")
            val root = VarView(11, "order", "{Order}", 0, true, true, VarKind.OBJECT)
            val child = local.copy(depth = 1, value = "Paris", evaluateName = "order.Addresses[0].City")
            val tree =
                WatchView(
                    "tree",
                    "order",
                    root.value,
                    false,
                    listOf(root, child),
                    evaluation = WatchEvaluation.COMPLETE,
                )
            val manual = WatchView("manual", "data.Next", "—", false, enabled = false)
            val failed = WatchView("failed", "missing()", "Unknown name", true, evaluation = WatchEvaluation.COMPLETE)
            val state = paused.copy(variables = listOf(local, group), watches = listOf(tree, manual, failed))
            val dark = mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    JetaProgTheme(darkTheme = dark.value) {
                        Box(
                            Modifier
                                .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                                .background(LocalIntelliJColors.current.toolWindowBackground)
                                .testTag("expressions"),
                        ) {
                            DebugBottomContent(state, commands::add, {}, {})
                        }
                    }
                }
            }
            onNodeWithTag("expressions").saveUiArtifacts("copy-expression-dark")
            onNodeWithContentDescription("Copy expression Group", substring = true).assertDoesNotExist()
            val button = onNodeWithContentDescription("Copy expression customer.Address.City", substring = true)
            button.performClick()
            val retry = onNodeWithContentDescription("Clipboard busy. Retry copying expression customer.Address.City")
            retry.assertIsDisplayed()
            assertEquals(emptyList(), clipboard.writes)
            clipboard.busy = false
            retry.performClick()
            button.assertIsDisplayed()
            val property = onNode(hasText("City") and hasText("Paris"))
            property.requestFocus().performKeyInput {
                withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.C) } }
            }
            property.assertIsFocused()
            dark.value = false
            onNodeWithTag("expressions").saveUiArtifacts("copy-expression-light")
            onNodeWithText("data.Next").requestFocus().performKeyInput {
                withKeyDown(Key.MetaLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.C) } }
            }
            onNodeWithContentDescription("Copy expression missing()", substring = true).performClick()
            onNodeWithContentDescription("Copy watch value missing()", substring = true).assertIsNotEnabled()
            onNodeWithContentDescription("Evaluate watch data.Next automatically").assertIsOff()
            assertEquals(
                listOf("customer.Address.City", "order.Addresses[0].City", "data.Next", "missing()"),
                clipboard.writes,
            )
            assertEquals(emptyList(), commands)
        }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun copyUsesTheFullCachedValueWithoutRunningOrExpandingTheWatch() =
        runComposeUiTest {
            val clipboard = DebugClipboard(busy = true)
            val writes = clipboard.writes
            val commands = mutableListOf<DebugIntent>()
            val text = "  λ\r\n$long\n東京  "
            val manual =
                WatchView("manual", "note", text, false, enabled = false, evaluation = WatchEvaluation.COMPLETE)
            val root = VarView(10, "data", "{Sample}", 0, true, true, VarKind.OBJECT)
            val child = VarView(0, "Count", "17", 1, false, false, VarKind.NUMBER)
            val tree =
                WatchView(
                    "object",
                    "data",
                    root.value,
                    false,
                    listOf(root, child),
                    evaluation = WatchEvaluation.COMPLETE,
                )
            val state = mutableStateOf(paused.copy(watches = listOf(manual, tree)))
            val dark = mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    JetaProgTheme(darkTheme = dark.value) {
                        Box(
                            Modifier
                                .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                                .background(LocalIntelliJColors.current.toolWindowBackground)
                                .testTag("copy"),
                        ) {
                            DebugBottomContent(state.value, commands::add, {}, {})
                        }
                    }
                }
            }
            val button = onNodeWithContentDescription("Copy watch value note", substring = true)
            button.assertIsEnabled().performClick()
            val retry = onNodeWithContentDescription("Clipboard busy. Retry copying note")
            retry.assertIsDisplayed()
            assertEquals(emptyList(), writes)
            clipboard.busy = false
            retry.performClick()
            button.assertIsDisplayed()
            onNodeWithTag("copy").saveUiArtifacts("copy-watch-dark")
            assertEquals(listOf(text), writes)
            onNodeWithContentDescription("Evaluate watch note automatically").assertIsOff()
            val row = onNodeWithText("data")
            row.requestFocus().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
            row.assertIsFocused()
            onNodeWithText("Count").assertIsDisplayed()
            assertEquals(listOf(text, root.value), writes)
            dark.value = false
            state.value = paused.copy(watches = listOf(manual.copy(value = "new"), tree))
            onNodeWithText("note").requestFocus().performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.C) } }
            onNodeWithTag("copy").saveUiArtifacts("copy-watch-light")
            assertEquals(listOf(text, root.value, "new"), writes)
            for (unavailable in listOf(
                manual.copy(error = true, value = "Unknown name"),
                manual.copy(evaluation = WatchEvaluation.PENDING, value = "Evaluating…"),
                manual.copy(evaluation = WatchEvaluation.IDLE, value = "—", enabled = true),
            )) {
                state.value = paused.copy(watches = listOf(unavailable))
                button.assertIsNotEnabled()
                onNodeWithText("note").requestFocus().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
            }
            waitForIdle()
            assertEquals(3, writes.size)
            assertEquals(emptyList(), commands)
        }

    @Test
    fun refreshIsAvailableForDisabledWatchesOnlyWhenReadyAndShowsTheOneTimeResult() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val disabled = WatchView("slow", "report.Total()", "—", false, enabled = false)
            val state = mutableStateOf(paused.copy(watches = listOf(disabled) + paused.watches))
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("refresh"),
                    ) {
                        DebugBottomContent(state.value, commands::add, {}, {})
                    }
                }
            }
            val button = onNodeWithContentDescription("Refresh watch report.Total()")
            button.assertIsEnabled().performClick()
            assertEquals(DebugIntent.RefreshWatch("slow"), commands.single())
            val pending = disabled.copy(evaluation = WatchEvaluation.PENDING, value = "Evaluating…")
            state.value = paused.copy(watches = listOf(pending) + paused.watches)
            button.assertIsNotEnabled()
            onNodeWithText("Evaluating…").assertIsDisplayed()
            onNodeWithContentDescription("Refresh watch batch.size").assertIsEnabled()
            val result = disabled.copy(evaluation = WatchEvaluation.COMPLETE, value = "42")
            state.value = paused.copy(watches = listOf(result) + paused.watches)
            onNodeWithContentDescription("Evaluate watch report.Total() automatically").assertIsOff()
            onNodeWithText("42").assertIsDisplayed()
            onNodeWithTag("refresh").saveUiArtifacts("refresh-watch-dark")
            dark.value = false
            onNodeWithTag("refresh").saveUiArtifacts("refresh-watch-light")
            button.requestFocus().performKeyInput { pressKey(Key.Enter) }
            assertEquals(List<DebugIntent>(2) { DebugIntent.RefreshWatch("slow") }, commands)
            state.value = state.value.copy(pendingCommand = "Stepping…")
            button.assertIsNotEnabled()
            state.value = state.value.copy(pendingCommand = null, selectedFrameId = null)
            button.assertIsNotEnabled()
        }

    @Test
    fun watchRowsExpandByMouseAndKeyboardAndKeepRemovalOnTheRoot() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val root = VarView(10, "data", "{Sample}", 0, true, false, VarKind.OBJECT)
            val array = VarView(11, "Values", "{int[2]}", 1, true, false, VarKind.ARRAY)
            val watch = WatchView("data", "data", root.value, false, listOf(root))
            val current = mutableStateOf(watch)
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(Dimensions.dialogSettingsWidth.dp, Dimensions.popupListMaxHeight.dp)
                            .background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("watches"),
                    ) {
                        val state = paused.copy(watches = listOf(current.value) + paused.watches)
                        DebugBottomContent(state, commands::add, {}, {})
                    }
                }
            }
            onNodeWithText("data").performClick()
            // The root waits for the double-click interval before expanding.
            mainClock.advanceTimeUntil(1_000) { commands.isNotEmpty() }
            assertEquals(DebugIntent.ToggleWatchVariable("data", 10), commands.single())
            val opened = root.copy(expanded = true)
            current.value = watch.copy(variables = listOf(opened, array))
            onNodeWithText("Values").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
            assertEquals(DebugIntent.ToggleWatchVariable("data", 11), commands.last())
            current.value =
                watch.copy(
                    variables =
                        listOf(
                            opened,
                            array.copy(expanded = true),
                            VarView(0, "[0]", "20", 2, false, false, VarKind.NUMBER),
                            VarView(0, "[1]", "22", 2, false, false, VarKind.NUMBER),
                        ),
                )
            onNodeWithText("[1]").assertIsDisplayed()
            onNodeWithText("Queue is empty").assertIsDisplayed()
            onNodeWithContentDescription("Remove watch Values").assertDoesNotExist()
            onNodeWithContentDescription("Refresh watch Values").assertDoesNotExist()
            onNodeWithTag("watches").saveUiArtifacts("watch-tree-dark")
            dark.value = false
            onNodeWithTag("watches").saveUiArtifacts("watch-tree-light")
            onNodeWithText("data").requestFocus().performKeyInput { pressKey(Key.DirectionLeft) }
            assertEquals(DebugIntent.ToggleWatchVariable("data", 10), commands.last())
            val checkbox = onNodeWithContentDescription("Evaluate watch data automatically")
            onNodeWithContentDescription("Evaluate watch Values automatically").assertDoesNotExist()
            checkbox.assertIsOn().performClick()
            assertEquals(DebugIntent.SetWatchEnabled("data", false), commands.last())
            current.value = watch.copy(enabled = false, value = "—", variables = emptyList())
            checkbox.assertIsOff()
            onNodeWithText("Values").assertDoesNotExist()
            onNodeWithText("(Disabled)", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("Evaluate watch batch.size automatically").assertIsOn()
            onNodeWithTag("watches").saveUiArtifacts("watch-enabled-light")
            dark.value = true
            onNodeWithTag("watches").saveUiArtifacts("watch-enabled-dark")
            checkbox.requestFocus().performKeyInput { pressKey(Key.Spacebar) }
            assertEquals(DebugIntent.SetWatchEnabled("data", true), commands.last())
            onNodeWithContentDescription("Remove watch data").performClick()
            assertEquals(DebugIntent.RemoveWatch("data"), commands.last())
            assertEquals(6, commands.size)
        }

    @Test
    fun arrowKeysFoldVariablesAndFullValuesAreAvailableOnDemand() =
        runComposeUiTest {
            val commands = mutableListOf<DebugIntent>()
            val state = mutableStateOf(paused)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(
                        Modifier
                            .size(
                                860.dp,
                                230.dp,
                            ).background(LocalIntelliJColors.current.toolWindowBackground)
                            .testTag("panel"),
                    ) {
                        DebugBottomContent(state.value, commands::add, {}, {})
                    }
                }
            }
            onNodeWithTag("panel").saveUiArtifacts("debug-inspect")
            onNodeWithText("batch").requestFocus().performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("entries").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
            assertEquals(listOf<DebugIntent>(DebugIntent.ToggleVariable(10), DebugIntent.ToggleVariable(11)), commands)
            onNodeWithContentDescription("Inspect message").performClick()
            onNodeWithText(long).assertIsDisplayed()
            onNodeWithContentDescription("Close value").performClick()
            onNodeWithContentDescription("Hide inline values").performClick()
            assertEquals(DebugIntent.ToggleInlineValues, commands.last())
            runOnIdle { state.value = paused.copy(pendingCommand = "Stepping…") }
            onNodeWithText("Stepping…").assertIsDisplayed()
            onNodeWithContentDescription("Step over").assertIsNotEnabled()
        }

    @Test
    fun selectingAFrameOpensItsSourceAndRevealsTheNewSelection() =
        runComposeUiTest {
            val state = mutableStateOf(paused)
            var location: SourceLocation? = null
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DebugSidePanel(
                        state.value,
                        dispatch = { intent ->
                            val id = (intent as DebugIntent.SelectFrame).frameId
                            state.value =
                                paused.copy(
                                    selectedFrameId = id,
                                    frames = paused.frames.map { it.copy(isCurrent = it.id == id) },
                                )
                        },
                        modifier = Modifier.size(340.dp, 270.dp).testTag("stack"),
                        onOpenLocation = { location = it },
                    )
                }
            }
            onNodeWithText("readBatch").requestFocus().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("readBatch").assertIsSelected()
            assertEquals(SourceLocation("/src/Stream.kt", 28), location)
            onNodeWithTag("stack").saveUiArtifacts("debug-stack")
        }

    @Test
    fun inlineHintsFollowTheViewportBeyondFourThousandLines() {
        val lines = EditorLineIndex("ignored(id)\r\n".repeat(5000) + "read(id, id, label, third)\r\n")
        val projection = FoldProjection(lines, emptyList())
        val values = mapOf("id" to "42", "label" to "active", "third" to "3")
        val hint = inlineDebugHints(lines, projection, 5000..5005, values).single()
        assertEquals(5000, hint.row)
        assertEquals("read(id, id, label, third)".length, hint.column)
        assertEquals("id = 42  label = active", hint.text)
        val preview = ("x".repeat(159) + "😀").debugPreview()
        assertFalse(preview.dropLast(1).last().isHighSurrogate())
    }
}
