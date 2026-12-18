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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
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
