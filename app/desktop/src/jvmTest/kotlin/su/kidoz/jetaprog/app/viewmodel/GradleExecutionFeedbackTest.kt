package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.mcp.McpBuildHistory
import su.kidoz.jetaprog.build.gradle.GradleOutput
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionEvent
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import su.kidoz.jetaprog.build.gradle.state.GradleIntent
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.build.gradle.state.OutputType
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The toolbar must reflect task outcomes even when no BuildFinished event arrives. */
@OptIn(ExperimentalCoroutinesApi::class)
class GradleExecutionFeedbackTest {
    private val service = mockk<GradleExecutionService>(relaxUnitFun = true)
    private val history = McpBuildHistory()
    private lateinit var model: GradleViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { service.discoverTasks(any()) } answers { Result.success(firstArg()) }
        model = GradleViewModel(service, MutableStateFlow(GradleState()), history)
        model.dispatch(GradleIntent.Initialize("/atlas"))
    }

    @AfterTest
    fun tearDown() {
        model.dispose()
        Dispatchers.resetMain()
    }

    @Test
    fun blockedBuildDoesNotChangeHistoryAndReviewedTaskDoesNotRequestEditorWrites() =
        runTest {
            model.dispose()
            var requests = 0
            model =
                GradleViewModel(service, MutableStateFlow(GradleState()), history) {
                    requests++
                    false
                }
            model.dispatch(GradleIntent.Initialize("/atlas"))
            model.dispatch(GradleIntent.RunTask("build"))
            assertNull(model.state.value.runId)
            assertFalse(model.state.value.isRunning)
            every { service.runTask(any(), any(), any(), any()) } returns flow { awaitCancellation() }
            assertNotNull(model.startReviewedTask(":test"))
            assertEquals(1, requests)
        }

    @Test
    fun reviewedRunClaimsAnIdlePanelAndRetainsItsOwnResult() =
        runTest {
            every { service.runTask(any(), any(), any(), any()) } returns flow { awaitCancellation() }
            var receipt: String? = null
            val first = assertNotNull(model.startReviewedTask(":test") { receipt = it })
            assertEquals(first, receipt)
            assertNull(model.startReviewedTask(":other"))
            assertEquals(first, model.state.value.runId)
            model.dispatch(GradleIntent.CancelTask)
            assertEquals(first, model.state.value.runId)
            model.dispatch(GradleIntent.RunTask(":test"))
            assertNotEquals(first, model.state.value.runId)
            val snapshot = assertIs<ToolResult.Success>(history.lookup(model.state.value, first))
            assertContains(snapshot.structuredContent.toString(), "cancelled")
            assertFalse(model.cancelReviewedTask(first))
            assertTrue(model.state.value.isRunning)
            assertTrue(model.cancelReviewedTask(requireNotNull(model.state.value.runId)))
            assertFalse(model.state.value.isRunning)
            coVerify(exactly = 0) { service.discoverTasks(any()) }
        }

    @Test
    fun discoveryRetriesAfterFailureAndResetsForAnotherProject() {
        var attempts = 0
        coEvery { service.discoverTasks(any()) } coAnswers {
            attempts++
            if (attempts == 1) {
                Result.failure(IllegalStateException("Missing wrapper"))
            } else {
                Result.success(firstArg())
            }
        }
        model.dispatch(GradleIntent.ToggleVisibility)
        assertFalse(model.state.value.tasksDiscovered)
        model.dispatch(GradleIntent.ToggleVisibility)
        model.dispatch(GradleIntent.ToggleVisibility)
        assertTrue(model.state.value.tasksDiscovered)
        coVerify(exactly = 2) { service.discoverTasks(match { it.rootPath == "/atlas" }) }

        model.dispatch(GradleIntent.ToggleVisibility)
        model.dispatch(GradleIntent.Initialize("/other"))
        assertFalse(model.state.value.tasksDiscovered)
        coVerify(exactly = 0) { service.discoverTasks(match { it.rootPath == "/other" }) }
        model.dispatch(GradleIntent.RefreshTasks)
        assertTrue(model.state.value.tasksDiscovered)
        coVerify(exactly = 1) { service.discoverTasks(match { it.rootPath == "/other" }) }
    }

    @Test
    fun scriptDiagnosticsSpanBothStreamsAndResetBetweenRuns() {
        every { service.runTask(any(), any(), any(), any()) } returns
            flow {
                emit(GradleExecutionEvent.Output(GradleOutput.Stdout("Build file '/atlas/build.gradle' line: 2")))
                val error = GradleOutput.Stderr("Invalid syntax @ line 2, column 4.")
                emit(GradleExecutionEvent.Output(error))
                emit(GradleExecutionEvent.Output(error))
                emit(GradleExecutionEvent.Output(GradleOutput.BuildFinished(false, 1)))
            }
        repeat(2) {
            model.dispatch(GradleIntent.RunTask(":build"))
            val diagnostic =
                model.state.value.diagnostics
                    .single()
            assertEquals("/atlas/build.gradle", diagnostic.filePath)
            assertEquals(3, diagnostic.position.column)
        }
    }

    @Test
    fun launchFailureIsReportedAsFailed() {
        every { service.runTask(any(), any(), any(), any()) } returns flow { error("Missing wrapper") }
        model.dispatch(GradleIntent.RunTask(":build"))
        val state = model.state.value
        assertFalse(state.isRunning)
        assertEquals(false, state.lastBuildResult?.success)
        assertEquals(":build", state.lastBuildResult?.taskPath)
        assertTrue(
            state.output
                .last()
                .text
                .contains("Missing wrapper"),
        )
    }

    @Test
    fun cancellationIsDistinctFromFailureAndResetsOnNextBuild() {
        every { service.runTask(any(), any(), any(), any()) } returns flow { awaitCancellation() }
        model.dispatch(GradleIntent.RunTask(":test"))
        model.dispatch(GradleIntent.CancelTask)
        val stopped = model.state.value
        assertFalse(stopped.isRunning)
        assertEquals(":test", stopped.cancelledTask)
        assertNull(stopped.lastBuildResult)
        assertEquals(OutputType.INFO, stopped.output.last().type)
        model.dispatch(GradleIntent.RunTask(":build"))
        assertTrue(model.state.value.isRunning)
        assertNull(model.state.value.cancelledTask)
    }
}
