package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.test.performMultiModalInput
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
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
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
    fun hoveringTheNumberPreviewsAndClickingTogglesWithoutMovingCodeOrCaret() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val added = mutableStateOf(false)
            val source = "var cart = LoadCart();\nvar total = cart.Total;\nAssert.True(total > 0);\nreturn total;"
            val state = EditorState(content = source, cursor = Cursor(TextPosition(2, 0)))
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(420.dp, 120.dp).testTag("editor")) {
                        val lines = if (added.value) setOf(3) else emptySet()
                        val info = EditorDebugInfo(lines, null, emptyMap(), false, markers::toggle)
                        CodeEditor(state, onContentChange = { error("Unexpected edit") }, debug = info)
                    }
                }
            }
            val field = onNode(hasSetTextAction()).requestFocus()
            val bounds = field.fetchSemanticsNode().boundsInRoot
            val caret = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            val number = onNodeWithText("3")
            val target = onNodeWithContentDescription("Set breakpoint on line 3")
            assertEquals(number.fetchSemanticsNode().boundsInRoot, target.fetchSemanticsNode().boundsInRoot)
            number.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(600)
            number.assertDoesNotExist()
            onNodeWithText("Add Breakpoint").assertIsDisplayed()
            val editor = onNodeWithTag("editor")
            editor.saveUiArtifacts("breakpoint-hover-dark")
            runOnIdle { dark.value = false }
            editor.saveUiArtifacts("breakpoint-hover-light")
            onNodeWithContentDescription("Set breakpoint on line 4").performMouseInput { moveTo(center) }
            number.assertIsDisplayed()
            assertEquals(emptyList(), intents)
            number.performMouseInput { click() }
            runOnIdle {
                assertEquals(DebugIntent.ToggleLineBreakpoint(file, 3), intents.single())
                added.value = true
                dark.value = true
            }
            field.performMouseInput { moveTo(center) }
            number.assertDoesNotExist()
            val marker = onNodeWithContentDescription("Remove breakpoint on line 3")
            marker.assertIsDisplayed()
            editor.saveUiArtifacts("breakpoint-added-dark")
            marker.performMouseInput { click() }
            runOnIdle {
                assertEquals(List(2) { DebugIntent.ToggleLineBreakpoint(file, 3) }, intents.toList())
                added.value = false
            }
            field.performMouseInput { moveTo(center) }
            number.assertIsDisplayed()
            field.assertIsFocused()
            assertEquals(bounds, field.fetchSemanticsNode().boundsInRoot)
            assertEquals(caret, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun altClickDisablesAndEnablesAPlainMarkerWithoutRemovingIt() =
        runComposeUiTest {
            val enabled = mutableStateOf(true)
            val bp = BreakpointView(file, 2, true, true, null)
            setContent {
                JetaProgTheme {
                    val controls =
                        EditorBreakpoints(
                            file,
                            mapOf(2 to bp.copy(enabled = enabled.value)),
                            live = false,
                            muted = false,
                            shortcut = null,
                            dispatch = intents::add,
                            showAll = {},
                        )
                    LineNumbers(3, 1, ScrollState(0), breakpoints = controls, onToggleBreakpoint = controls::toggle)
                }
            }
            for (action in listOf("Remove", "Enable")) {
                onNodeWithContentDescription("$action breakpoint on line 2").performMultiModalInput {
                    key { keyDown(Key.AltLeft) }
                    mouse { click() }
                    key { keyUp(Key.AltLeft) }
                }
                runOnIdle {
                    enabled.value = !enabled.value
                    assertEquals(DebugIntent.SetBreakpointEnabled(bp.id, enabled.value), intents.last())
                }
            }
            onNodeWithContentDescription("Remove breakpoint on line 2").performMouseInput { click() }
            runOnIdle {
                assertEquals(3, intents.size)
                assertEquals(DebugIntent.ToggleLineBreakpoint(file, 2), intents.last())
            }
        }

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
                        runTargets =
                            mapOf(2 to listOf(GutterRunTarget("test", "Run test", "Debug test", menuFirst = true) {})),
                        breakpoints = markers,
                        onToggleBreakpoint = markers::toggle,
                    )
                }
            }
            onNodeWithContentDescription("Execution line").assertIsDisplayed()
            val test = onNodeWithContentDescription("Run or debug test")
            test.assertIsDisplayed()
            onNodeWithContentDescription("Disable conditional breakpoint on line 2").performMouseInput { click() }
            runOnIdle {
                assertTrue(folded.isEmpty())
                assertEquals(listOf<DebugIntent>(DebugIntent.ToggleLineBreakpoint(file, 2)), intents)
            }
            onNodeWithContentDescription("Collapse method").performMouseInput { click() }
            test.performMouseInput { click() }
            onNodeWithText("Run test").assertIsDisplayed()
            onNodeWithText("Debug test").assertIsDisplayed()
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
                assertEquals(
                    DebugIntent.SetBreakpointProperties(file, 3, false, false, "total > 50", null, false),
                    intents.single(),
                )
            }
        }

    @Test
    fun breakpointPropertiesCommitOneDraftAndCancelRestoresAllFields() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(580.dp, 445.dp).testTag("properties-editor")) {
                        CodeEditor(
                            EditorState(
                                content = "var total = price;\nif (count > 10)\n    total *= 0.9m;\nreturn total;",
                            ),
                            onContentChange = { error("Unexpected edit") },
                            debug = debug,
                        )
                    }
                }
            }
            val marker = onNodeWithContentDescription("Enable breakpoint on line 3")
            val condition = onNodeWithContentDescription("C# condition on line 3")
            val count = onNodeWithContentDescription("Hit count on line 3")
            val popup = onNodeWithTag("properties-editor")
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").performClick()
            condition.assertIsFocused().assertTextEquals("total > 100")
            onNodeWithText("Enabled").performClick()
            onNodeWithText("Remove after first pause").performClick()
            condition.performTextReplacement("total > 250")
            count.performTextReplacement("3")
            onNodeWithContentDescription("Group").performTextReplacement("Checkout")
            popup.saveUiArtifacts("breakpoint-properties-dark")
            runOnIdle { dark.value = false }
            popup.saveUiArtifacts("breakpoint-properties-light")
            onNodeWithText("Cancel").performClick()
            runOnIdle { assertTrue(intents.isEmpty()) }
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").performClick()
            condition.assertTextEquals("total > 100")
            assertEquals("", count.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            count.performTextReplacement("0")
            onNodeWithText("Apply").assertIsNotEnabled()
            condition.requestFocus().performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertTrue(intents.isEmpty()) }
            onNodeWithText("Enabled").performClick()
            onNodeWithText("Remove after first pause").performClick()
            condition.performTextReplacement(" total > 250 ")
            count.performTextReplacement("3")
            onNodeWithText("Apply").performClick()
            onNode(hasSetTextAction()).assertIsFocused()
            val expected = DebugIntent.SetBreakpointProperties(file, 3, true, true, "total > 250", 3, false)
            runOnIdle { assertEquals(expected, intents.single()) }
        }

    @Test
    fun breakpointNavigationUsesCurrentLinksAndDisambiguatesMatchingFileNames() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val root = BreakpointView("/src/Cart.kt", 8, false, false, null, triggerKey = "a")
            val middle = BreakpointView(file, 1, true, false, null, triggerKey = "b", dependsOn = "a")
            val first = BreakpointView("/src/api/Item.kt", 12, true, false, null, dependsOn = "b")
            val second = first.copy(file = "/src/ui/Item.kt")
            val markers = mutableStateOf(listOf(root, middle, first, second))
            val opened = mutableListOf<SourceLocation>()
            setContent {
                val controls =
                    EditorBreakpoints(
                        file,
                        mapOf(1 to middle),
                        true,
                        false,
                        null,
                        intents::add,
                        projectMarkers = markers.value,
                        onOpenLocation = opened::add,
                    ) {}
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(540.dp, 380.dp).testTag("breakpoint-navigation")) {
                        CodeEditor(
                            EditorState(content = "Charge(cart);"),
                            onContentChange = { error("Unexpected edit") },
                            debug = debug.copy(setOf(1), executionLine = null, breakpoints = controls),
                        )
                    }
                }
            }
            val marker = onNodeWithContentDescription("Disable breakpoint on line 1")
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithTag("breakpoint-navigation").saveUiArtifacts("breakpoint-navigation-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("breakpoint-navigation").saveUiArtifacts("breakpoint-navigation-light")
            onNodeWithText("Go to Trigger").performClick()
            runOnIdle { assertEquals(SourceLocation("/src/Cart.kt", 8), opened.single()) }
            onNode(hasSetTextAction()).requestFocus().performKeyInput {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) }
            }
            val choose = onNodeWithText("Go to Dependent Breakpoint…")
            choose.performClick()
            val entry = onNodeWithText("api/Item.kt:12")
            entry.performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertEquals(1, opened.size) }
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            choose.performClick()
            entry.performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.Enter)
            }
            runOnIdle {
                assertEquals(SourceLocation("/src/ui/Item.kt", 12), opened.last())
                markers.value = listOf(middle, first.copy(line = 17))
            }
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Go to Trigger").assertDoesNotExist()
            onNodeWithText("Go to Dependent Breakpoint").performClick()
            runOnIdle {
                assertEquals(SourceLocation("/src/api/Item.kt", 17), opened.last())
                assertEquals(3, opened.size)
                assertTrue(intents.isEmpty())
            }
        }

    @Test
    fun dependentBreakpointPickerShowsWaitingStateAndCanClearOrChangeTheTrigger() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val bp = BreakpointView(file, 1, true, false, null, dependsOn = "start")
            val start = BreakpointView("/src/Cart.kt", 8, true, true, null, triggerKey = "start")
            val other = start.copy(line = 12, triggerKey = null)
            val controls =
                EditorBreakpoints(
                    file,
                    mapOf(1 to bp),
                    true,
                    false,
                    null,
                    intents::add,
                    projectMarkers = listOf(bp, start, other),
                ) {}
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(580.dp, 510.dp).testTag("dependent")) {
                        CodeEditor(
                            EditorState(content = "Charge(cart);"),
                            onContentChange = { error("Unexpected edit") },
                            debug = debug.copy(setOf(1), executionLine = null, breakpoints = controls),
                        )
                    }
                }
            }
            val marker = onNodeWithContentDescription("Disable breakpoint on line 1")
            assertEquals(
                "Waiting · After Cart.kt:8",
                marker.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").performClick()
            onNodeWithContentDescription("Activate after, Cart.kt:8, collapsed").performClick()
            onNodeWithText("Cart.kt:12").performClick()
            onNodeWithTag("dependent").saveUiArtifacts("dependent-breakpoint-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("dependent").saveUiArtifacts("dependent-breakpoint-light")
            onNodeWithText("Apply").performClick()
            val expected = DebugIntent.SetBreakpointProperties(file, 1, true, false, null, null, false)
            runOnIdle { assertEquals(expected.copy(triggerId = other.id), intents.single()) }
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").performClick()
            onNodeWithText("Cart.kt:8").performClick()
            onNodeWithText("Immediately").performClick()
            onNodeWithText("Apply").performClick()
            runOnIdle { assertEquals(expected, intents.last()) }
        }

    @Test
    fun breakpointGroupPickerOffersOtherFilesAndClearsMembership() =
        runComposeUiTest {
            val bp = BreakpointView(file, 1, true, true, null, group = "Checkout")
            val controls =
                EditorBreakpoints(
                    file,
                    mapOf(1 to bp),
                    true,
                    false,
                    null,
                    intents::add,
                    groups = listOf("Checkout", "IO"),
                ) {}
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        EditorState(content = "Tick(i);"),
                        onContentChange = { error("Unexpected edit") },
                        debug = debug.copy(setOf(1), executionLine = null, breakpoints = controls),
                    )
                }
            }
            val marker = onNodeWithContentDescription("Disable breakpoint on line 1")
            assertEquals(
                "Verified · Group Checkout",
                marker.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").performClick()
            val field = onNodeWithContentDescription("Group")
            field.assertTextEquals("Checkout")
            onNodeWithContentDescription("Choose breakpoint group").performClick()
            onNodeWithText("IO").performClick()
            field.assertTextEquals("IO")
            onNodeWithText("Apply").performClick()
            val expected = DebugIntent.SetBreakpointProperties(file, 1, true, false, null, null, false, "IO")
            runOnIdle { assertEquals(expected, intents.single()) }
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").performClick()
            field.performTextReplacement("  ")
            field.requestFocus().performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(expected.copy(group = null), intents.last()) }
        }

    @Test
    fun verificationKeepsTheDraftButConsumingTheTemporaryStopClosesIt() =
        runComposeUiTest {
            val once = BreakpointView(file, 1, true, false, "i > 0", temporaryId = "once")
            val active = mutableStateOf(mapOf(1 to once))
            setContent {
                val controls = EditorBreakpoints(file, active.value, true, false, null, intents::add) {}
                JetaProgTheme {
                    CodeEditor(
                        EditorState(content = "Tick(i);"),
                        onContentChange = { error("Unexpected edit") },
                        debug = debug.copy(active.value.keys, executionLine = null, breakpoints = controls),
                    )
                }
            }
            onNodeWithContentDescription("Disable temporary breakpoint on line 1").performMouseInput {
                click(button = MouseButton.Secondary)
            }
            onNodeWithText("Breakpoint Properties…").performClick()
            val field = onNodeWithContentDescription("C# condition on line 1")
            field.performTextReplacement("i > 5")
            runOnIdle { active.value = mapOf(1 to once.copy(verified = true)) }
            field.assertTextEquals("i > 5")
            runOnIdle { active.value = emptyMap() }
            field.assertDoesNotExist()
            onNode(hasSetTextAction()).assertIsFocused()
            runOnIdle { assertTrue(intents.isEmpty()) }
        }

    @Test
    fun propertiesOnAnEmptyJvmLineCanCreateADisabledStopWithoutACondition() =
        runComposeUiTest {
            val path = "/project/Loop.kt"
            val controls = EditorBreakpoints(path, emptyMap(), false, false, null, intents::add) {}
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        EditorState(content = "println(i)"),
                        onContentChange = { error("Unexpected edit") },
                        debug = debug.copy(emptySet(), executionLine = null, breakpoints = controls),
                    )
                }
            }
            onNodeWithContentDescription("Set breakpoint on line 1").performMouseInput {
                click(button = MouseButton.Secondary)
            }
            onNodeWithText("Breakpoint Properties…").performClick()
            onNodeWithText("C# condition").assertDoesNotExist()
            val count = onNodeWithContentDescription("Hit count on line 1")
            count.assertIsFocused().performTextReplacement("5")
            onNodeWithText("Enabled").performClick()
            count.requestFocus().performKeyInput { pressKey(Key.Enter) }
            val expected = DebugIntent.SetBreakpointProperties(path, 1, false, false, null, 5, true)
            runOnIdle { assertEquals(expected, intents.single()) }
        }

    @Test
    fun hitCountCanBeAddedValidatedAndCleared() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val counted = BreakpointView(file, 2, true, true, null, hitCount = 3)
            val regular = counted.copy(line = 3, hitCount = null)
            val markers = mapOf(2 to counted, 3 to regular)
            val controls = EditorBreakpoints(file, markers, true, false, null, intents::add) {}
            val state = EditorState(content = "for (int i = 0; i < 5; i++)\n    Tick(i);\nFinish();")
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(540.dp, 200.dp).testTag("hit-count")) {
                        CodeEditor(
                            state,
                            onContentChange = { error("Unexpected edit") },
                            debug =
                                debug.copy(
                                    breakpointLines = markers.keys,
                                    breakpoints = controls,
                                    executionLine = null,
                                ),
                        )
                    }
                }
            }
            val marker = onNodeWithContentDescription("Disable hit count breakpoint on line 2")
            assertEquals(
                "Verified · Hit count 3",
                marker.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            onNodeWithTag("hit-count").saveUiArtifacts("hit-count-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("hit-count").saveUiArtifacts("hit-count-light")
            onNodeWithContentDescription("Set breakpoint on line 1").performMouseInput {
                click(button = MouseButton.Secondary)
            }
            onNodeWithText("Add Hit Count Breakpoint…").performClick()
            val field = onNodeWithContentDescription("Hit count on line 1")
            field.assertIsFocused()
            onNodeWithText("Apply").assertIsNotEnabled()
            for (invalid in listOf("0", "-1", "3.5", "abc", "2147483648")) {
                field.performTextReplacement(invalid)
                onNodeWithText("Apply").assertIsNotEnabled()
                field.performKeyInput { pressKey(Key.Enter) }
                field.assertIsDisplayed()
            }
            field.performTextReplacement("3")
            field.performKeyInput { pressKey(Key.Enter) }
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Edit Hit Count…").performClick()
            val edit = onNodeWithContentDescription("Hit count on line 2")
            edit.assertTextEquals("3")
            edit.performTextReplacement("")
            onNodeWithText("Apply").performClick()
            runOnIdle {
                assertEquals(
                    listOf<DebugIntent>(
                        DebugIntent.SetBreakpointProperties(file, 1, true, false, null, 3, true),
                        DebugIntent.SetBreakpointProperties(file, 2, true, false, null, null, false),
                    ),
                    intents,
                )
            }
        }

    @Test
    fun temporaryBreakpointMenuAddsAndConvertsMarkersInBothThemes() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val once = BreakpointView(file, 2, true, true, null, temporaryId = "once")
            val regular = once.copy(line = 3, temporaryId = null)
            val markers = mapOf(2 to once, 3 to regular)
            val controls = EditorBreakpoints(file, markers, true, false, null, intents::add) {}
            val state = EditorState(content = "for (int i = 0; i < 2; i++)\n    Tick(i);\nFinish();")
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(540.dp, 200.dp).testTag("temporary")) {
                        CodeEditor(
                            state,
                            onContentChange = { error("Unexpected edit") },
                            debug =
                                debug.copy(
                                    breakpointLines = markers.keys,
                                    breakpoints = controls,
                                    executionLine = null,
                                ),
                        )
                    }
                }
            }
            val marker = onNodeWithContentDescription("Disable temporary breakpoint on line 2")
            assertEquals(
                "Verified temporary breakpoint · Removed on first hit",
                marker.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            onNodeWithTag("temporary").saveUiArtifacts("temporary-breakpoint-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("temporary").saveUiArtifacts("temporary-breakpoint-light")
            onNodeWithContentDescription("Set breakpoint on line 1").performMouseInput {
                click(button = MouseButton.Secondary)
            }
            onNodeWithText("Add Temporary Breakpoint").performClick()
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Make Permanent").performClick()
            onNodeWithContentDescription("Remove breakpoint on line 3").performMouseInput {
                click(button = MouseButton.Secondary)
            }
            onNodeWithText("Make Temporary").performClick()
            runOnIdle {
                val expected =
                    listOf<DebugIntent>(
                        DebugIntent.SetTemporaryBreakpoint(file, 1, true),
                        DebugIntent.SetTemporaryBreakpoint(file, 2, false),
                        DebugIntent.SetTemporaryBreakpoint(file, 3, true),
                    )
                assertEquals(expected, intents)
            }
        }

    @Test
    fun logpointsHaveSeparateGutterActionsAndRequireANonemptyMessage() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val log = BreakpointView(file, 2, true, true, null, logMessage = "Count {count}")
            val controls =
                EditorBreakpoints(file, mapOf(2 to log), true, false, null, intents::add) {}
            val state = EditorState(content = "var count = 0;\ncount++;\nreturn count;")
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(540.dp, 200.dp).testTag("logpoints")) {
                        CodeEditor(
                            state,
                            onContentChange = { error("Unexpected edit") },
                            debug = debug.copy(breakpoints = controls, executionLine = null),
                        )
                    }
                }
            }
            val marker = onNodeWithContentDescription("Disable logpoint on line 2")
            assertEquals(
                "Verified logpoint · Count {count}",
                marker.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            onNodeWithTag("logpoints").saveUiArtifacts("logpoints-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("logpoints").saveUiArtifacts("logpoints-light")
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").assertDoesNotExist()
            onNodeWithText("Edit Logpoint…").performClick()
            val edit = onNodeWithContentDescription("Log message on line 2")
            edit.assertTextEquals("Count {count}")
            edit.performTextReplacement("  ")
            onNodeWithText("Apply").assertIsNotEnabled()
            edit.performKeyInput { pressKey(Key.Enter) }
            edit.assertIsDisplayed()
            edit.performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertTrue(intents.isEmpty()) }
            onNodeWithContentDescription("Set breakpoint on line 1").performMouseInput {
                click(button = MouseButton.Secondary)
            }
            onNodeWithText("Add Logpoint…").performClick()
            val field = onNodeWithContentDescription("Log message on line 1")
            field.performTextReplacement("Before {count}")
            field.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(DebugIntent.SetLogpoint(file, 1, "Before {count}"), intents.single()) }
            marker.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Remove Logpoint").performClick()
            runOnIdle { assertEquals(DebugIntent.RemoveBreakpoint(log.id), intents.last()) }
        }

    @Test
    fun runToCursorUsesTheClickedLineOrCaretAndOnlyRunsWhenPaused() =
        runComposeUiTest {
            val commands = EditorLineCommands()
            val paused = mutableStateOf(true)
            val dark = mutableStateOf(true)
            setContent {
                val controls =
                    EditorBreakpoints(
                        file,
                        emptyMap(),
                        live = true,
                        muted = false,
                        shortcut = null,
                        dispatch = intents::add,
                        canRunToCursor = paused.value,
                        cursorLine = if (paused.value) null else 3,
                        showAll = {},
                    )
                CompositionLocalProvider(LocalEditorLineCommands provides commands) {
                    JetaProgTheme(darkTheme = dark.value) {
                        Box(Modifier.size(540.dp, 200.dp).testTag("cursor")) {
                            CodeEditor(
                                EditorState(content = "int count = 0;\ncount++;\nreturn count;"),
                                onContentChange = { error("Unexpected edit") },
                                debug = debug.copy(emptySet(), executionLine = null, breakpoints = controls),
                            )
                        }
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus().performKeyInput {
                pressKey(Key.DirectionDown)
                withKeyDown(Key.AltLeft) { pressKey(Key.F9) }
            }
            runOnIdle { checkNotNull(commands.runToCursor).invoke() }
            onNodeWithContentDescription("Set breakpoint on line 1").performMouseInput {
                click(button = MouseButton.Secondary)
            }
            onNodeWithText("Run to Cursor").performClick()
            // Past the text on line 3, the editor keeps the caret on line 2.
            field.performMouseInput { click(Offset(300f, 56f), button = MouseButton.Secondary) }
            onNodeWithText("Run to Cursor").performClick()
            runOnIdle {
                assertEquals(listOf(2, 2, 1, 3).map { DebugIntent.RunToCursor(file, it) }, intents.toList())
                paused.value = false
            }
            val target = onNodeWithContentDescription("Set breakpoint on line 3")
            assertEquals(
                "Run to Cursor target",
                target.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            onNodeWithTag("cursor").saveUiArtifacts("run-to-cursor-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("cursor").saveUiArtifacts("run-to-cursor-light")
            field.requestFocus().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.F9) } }
            target.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Run to Cursor").assertDoesNotExist()
            runOnIdle {
                assertEquals(null, commands.runToCursor)
                assertEquals(4, intents.size)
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
                assertEquals(
                    DebugIntent.SetBreakpointProperties(file, 1, true, false, "count > 10", null, true),
                    intents.single(),
                )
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
