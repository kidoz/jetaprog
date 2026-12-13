package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.debug.DebugBottomContent
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugStatus
import su.kidoz.jetaprog.app.ui.debug.DebugUiState
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.debug.VarKind
import su.kidoz.jetaprog.app.ui.debug.VarView
import su.kidoz.jetaprog.app.ui.debug.WatchView
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.gradle.GradleDiagnostic
import su.kidoz.jetaprog.build.gradle.GradleDiagnosticSeverity
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.GradleTask
import su.kidoz.jetaprog.build.gradle.state.BuildResult
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.build.gradle.state.OutputLine
import su.kidoz.jetaprog.build.gradle.state.OutputType
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.configuration.RunOutputLine
import su.kidoz.jetaprog.configuration.RunOutputType
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks the same execution surfaces in compact and wide workspaces. */
@OptIn(ExperimentalTestApi::class)
class ExecutionPanelsUiTest {
    private val issues =
        List(8) { index ->
            val folder = if (index % 2 == 0) "src" else "test"
            GradleDiagnostic(
                severity = if (index == 6) GradleDiagnosticSeverity.ERROR else GradleDiagnosticSeverity.WARNING,
                filePath = "/atlas/$folder/Session.kt",
                position = TextPosition(index * 3, 5),
                message = if (index == 6) "Unresolved reference 'latency'" else "Parameter 'item$index' is never used",
            )
        }

    private val build =
        GradleState(
            project =
                GradleProject(
                    "/atlas",
                    tasks =
                        listOf("build", "test", "detekt", "ktlintCheck").map {
                            GradleTask(":$it", it, "verification")
                        },
                ),
            diagnostics = issues,
            output =
                listOf(
                    OutputLine("> Task :app:compileKotlin FAILED", OutputType.STDOUT),
                    OutputLine("FAILURE: Build failed with an exception.", OutputType.STDERR),
                    OutputLine("BUILD FAILED in 3s", OutputType.STDERR),
                ),
            lastBuildResult = BuildResult(false, 1, ":app:compileKotlin", 3210),
        )

    private val problems =
        issues.mapIndexed { index, issue ->
            val severity =
                when (index) {
                    1 -> DiagnosticSeverity.INFORMATION
                    2 -> DiagnosticSeverity.HINT
                    6 -> DiagnosticSeverity.ERROR
                    else -> DiagnosticSeverity.WARNING
                }
            WorkspaceDiagnostic(
                DocumentUri.fromPath(issue.filePath),
                Diagnostic(
                    TextRange(issue.position, issue.position),
                    when (index) {
                        1 -> "This declaration can be simplified"
                        2 -> "Consider using a named argument"
                        else -> issue.message
                    },
                    severity,
                    "Kotlin",
                ),
            )
        }

    private val paused =
        DebugUiState(
            status = DebugStatus.PAUSED,
            hasSession = true,
            stoppedAt = SourceLocation("/atlas/src/Session.kt", 19),
            variables =
                listOf(
                    VarView(1, "session", "Session", 0, true, true, VarKind.OBJECT),
                    VarView(0, "name", "Search", 1, false, false, VarKind.STRING),
                    VarView(0, "latency", "138", 1, false, false, VarKind.NUMBER),
                ),
            watches =
                listOf(
                    WatchView("latency", "session.latency", "138", false),
                    WatchView("slow", "sessions.filter { it.latency > 250 }.size", "1", false),
                ),
        )

    @Test
    fun compilerErrorsBeyondTheFirstFiveAreReachableAlongsideOutput() =
        runComposeUiTest {
            var opened: GradleDiagnostic? = null
            setContent { Fixture { BuildOutputPanel(build, {}, { opened = it }, embedded = true) } }
            onNodeWithText(issues[6].message).assertIsDisplayed()
            onNodeWithText("Tasks").assertIsDisplayed()
            onNodeWithContentDescription("Clear build output").assertIsDisplayed()
            onNodeWithTag("panel").saveUiArtifacts("build")
            onNodeWithText("Output").performClick()
            onNodeWithText("BUILD FAILED in 3s").assertIsDisplayed()
            onNodeWithTag("panel").saveUiArtifacts("buildLog")
            onNodeWithText("Errors 1").performClick()
            onNodeWithText(issues.first().message).assertDoesNotExist()
            onNodeWithText(issues[6].message).performClick()
            assertEquals(issues[6], opened)
            onNodeWithText("All 8").performClick()
            onNode(hasScrollToIndexAction()).performScrollToIndex(issues.lastIndex)
            onNodeWithText(issues.last().message).performClick()
            assertEquals(issues.last(), opened)
        }

    @Test
    fun problemsUseTheCorrectFileAndSeverity() =
        runComposeUiTest {
            var opened: WorkspaceDiagnostic? = null
            setContent { Fixture { ProblemsContent(problems, { opened = it }) } }
            onNodeWithTag("panel").saveUiArtifacts("problems")
            onNodeWithText("Info 1").performClick()
            onNodeWithText("Info 1").assertIsSelected()
            onNodeWithText("test").assertIsDisplayed()
            onNodeWithText(problems[1].diagnostic.message).performClick()
            assertEquals(problems[1], opened)
            onNodeWithText("Hints 1").performClick()
            onNodeWithText("src").assertIsDisplayed()
            onNodeWithText(problems[2].diagnostic.message).performClick()
            assertEquals(problems[2], opened)
        }

    @Test
    fun pausedLocationAndWatchActionsRemainReachable() =
        runComposeUiTest {
            val intents = mutableListOf<DebugIntent>()
            var location: SourceLocation? = null
            setContent {
                Fixture {
                    DebugBottomContent(paused, intents::add, {}, {}, onOpenLocation = { location = it })
                }
            }
            onNodeWithTag("panel").saveUiArtifacts("debug")
            onNodeWithText("Paused · Session.kt:19").performClick()
            assertEquals(paused.stoppedAt, location)
            onNodeWithContentDescription("Step over").performClick()
            onNodeWithContentDescription("Remove watch ${paused.watches.last().expr}").performClick()
            val field = onNodeWithContentDescription("Watch expression")
            field.performClick().performTextInput("draft")
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("Add watch").assertIsNotEnabled()
            field.performTextInput("  name  ")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(
                listOf(DebugIntent.StepOver, DebugIntent.RemoveWatch("slow"), DebugIntent.AddWatch("name")),
                intents,
            )
        }

    @Test
    fun lightThemeDistinguishesRunningAndPausedSessions() =
        runComposeUiTest {
            val state = mutableStateOf(paused.copy(status = DebugStatus.RUNNING))
            setContent { Fixture(false) { DebugBottomContent(state.value, {}, {}, {}) } }
            onNodeWithText("Running").assertIsDisplayed()
            onNodeWithContentDescription("Step into").assertIsNotEnabled()
            runOnIdle { state.value = paused.copy(variables = paused.variables + paused.variables.last()) }
            onNodeWithTag("panel").saveUiArtifacts("debugLight")
        }

    @Test
    fun lightProblemsAndCancelledBuildStayUsable() =
        runComposeUiTest {
            val cancelled = mutableStateOf(false)
            setContent {
                Fixture(false) {
                    if (cancelled.value) {
                        val state =
                            build.copy(
                                lastBuildResult = null,
                                cancelledTask = ":build",
                                diagnostics = emptyList(),
                                output = listOf(OutputLine("Build cancelled", OutputType.INFO)),
                            )
                        BuildOutputPanel(state, {}, embedded = true)
                    } else {
                        ProblemsContent(problems)
                    }
                }
            }
            onNodeWithText("Errors 1").performClick()
            onNodeWithText("19:6").assertIsDisplayed()
            onNodeWithTag("panel").saveUiArtifacts("problemsLight")
            runOnIdle { cancelled.value = true }
            onNodeWithText("CANCELLED · :build").assertIsDisplayed()
            onNodeWithTag("panel").saveUiArtifacts("cancelledLight")
        }

    @Test
    fun runOutputWrapsAndCanBeRerun() =
        runComposeUiTest {
            var rerun = false
            setContent {
                Fixture {
                    RunOutputPanel(
                        "Atlas service",
                        listOf(
                            RunOutputLine("Starting Atlas service", RunOutputType.INFO),
                            RunOutputLine(
                                "Cannot load /atlas/src/main/resources/application.properties. " +
                                    "Check the path and try again.",
                                RunOutputType.ERROR,
                            ),
                        ),
                        false,
                        1,
                        {},
                        {},
                        onEdit = {},
                        onRerun = { rerun = true },
                    )
                }
            }
            onNodeWithTag("panel").saveUiArtifacts("run")
            onNodeWithText("FAILED · Exit 1 · Atlas service").assertIsDisplayed()
            onNodeWithContentDescription("Disable line wrap").performClick()
            onNodeWithContentDescription("Wrap lines").performClick()
            onNodeWithContentDescription("Rerun Atlas service").performClick()
            assertTrue(rerun)
        }

    @Test
    fun scaledProblemsKeepTheFirstResultReachable() {
        for ((scale, framed) in listOf(1.25f to false, 1.5f to false, 1.75f to false, 2f to false, 2f to true)) {
            val variant = if (framed) "frame" else scale.toString()
            runComposeUiTest {
                setContent {
                    // The viewport starts below the native window frame.
                    val titleHeight = if (framed) Dimensions.titleBarHeight * scale else 0f
                    Box(Modifier.size(640.dp, (420f - titleHeight).dp)) {
                        JetaProgTheme(darkTheme = scale != 1.5f, uiScale = scale) {
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val expanded = needsPanelWorkspace(maxHeight)
                                val top =
                                    Dimensions.menuBarHeight + if (expanded) 0 else Dimensions.mainToolbarHeightFilled
                                val bottom = if (expanded) Dimensions.statusBarHeight.dp else Spacing.none.dp
                                Box(Modifier.fillMaxSize().padding(top = top.dp, bottom = bottom)) {
                                    BottomPanel(
                                        BottomTab.PROBLEMS,
                                        problems.size,
                                        onSelectTab = {},
                                        onClose = {},
                                        modifier =
                                            Modifier
                                                .testTag(
                                                    "panel",
                                                ).then(if (expanded) Modifier.fillMaxHeight() else Modifier),
                                    ) {
                                        ProblemsContent(problems)
                                    }
                                }
                            }
                        }
                    }
                }
                onNodeWithTag("panel").saveUiArtifacts("responsive-problems-$variant")
                val message = onNodeWithText(issues[6].message, useUnmergedTree = true).assertIsDisplayed()
                val bounds = message.fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.height >= message.fetchSemanticsNode().size.height - 1)
                onNodeWithContentDescription("Close panel").assertIsDisplayed()
            }
        }
    }

    @Test
    fun shortDebuggerKeepsWatchInputAndExistingWatchVisible() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(512.dp, 238.dp)) {
                        BottomPanel(BottomTab.DEBUGGER, 0, onSelectTab = {}, onClose = {}) {
                            DebugBottomContent(paused, {}, {}, {})
                        }
                    }
                }
            }
            onNodeWithContentDescription("Watch expression").assertIsDisplayed()
            onNodeWithText("session.latency").assertIsDisplayed()
            onNodeWithText("session").assertIsDisplayed()
        }

    @Test
    fun arrowKeysAndEnterNavigateToTheFocusedProblem() =
        runComposeUiTest {
            var opened: WorkspaceDiagnostic? = null
            setContent { Fixture { ProblemsContent(problems, { opened = it }) } }
            val error = onNodeWithText(issues[6].message)
            error.performSemanticsAction(SemanticsActions.RequestFocus)
            error.performKeyInput { pressKey(Key.DirectionDown) }
            val next = onNodeWithText(issues.first().message)
            next.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            assertEquals(problems.first(), opened)
        }

    @Test
    fun bottomTabsDistinguishBuildAndRun() =
        runComposeUiTest {
            val current = mutableStateOf(BottomTab.RUN)
            setContent {
                JetaProgTheme {
                    BottomPanel(current.value, 0, onSelectTab = { current.value = it }, onClose = {}) {}
                }
            }
            onNodeWithText("Run").assertIsSelected()
            onNodeWithText("Build").performClick().assertIsSelected()
            onNodeWithText("Run").performClick().assertIsSelected()
        }

    @Composable
    private fun Fixture(
        dark: Boolean = true,
        content: @Composable () -> Unit,
    ) {
        JetaProgTheme(darkTheme = dark) {
            Box(Modifier.size(520.dp, 196.dp).background(LocalIntelliJColors.current.background).testTag("panel")) {
                content()
            }
        }
    }
}
