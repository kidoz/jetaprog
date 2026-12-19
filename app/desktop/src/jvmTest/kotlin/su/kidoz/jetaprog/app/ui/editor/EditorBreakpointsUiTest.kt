package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class EditorBreakpointsUiTest {
    private val file = "/project/Checkout.cs"
    private val intents = mutableListOf<DebugIntent>()
    private val markers = controls(DefaultKeymap.getShortcut(RunActions.TOGGLE_BREAKPOINT))

    private fun controls(shortcut: KeyboardShortcut?) =
        EditorBreakpoints(
            file,
            mapOf(
                2 to BreakpointView(file, 2, true, true, "count > 10"),
                3 to BreakpointView(file, 3, false, false, "total > 100"),
                5 to BreakpointView(file, 5, true, false, null, "No executable code"),
            ),
            live = true,
            muted = false,
            shortcut = shortcut,
            dispatch = intents::add,
            showAll = {},
        )

    private val debug =
        EditorDebugInfo(markers.byLine.keys, 2, emptyMap(), false, markers::toggle, breakpoints = markers)

    @Test
    fun foldTestExecutionAndBreakpointTargetsCoexist() =
        runComposeUiTest {
            val fold = FoldRegion(2, 4, false, "method")
            val folded = mutableListOf<FoldRegion>()
            setContent {
                JetaProgTheme {
                    LineNumbers(
                        lineCount = 5,
                        currentLine = 2,
                        scrollState = ScrollState(0),
                        foldRegions = listOf(fold),
                        onToggleFold = folded::add,
                        executionLine = 2,
                        testTargets = mapOf(2 to "test"),
                        breakpoints = markers,
                        onToggleBreakpoint = markers::toggle,
                    )
                }
            }
            onNodeWithContentDescription("Execution line").assertIsDisplayed()
            onNodeWithContentDescription("Run or debug test").assertIsDisplayed()
            onNodeWithContentDescription("Disable conditional breakpoint on line 2").performMouseInput { click() }
            runOnIdle {
                assertTrue(folded.isEmpty())
                assertEquals(listOf<DebugIntent>(DebugIntent.ToggleLineBreakpoint(file, 2)), intents)
            }
            onNodeWithContentDescription("Collapse method").performMouseInput { click() }
            runOnIdle {
                assertEquals(listOf(fold), folded)
                assertEquals(1, intents.size)
            }
        }

    @Test
    fun disabledMarkerKeepsItsDraftLocalUntilApplyInBothThemes() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val source = "var total = price;\nif (count > 10)\n    total *= 0.9m;\nreturn total;\n// End"
            val state = EditorState(content = source)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(540.dp, 200.dp).testTag("editor")) {
                        CodeEditor(state, onContentChange = { error("Unexpected edit") }, debug = debug)
                    }
                }
            }
            val disabled = onNodeWithContentDescription("Enable breakpoint on line 3")
            val invalid = onNodeWithContentDescription("Remove breakpoint on line 5")
            assertEquals(
                "Unverified · No executable code",
                invalid.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            onNodeWithContentDescription("Set breakpoint on line 4").performMouseInput { moveTo(center) }
            onNodeWithTag("editor").saveUiArtifacts("breakpoints-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("editor").saveUiArtifacts("breakpoints-light")
            disabled.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Edit Condition…").performClick()
            val field = onNodeWithContentDescription("C# condition on line 3")
            field.assertTextEquals("total > 100")
            field.performTextReplacement("total > 200")
            field.performKeyInput { pressKey(Key.Escape) }
            field.assertDoesNotExist()
            runOnIdle { assertTrue(intents.isEmpty()) }
            onNode(hasSetTextAction()).assertIsFocused()
            disabled.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Edit Condition…").performClick()
            field.assertTextEquals("total > 100")
            field.performTextReplacement("total > 50")
            onNodeWithText("Apply").performClick()
            runOnIdle {
                assertEquals(DebugIntent.SetBreakpointCondition(file, 3, "total > 50"), intents.single())
            }
        }

    @Test
    fun holdingTheDefaultShortcutOnlyTogglesOncePerPress() =
        runComposeUiTest {
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        EditorState(content = "return count;"),
                        onContentChange = { error("Unexpected edit") },
                        debug = debug.copy(executionLine = null),
                    )
                }
            }
            onNode(hasSetTextAction()).requestFocus().performKeyInput {
                val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
                withKeyDown(primary) {
                    keyDown(Key.F8)
                    advanceEventTime(900)
                    keyUp(Key.F8)
                }
                withKeyDown(primary) { pressKey(Key.F8) }
            }
            val toggle = DebugIntent.ToggleLineBreakpoint(file, 1)
            runOnIdle { assertEquals(listOf<DebugIntent>(toggle, toggle), intents) }
        }

    @Test
    fun keyboardMenuCreatesConditionalBreakpointWithoutFirstAddingAPlainOne() =
        runComposeUiTest {
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        EditorState(content = "return count;"),
                        onContentChange = { error("Unexpected edit") },
                        debug = debug.copy(executionLine = null),
                    )
                }
            }
            onNode(hasSetTextAction()).requestFocus().performKeyInput {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) }
            }
            onNodeWithText("Add Conditional Breakpoint…").performClick()
            val condition = onNodeWithContentDescription("C# condition on line 1")
            condition.performTextReplacement("count > 10")
            runOnIdle { assertTrue(intents.isEmpty()) }
            condition.performKeyInput { pressKey(Key.Enter) }
            condition.assertDoesNotExist()
            runOnIdle {
                assertEquals(DebugIntent.SetBreakpointCondition(file, 1, "count > 10"), intents.single())
            }
        }

    @Test
    fun keyboardAndMenuUseCaretLineWithHiddenNumbersAndCustomBinding() =
        runComposeUiTest {
            val commands = EditorLineCommands()
            val remapped = controls(KeyboardShortcut(Key.F9))
            val active = mutableStateOf<EditorDebugInfo?>(debug.copy(breakpoints = remapped))
            setContent {
                CompositionLocalProvider(LocalEditorLineCommands provides commands) {
                    JetaProgTheme {
                        CodeEditor(
                            EditorState(content = "first\nsecond\nthird"),
                            onContentChange = { error("Unexpected edit") },
                            settings = EditorSettings(showLineNumbers = false),
                            debug = active.value,
                        )
                    }
                }
            }
            onNodeWithContentDescription("Set breakpoint on line 1").performMouseInput { click() }
            onNode(hasSetTextAction()).requestFocus().performKeyInput {
                pressKey(Key.DirectionDown)
                withKeyDown(Key.CtrlLeft) { pressKey(Key.F8) }
                pressKey(Key.F9)
            }
            runOnIdle {
                checkNotNull(commands.toggleBreakpoint).invoke()
                assertEquals(
                    listOf<DebugIntent>(
                        DebugIntent.ToggleLineBreakpoint(file, 1),
                        DebugIntent.ToggleLineBreakpoint(file, 2),
                        DebugIntent.ToggleLineBreakpoint(file, 2),
                    ),
                    intents,
                )
                active.value = null
            }
            onAllNodesWithContentDescription("Set breakpoint on line 1").assertCountEquals(0)
            runOnIdle { assertEquals(null, commands.toggleBreakpoint) }
        }
}
