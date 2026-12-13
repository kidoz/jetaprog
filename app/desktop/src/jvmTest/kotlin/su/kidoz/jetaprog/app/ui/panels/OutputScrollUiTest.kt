package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.OutputHistory
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.build.gradle.state.OutputLine
import su.kidoz.jetaprog.build.gradle.state.OutputType
import su.kidoz.jetaprog.configuration.RunOutputLine
import su.kidoz.jetaprog.configuration.RunOutputType
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class OutputScrollUiTest {
    private val latest = "Jump to latest output"

    @Test
    fun terminalHoldsPositionAcrossBurstsFilteringAndTabSwitches() =
        runComposeUiTest {
            val emulator = TerminalEmulator(columns = 90, rows = 10, maxScrollbackLines = 240)

            fun append(range: IntRange): TerminalTab {
                val text =
                    range.joinToString("") { i ->
                        if (i % 3 == 0) {
                            "\u001b[33mWARN\u001b[0m  Retry scheduled for worker $i.\r\n"
                        } else {
                            "\u001b[32mINFO\u001b[0m  Completed task $i.\r\n"
                        }
                    }
                val frame = emulator.accept(text)
                return TerminalTab(
                    1,
                    "Local",
                    ".",
                    lines = frame.lines,
                    styledLines = frame.styledLines,
                    cursorLineIndex = frame.cursorLineIndex,
                    revision = range.last.toLong(),
                    isRunning = true,
                )
            }
            val tab = mutableStateOf(append(1..249))
            val active = mutableStateOf(0)
            val query = mutableStateOf("")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    val state =
                        TerminalState(
                            listOf(tab.value, TerminalTab(2, "Tests", ".")),
                            active.value,
                            searchQuery = query.value,
                            isSearchVisible = query.value.isNotEmpty(),
                        )
                    TerminalPanel(state, {}, Modifier.size(640.dp, 320.dp), embedded = true)
                }
            }
            onNodeWithText("worker 249.", substring = true, useUnmergedTree = true).assertIsDisplayed()
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToIndex(160)
            val row = onNodeWithText("task 161.", substring = true, useUnmergedTree = true)
            val top = row.assertIsDisplayed().getBoundsInRoot().top
            runOnIdle { tab.value = append(250..329) }
            assertEquals(top, row.assertIsDisplayed().getBoundsInRoot().top)
            onNodeWithContentDescription(latest).assertIsDisplayed()
            onRoot().saveUiArtifacts("output-paused")
            runOnIdle { active.value = 1 }
            runOnIdle { tab.value = append(330..346) }
            runOnIdle { active.value = 0 }
            assertEquals(top, row.assertIsDisplayed().getBoundsInRoot().top)
            runOnIdle { query.value = "warn" }
            list.performScrollToIndex(40)
            val warning = onNodeWithText("worker 219.", substring = true, useUnmergedTree = true)
            val filteredTop = warning.assertIsDisplayed().getBoundsInRoot().top
            runOnIdle { tab.value = append(347..364) }
            assertEquals(filteredTop, warning.assertIsDisplayed().getBoundsInRoot().top)
            onRoot().saveUiArtifacts("output-filtered")
            runOnIdle { query.value = "" }
            assertEquals(top, row.assertIsDisplayed().getBoundsInRoot().top)
            onNodeWithContentDescription(latest).performClick()
            onNodeWithContentDescription("Terminal input").assertIsFocused()
            runOnIdle { tab.value = append(365..400) }
            onNodeWithText("task 400.", substring = true, useUnmergedTree = true).assertIsDisplayed()
            onNodeWithContentDescription(latest).assertDoesNotExist()
        }

    @Test
    fun buildAndRunKeepTheSameLineAtTheTopWhenAFullBufferRotates() {
        for (build in listOf(true, false)) {
            runComposeUiTest {
                var log = OutputHistory<OutputLine>(200)
                var run = OutputHistory<RunOutputLine>(200)
                val version = mutableStateOf(0)

                fun append(range: IntRange) {
                    for (i in range) {
                        log = log.append(OutputLine("event $i.", OutputType.STDOUT))
                        run = run.append(RunOutputLine("event $i.", RunOutputType.STDOUT))
                    }
                    version.value = range.last
                }
                append(1..200)
                setContent {
                    JetaProgTheme {
                        val modifier = Modifier.size(700.dp, 300.dp)
                        if (build) {
                            val state =
                                GradleState(
                                    project = GradleProject("/atlas"),
                                    output = log,
                                    runningTask = "build ${version.value}",
                                    isRunning = true,
                                )
                            BuildOutputPanel(state, {}, modifier = modifier, embedded = true)
                        } else {
                            RunOutputPanel("Atlas ${version.value}", run, true, null, {}, {}, modifier)
                        }
                    }
                }
                onNodeWithText("event 200.").assertIsDisplayed()
                onNode(hasScrollToIndexAction()).performScrollToIndex(130)
                val row = onNodeWithText("event 131.")
                val top = row.assertIsDisplayed().getBoundsInRoot().top
                runOnIdle { append(201..280) }
                assertEquals(top, row.assertIsDisplayed().getBoundsInRoot().top)
                onNodeWithContentDescription(latest).performClick()
                runOnIdle { append(281..321) }
                onNodeWithText("event 321.").assertIsDisplayed()
                onNodeWithContentDescription(latest).assertDoesNotExist()
            }
        }
    }

    @Test
    fun selectingTextAtTheEndStopsAutoScrollAndKeepsCopyAvailable() =
        runComposeUiTest {
            val buffer = mutableStateOf(List(60) { "Worker $it received an update." })
            setContent {
                JetaProgTheme {
                    val tab =
                        TerminalTab(
                            1,
                            "Terminal",
                            ".",
                            errorMessages = buffer.value,
                            revision = buffer.value.size.toLong(),
                        )
                    TerminalPanel(TerminalState(listOf(tab), 0), {}, Modifier.size(580.dp, 300.dp), embedded = true)
                }
            }
            val selected = onNodeWithText("Worker 56 received an update.", useUnmergedTree = true)
            selected.assertIsDisplayed().performMouseInput {
                updatePointerTo(Offset(4f, center.y))
                press()
                moveTo(Offset(42f, center.y))
                moveTo(Offset(96f, center.y))
                release()
            }
            onRoot().saveUiArtifacts("output-selected")
            val top = selected.getBoundsInRoot().top
            runOnIdle { buffer.value += List(40) { "More output $it" } }
            assertEquals(top, selected.assertIsDisplayed().getBoundsInRoot().top)
            onNodeWithContentDescription(latest).assertIsDisplayed()
            selected.performMouseInput { rightClick(Offset(40f, center.y)) }
            onNodeWithText("Copy").assertIsEnabled().performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription(latest).performClick()
            onNodeWithText("More output 39").assertIsDisplayed()
        }
}
