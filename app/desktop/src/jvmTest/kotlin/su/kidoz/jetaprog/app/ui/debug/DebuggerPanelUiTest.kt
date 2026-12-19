package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.doubleClick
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
import su.kidoz.jetaprog.app.ui.editor.EditorLineIndex
import su.kidoz.jetaprog.app.ui.editor.FoldProjection
import su.kidoz.jetaprog.app.ui.editor.inlineDebugHints
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.dap.service.DotNetExceptionFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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
            onNodeWithText("In Watches").assertIsNotEnabled()
            onNodeWithText("Add as Disabled Watch").assertIsNotEnabled()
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
                        QuickEvaluateContent(result, commands::add, watched.value)
                    }
                }
            }
            val save = onNodeWithText("Add as Disabled Watch")
            onNodeWithTag("saveDisabled").saveUiArtifacts("quick-evaluate-wide")
            save.assertIsDisplayed().performClick()
            assertEquals(DebugIntent.AddWatch("data.Next", enabled = false), commands.single())
            watched.value = setOf("data.Next")
            save.assertIsNotEnabled()
            onNodeWithText("In Watches").assertIsNotEnabled()
            onNodeWithText("1").assertIsDisplayed()
            onNodeWithText("Evaluate").assertIsEnabled()
            onNodeWithContentDescription("C# expression").performTextReplacement("  expensive()  ")
            onNodeWithText("1").assertDoesNotExist()
            save.assertIsEnabled().requestFocus().performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.AddWatch("expensive()", enabled = false), commands.last())
            assertEquals(2, commands.size)
        }

    @Test
    fun quickEvaluateNavigatesObjectAndArrayRows() =
        runComposeUiTest {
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
                        QuickEvaluateContent(result.copy(variables = rows.value), commands::add)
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
                    VarView(0, "[1]", "22", 2, false, false, VarKind.NUMBER),
                )
            onNodeWithText("[0]").assertIsDisplayed()
            onNodeWithText("22").assertIsDisplayed()
            onNodeWithTag("tree").saveUiArtifacts("quick-tree-dark")
            dark.value = false
            onNodeWithTag("tree").saveUiArtifacts("quick-tree-light")
            onNodeWithText("Values").requestFocus().performKeyInput { pressKey(Key.DirectionLeft) }
            assertEquals(3, commands.size)
            assertEquals(DebugIntent.ToggleEvaluationVariable(11), commands.last())
            onNodeWithContentDescription("C# expression").performTextReplacement("other")
            onNodeWithText("Values").assertDoesNotExist()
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
