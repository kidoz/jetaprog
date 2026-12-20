package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugStatus
import su.kidoz.jetaprog.app.ui.debug.WatchEvaluation
import su.kidoz.jetaprog.dap.protocol.DapStackFrame
import su.kidoz.jetaprog.dap.protocol.DapThread
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.protocol.EvaluateResponseBody
import su.kidoz.jetaprog.dap.service.BreakpointState
import su.kidoz.jetaprog.dap.service.DebugOutput
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DebugSession
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.dap.service.UserBreakpoint
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Breakpoints are stored without a debug session. Stepping does nothing until one exists.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DebugViewModelPerformTest {
    private val scope = CoroutineScope(SupervisorJob())

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun togglesABreakpointAndLeavesSteppingIdle() =
        runTest {
            val service = DebugService(mockk<ProcessExecutor>(relaxed = true), scope)
            val viewModel = DebugViewModel(service, "/proj", mockk<FileSystem>(relaxed = true))
            try {
                val added = viewModel.perform(DebugIntent.ToggleBreakpoint("/proj/src/A.kt", 4))
                assertEquals(listOf("/proj/src/A.kt:4"), added.breakpoints.map { it.id })
                assertEquals(DebugStatus.TERMINATED, added.status)

                val removed = viewModel.perform(DebugIntent.ToggleBreakpoint("/proj/src/A.kt", 4))
                assertEquals(emptyList(), removed.breakpoints.map { it.id })

                val stepped = viewModel.perform(DebugIntent.StepOver)
                assertEquals(DebugStatus.TERMINATED, stepped.status)
                assertFalse(stepped.hasSession)
            } finally {
                viewModel.dispose()
                service.dispose()
            }
        }

    @Test
    fun editorTogglePreservesConditionsUntilExplicitRemoval() =
        runTest {
            val service = DebugService(mockk<ProcessExecutor>(relaxed = true), scope)
            val model = DebugViewModel(service, "/proj", mockk<FileSystem>(relaxed = true))
            try {
                val file = "/proj/Checkout.cs"
                val toggle = DebugIntent.ToggleLineBreakpoint(file, 7)
                val edit = DebugIntent.SetBreakpointCondition(file, 7, " count > 10 ")
                val added = model.perform(edit).breakpoints.single()
                assertEquals("count > 10", added.condition)
                assertEquals(added.copy(enabled = false), model.perform(toggle).breakpoints.single())
                assertEquals(added, model.perform(toggle).breakpoints.single())
                model.perform(DebugIntent.SetBreakpointsMuted(true))
                model.perform(DebugIntent.SetBreakpointEnabled(added.id, false))
                assertEquals(added, model.perform(toggle).breakpoints.single())
                assertTrue(model.state.value.breakpointsMuted)
                assertTrue(model.perform(DebugIntent.RemoveBreakpoint(added.id)).breakpoints.isEmpty())
                assertTrue(model.perform(DebugIntent.RemoveBreakpoint(added.id)).breakpoints.isEmpty())
                model.perform(toggle)
                model.perform(edit)
                val cleared = model.perform(edit.copy(condition = " "))
                assertNull(cleared.breakpoints.single().condition)
                assertTrue(model.perform(toggle).breakpoints.isEmpty())
                model.perform(edit)
                assertTrue(model.perform(DebugIntent.ToggleBreakpoint(file, 7)).breakpoints.isEmpty())
            } finally {
                model.dispose()
                service.dispose()
            }
        }

    @Test
    fun expansionIsCycleSafeAndFailuresAreRetryable() {
        val root = DapVariable("node", "Node", variablesReference = 9)
        val tree = DebugVariables(listOf(root))
        assertTrue(tree.toggle(9))
        assertTrue(tree.rows().single().loading)
        tree.complete(9, Result.failure(IllegalStateException("Disconnected")))
        assertEquals("Disconnected", tree.rows().single().failure)
        assertTrue(tree.toggle(9))
        tree.complete(9, Result.success(listOf(root.copy(name = "self"))))
        assertEquals(listOf("node", "self"), tree.rows().map { it.name })
        assertFalse(tree.rows().last().expandable)
        assertFalse(tree.toggle(9))
        assertEquals(1, tree.rows().size)
        assertFalse(tree.toggle(9))
        assertEquals(2, tree.rows().size)
    }

    private val session = mockk<DebugSession>(relaxed = true)
    private val top = DapStackFrame(1, "read", line = 23, column = 1)
    private val caller = DapStackFrame(2, "main", line = 45, column = 1)
    private val frame = MutableStateFlow(top)
    private val status = MutableStateFlow(DebugState.PAUSED)

    private val output = MutableStateFlow(emptyList<DebugOutput>())
    private val managed = MutableStateFlow(emptyMap<String, BreakpointState>())

    private fun pausedModel(): DebugViewModel {
        val service = mockk<DebugService>()
        every { session.output } returns output
        every { session.state } returns status
        every { session.stackFrames } returns MutableStateFlow(listOf(top, caller))
        every { session.selectedFrame } returns frame
        every { session.threads } returns MutableStateFlow(listOf(DapThread(1, "main")))
        every { session.currentThread } returns MutableStateFlow(1)
        every { session.variables } returns
            MutableStateFlow(listOf(DapVariable("root", "List", variablesReference = 7)))
        every { session.breakpointManager.breakpoints } returns managed
        every { service.sessions } returns MutableStateFlow(mapOf("test" to session))
        return DebugViewModel(service, "/proj", mockk<FileSystem>(relaxed = true))
    }

    @Test
    fun runToCursorClearsItsTargetOnFailureAndOnAnInterveningPause() =
        runTest {
            val model = pausedModel()
            val run = DebugIntent.RunToCursor("/src/Main.kt", 37)
            try {
                runCurrent()
                coEvery { session.runToCursor(run.file, run.line) } returns
                    Result.failure(IllegalStateException("No executable code"))
                val failed = model.perform(run)
                assertEquals("No executable code", failed.commandError)
                assertEquals(null, failed.cursorTarget)
                coEvery { session.runToCursor(run.file, run.line) } returns Result.success(Unit)
                model.perform(run)
                status.value = DebugState.RUNNING
                runCurrent()
                assertEquals(
                    37,
                    model.state.value.cursorTarget
                        ?.line,
                )
                assertTrue(
                    model.state.value.breakpoints
                        .isEmpty(),
                )
                model.perform(run)
                coVerify(exactly = 2) { session.runToCursor(run.file, run.line) }
                status.value = DebugState.PAUSED
                runCurrent()
                assertEquals(null, model.state.value.cursorTarget)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun breakpointGroupRemovalSynchronizesEachSourceIncludingAnEmptyFile() =
        runTest {
            val model = pausedModel()
            try {
                runCurrent()
                val add = DebugIntent.SetBreakpointProperties("/src/A.kt", 2, true, false, null, 3, true, "Checkout")
                model.perform(add)
                model.perform(add.copy(line = 3))
                model.perform(add.copy(file = "/src/B.kt"))
                val all = model.perform(add.copy(line = 7, group = "Other")).breakpoints
                val keep = all.last().copy(enabled = false)
                val remove = all.dropLast(1).map { it.id }.toSet()
                val apply = DebugIntent.ApplyBreakpoints(listOf(keep), emptySet(), removedIds = remove)
                assertEquals(listOf(keep), model.perform(apply).breakpoints)
                val manager = session.breakpointManager
                val remaining = UserBreakpoint("/src/A.kt", 7, hitCondition = "3", enabled = false)
                coVerify(exactly = 1) { manager.replaceFileBreakpoints("/src/A.kt", listOf(remaining)) }
                coVerify(exactly = 1) { manager.replaceFileBreakpoints("/src/B.kt", emptyList()) }
                coVerify(exactly = 0) { manager.removeBreakpoint(any(), any()) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun gutterPropertiesReachTheAdapterTogetherWithoutAnIntermediatePlainStop() =
        runTest {
            val model = pausedModel()
            try {
                runCurrent()
                val file = "/src/Loop.cs"
                val add = DebugIntent.SetBreakpointProperties(file, 8, false, true, " i > 1 ", 4, true)
                val marker = model.perform(add).breakpoints.single()
                val token = checkNotNull(marker.temporaryId)
                val manager = session.breakpointManager
                coVerify(exactly = 1) { manager.addBreakpoint(file, 8, "i > 1", "4", null, false, token) }
                model.perform(add.copy(enabled = true, hitCount = 6, condition = "i > 2", create = false))
                val expected = UserBreakpoint(file, 8, "i > 2", "6", temporaryId = token)
                coVerify(exactly = 1) { manager.editBreakpoints(listOf(expected)) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun dependentBreakpointCreatedWhilePausedReceivesActivationFromItsSession() =
        runTest {
            val model = pausedModel()
            try {
                runCurrent()
                val add = DebugIntent.SetBreakpointProperties("/A.kt", 2, true, false, null, null, true)
                val trigger = model.perform(add).breakpoints.single()
                val child = add.copy(file = "/B.kt", triggerId = trigger.id)
                val linked = model.perform(child).breakpoints
                val key = checkNotNull(linked.first().triggerKey)
                val source = UserBreakpoint("/A.kt", 2, triggerKey = key)
                val target =
                    UserBreakpoint("/B.kt", 2, triggerKey = checkNotNull(linked.last().triggerKey), dependsOn = key)
                val manager = session.breakpointManager
                coVerify(exactly = 1) { manager.replaceFileBreakpoints("/B.kt", listOf(target)) }
                coVerify(exactly = 1) { manager.editBreakpoints(listOf(source)) }
                managed.value = mapOf(target.id to BreakpointState(target))
                runCurrent()
                assertFalse(
                    model.state.value.breakpoints
                        .last()
                        .activated,
                )
                managed.value = mapOf(target.id to BreakpointState(target, verified = true, waiting = false))
                runCurrent()
                assertTrue(
                    model.state.value.breakpoints
                        .last()
                        .activated,
                )
                val clear = child.copy(create = false, triggerId = null)
                assertFalse(
                    model
                        .perform(clear)
                        .breakpoints
                        .last()
                        .activated,
                )
                val immediate = target.copy(dependsOn = null)
                coVerify(exactly = 1) { manager.editBreakpoints(listOf(source, immediate)) }
                val undone = model.perform(DebugIntent.UndoTrigger).breakpoints.last()
                assertEquals(key, undone.dependsOn)
                assertFalse(undone.activated)
                coVerify(exactly = 1) { manager.editBreakpoints(listOf(source, target)) }
                assertEquals(
                    null,
                    model
                        .perform(DebugIntent.RedoTrigger)
                        .breakpoints
                        .last()
                        .dependsOn,
                )
                coVerify(exactly = 2) { manager.editBreakpoints(listOf(source, immediate)) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun consumedTemporaryMarkerDisappearsWhileTheDebuggerRemainsPaused() =
        runTest {
            val model = pausedModel()
            try {
                runCurrent()
                val add = DebugIntent.SetTemporaryBreakpoint("/src/Main.kt", 23, true)
                val marker = model.perform(add).breakpoints.single()
                val token = checkNotNull(marker.temporaryId)
                val bp = UserBreakpoint(add.file, add.line, temporaryId = token)
                managed.value = mapOf(bp.id to BreakpointState(bp, verified = true))
                runCurrent()
                assertTrue(
                    model.state.value.breakpoints
                        .single()
                        .verified,
                )
                every { session.breakpointManager.wasConsumed(token) } returns true
                managed.value = emptyMap()
                runCurrent()
                assertTrue(
                    model.state.value.breakpoints
                        .isEmpty(),
                )
                assertEquals(DebugStatus.PAUSED, model.state.value.status)
                val replacement = model.perform(add).breakpoints.single()
                assertTrue(replacement.temporaryId != token)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun consoleShowsEarlyAndLiveOutputWithoutChangingExecutionState() =
        runTest {
            val first = DebugOutput("console", "n=1", "/src/Main.kt", 2)
            output.value = listOf(first)
            status.value = DebugState.RUNNING
            val model = pausedModel()
            try {
                runCurrent()
                assertEquals(listOf(first), model.state.value.console)
                output.value = listOf(first, first.copy(output = "n=2"))
                runCurrent()
                assertEquals(output.value, model.state.value.console)
                assertEquals(DebugStatus.RUNNING, model.state.value.status)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun quickEvaluationDropsLateRepliesOnFrameChangeOrDismissal() =
        runTest {
            every { session.isDotNet } returns true
            every { session.exceptionError } returns MutableStateFlow(null)
            val reply = CompletableDeferred<EvaluateResponseBody>()
            coEvery { session.quickEvaluate("value", 1) } coAnswers { Result.success(reply.await()) }
            coEvery { session.quickEvaluate("value", 2) } returns Result.success(EvaluateResponseBody("42", "int"))
            val model = pausedModel()
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate("value"))
                val pending = launch { model.perform(DebugIntent.EvaluateExpression("value")) }
                runCurrent()
                assertTrue(
                    model.state.value.quickEvaluation
                        ?.loading == true,
                )
                model.perform(DebugIntent.CloseQuickEvaluate)
                assertNull(model.state.value.quickEvaluation)
                model.perform(DebugIntent.OpenQuickEvaluate("value"))
                frame.value = caller
                runCurrent()
                assertNull(model.state.value.quickEvaluation)
                model.perform(DebugIntent.OpenQuickEvaluate("value"))
                val fresh = model.perform(DebugIntent.EvaluateExpression("value"))
                assertEquals("42", fresh.quickEvaluation?.result)
                reply.complete(EvaluateResponseBody("stale"))
                pending.join()
                assertEquals(
                    "42",
                    model.state.value.quickEvaluation
                        ?.result,
                )
                assertTrue(
                    model.state.value.watches
                        .isEmpty(),
                )
                status.value = DebugState.RUNNING
                runCurrent()
                assertNull(model.perform(DebugIntent.OpenQuickEvaluate("value")).quickEvaluation)
            } finally {
                model.dispose()
            }
        }

    private fun evaluationModel(): DebugViewModel {
        every { session.isDotNet } returns true
        every { session.exceptionError } returns MutableStateFlow(null)
        coEvery { session.quickEvaluate("data", 1) } returns
            Result.success(EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7))
        return pausedModel()
    }

    @Test
    fun historyRecordsOnlyExplicitRequestsAndResetsWithTheSession() =
        runTest {
            val model = evaluationModel()
            coEvery { session.quickEvaluate(any(), 1) } returns Result.success(EvaluateResponseBody("42"))
            coEvery { session.quickEvaluate("bad", 1) } returns Result.failure(IllegalStateException("unknown"))
            try {
                runCurrent()

                suspend fun submit(expression: String) = model.perform(DebugIntent.EvaluateExpression(expression))

                assertTrue(submit("closed").evaluationHistory.isEmpty())
                model.perform(DebugIntent.OpenQuickEvaluate("draft"))
                assertTrue(submit("   ").evaluationHistory.isEmpty())
                submit("  x  ")
                submit("X")
                assertEquals("unknown", submit("bad").quickEvaluation?.error)
                val expected = listOf("x", "bad", "X")
                assertEquals(expected, submit("x").evaluationHistory)
                model.perform(DebugIntent.CloseQuickEvaluate)
                val recalled = model.perform(DebugIntent.OpenQuickEvaluate("bad"))
                assertEquals(expected, recalled.evaluationHistory)
                assertNull(recalled.quickEvaluation?.error)
                coVerify(exactly = 4) { session.quickEvaluate(any(), any()) }
                frame.value = caller
                runCurrent()
                assertEquals(expected, model.state.value.evaluationHistory)
                assertNull(model.state.value.quickEvaluation)
                status.value = DebugState.RUNNING
                runCurrent()
                assertEquals(expected, model.state.value.evaluationHistory)
                status.value = DebugState.STOPPED
                runCurrent()
                assertTrue(
                    model.state.value.evaluationHistory
                        .isEmpty(),
                )
            } finally {
                model.dispose()
            }
        }

    @Test
    fun removingHistoryUsesExactExpressionsAndKeepsTheEvaluationAndWatch() =
        runTest {
            val model = evaluationModel()
            coEvery { session.quickEvaluate("Data", 1) } returns Result.success(EvaluateResponseBody("42"))
            coEvery { session.quickEvaluate("bad", 1) } returns Result.failure(IllegalStateException("unknown"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                model.perform(DebugIntent.EvaluateExpression("Data"))
                model.perform(DebugIntent.EvaluateExpression("bad"))
                model.perform(DebugIntent.EvaluateExpression("data"))
                val saved = model.perform(DebugIntent.AddWatch("data"))
                val remove = DebugIntent.RemoveEvaluationHistoryEntry("data")
                val removed = model.perform(remove)
                assertEquals(saved.copy(evaluationHistory = listOf("bad", "Data")), removed)
                assertEquals(removed, model.perform(remove))
                val remaining = model.perform(DebugIntent.RemoveEvaluationHistoryEntry("bad"))
                assertEquals(listOf("Data"), remaining.evaluationHistory)
                coVerify(exactly = 3) { session.quickEvaluate(any(), any()) }
                coVerify(exactly = 0) { session.evaluateWatch(any(), any()) }
                val submitted = model.perform(DebugIntent.EvaluateExpression("data"))
                assertEquals(listOf("data", "Data"), submitted.evaluationHistory)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun pinnedHistorySurvivesRecentEvictionWithoutDuplicatesOrExtraEvaluations() =
        runTest {
            val model = evaluationModel()
            coEvery { session.quickEvaluate(any(), 1) } returns Result.success(EvaluateResponseBody("42"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                val pin = DebugIntent.SetEvaluationHistoryPinned("count", true)
                val initial = model.perform(DebugIntent.EvaluateExpression("count"))
                assertEquals(initial, model.perform(pin.copy(expression = "unknown")))
                val pinned = model.perform(pin)
                assertEquals(
                    initial.copy(evaluationHistory = emptyList(), pinnedEvaluationHistory = listOf("count")),
                    pinned,
                )
                assertEquals(pinned, model.perform(pin))
                model.perform(DebugIntent.EvaluateExpression("Count"))
                model.perform(pin.copy(expression = "Count"))
                repeat(22) { model.perform(DebugIntent.EvaluateExpression("expr$it")) }
                val repeated = model.perform(DebugIntent.EvaluateExpression("count"))
                assertEquals(listOf("Count", "count"), repeated.pinnedEvaluationHistory)
                assertEquals((21 downTo 2).map { "expr$it" }, repeated.evaluationHistory)
                val unpinned = model.perform(pin.copy(pinned = false))
                assertEquals(listOf("Count"), unpinned.pinnedEvaluationHistory)
                assertEquals(listOf("count") + (21 downTo 3).map { "expr$it" }, unpinned.evaluationHistory)
                val removed = model.perform(DebugIntent.RemoveEvaluationHistoryEntry("Count"))
                assertTrue(removed.pinnedEvaluationHistory.isEmpty())
                assertEquals(unpinned.evaluationHistory, removed.evaluationHistory)
                model.perform(pin)
                val cleared = model.perform(DebugIntent.ClearEvaluationHistory)
                assertTrue(cleared.pinnedEvaluationHistory.isEmpty())
                assertTrue(cleared.evaluationHistory.isEmpty())
                assertEquals(repeated.quickEvaluation, cleared.quickEvaluation)
                coVerify(exactly = 25) { session.quickEvaluate(any(), any()) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun pinsSurviveFrameChangesButNeverLeaveTheDebugSession() =
        runTest {
            val model = evaluationModel()
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                model.perform(DebugIntent.EvaluateExpression("data"))
                val saved = model.perform(DebugIntent.AddWatch("data"))
                val pinned = model.perform(DebugIntent.SetEvaluationHistoryPinned("data", true))
                assertEquals(saved.watches, pinned.watches)
                assertEquals(saved.quickEvaluation, pinned.quickEvaluation)
                assertTrue(model.idleState().pinnedEvaluationHistory.isEmpty())
                model.perform(DebugIntent.CloseQuickEvaluate)
                model.perform(DebugIntent.RemoveWatch("data"))
                frame.value = caller
                runCurrent()
                assertEquals(listOf("data"), model.state.value.pinnedEvaluationHistory)
                status.value = DebugState.RUNNING
                runCurrent()
                assertEquals(listOf("data"), model.state.value.pinnedEvaluationHistory)
                status.value = DebugState.STOPPED
                runCurrent()
                assertTrue(
                    model.state.value.pinnedEvaluationHistory
                        .isEmpty(),
                )
                coVerify(exactly = 1) { session.quickEvaluate(any(), any()) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun draggingAPinShiftsOnlyVisiblePinsAndRejectsStaleOrInvalidDrops() =
        runTest {
            val model = evaluationModel()
            coEvery { session.quickEvaluate(any(), 1) } returns Result.success(EvaluateResponseBody("42"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                val original = listOf("data.First", "hidden", "data.Next", "data.Last")
                for (expression in original.reversed()) {
                    model.perform(DebugIntent.EvaluateExpression(expression))
                    model.perform(DebugIntent.SetEvaluationHistoryPinned(expression, true))
                }
                model.perform(DebugIntent.EvaluateExpression("data.Recent"))
                val saved = model.perform(DebugIntent.AddWatch("data.Recent"))
                val visible = listOf("data.First", "data.Next", "data.Last")
                val drop = DebugIntent.MovePinnedEvaluation("data.First", "data.Last", visible)
                val moved = model.perform(drop)
                val reordered = listOf("data.Next", "hidden", "data.Last", "data.First")
                assertEquals(saved.copy(pinnedEvaluationHistory = reordered), moved)
                assertEquals(moved, model.perform(drop))
                assertEquals(moved, model.perform(drop.copy(visiblePins = reordered, target = "data.First")))
                assertEquals(moved, model.perform(drop.copy(visiblePins = reordered, target = "data.Recent")))
                assertEquals(moved, model.perform(drop.copy(visiblePins = reordered + "data.Recent")))
                val restore = DebugIntent.MovePinnedEvaluation("data.First", "data.Next", reordered - "hidden")
                assertEquals(saved, model.perform(restore))
                coVerify(exactly = 5) { session.quickEvaluate(any(), any()) }
                coVerify(exactly = 0) { session.evaluateWatch(any(), any()) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun swappingVisiblePinsKeepsHiddenPositionsAndIgnoresStaleMovesWithoutEvaluating() =
        runTest {
            val model = evaluationModel()
            coEvery { session.quickEvaluate(any(), 1) } returns Result.success(EvaluateResponseBody("42"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                for (expression in listOf("Data", "other", "data")) {
                    model.perform(DebugIntent.EvaluateExpression(expression))
                    model.perform(DebugIntent.SetEvaluationHistoryPinned(expression, true))
                }
                model.perform(DebugIntent.EvaluateExpression("recent"))
                val saved = model.perform(DebugIntent.AddWatch("recent"))
                assertEquals(listOf("data", "other", "Data"), saved.pinnedEvaluationHistory)
                val swap = DebugIntent.SwapPinnedEvaluations("data", "Data")
                val moved = model.perform(swap)
                assertEquals(saved.copy(pinnedEvaluationHistory = listOf("Data", "other", "data")), moved)
                assertEquals(moved, model.perform(swap))
                assertEquals(moved, model.perform(DebugIntent.SwapPinnedEvaluations("data", "data")))
                assertEquals(moved, model.perform(DebugIntent.SwapPinnedEvaluations("recent", "data")))
                assertEquals(moved, model.perform(DebugIntent.SwapPinnedEvaluations("Data", "missing")))
                coVerify(exactly = 4) { session.quickEvaluate(any(), any()) }
                coVerify(exactly = 0) { session.evaluateWatch(any(), any()) }
                model.perform(DebugIntent.CloseQuickEvaluate)
                model.perform(DebugIntent.OpenQuickEvaluate("other"))
                val repeated = model.perform(DebugIntent.EvaluateExpression("other"))
                assertEquals(moved.pinnedEvaluationHistory, repeated.pinnedEvaluationHistory)
                val restored = model.perform(DebugIntent.SwapPinnedEvaluations("Data", "data"))
                assertEquals(saved.pinnedEvaluationHistory, restored.pinnedEvaluationHistory)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun clearingUnpinnedHistoryPreservesPinOrderAndTheCurrentEvaluationAndWatch() =
        runTest {
            val model = evaluationModel()
            coEvery { session.quickEvaluate("Data", 1) } returns Result.success(EvaluateResponseBody("42"))
            coEvery { session.quickEvaluate("bad", 1) } returns Result.failure(IllegalStateException("unknown"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                model.perform(DebugIntent.EvaluateExpression("Data"))
                model.perform(DebugIntent.SetEvaluationHistoryPinned("Data", true))
                model.perform(DebugIntent.EvaluateExpression("bad"))
                model.perform(DebugIntent.SetEvaluationHistoryPinned("bad", true))
                model.perform(DebugIntent.EvaluateExpression("data"))
                val saved = model.perform(DebugIntent.AddWatch("data"))
                assertEquals(listOf("bad", "Data"), saved.pinnedEvaluationHistory)
                assertEquals(listOf("data"), saved.evaluationHistory)
                val cleared = model.perform(DebugIntent.ClearUnpinnedEvaluationHistory)
                assertEquals(saved.copy(evaluationHistory = emptyList()), cleared)
                assertEquals(cleared, model.perform(DebugIntent.ClearUnpinnedEvaluationHistory))
                coVerify(exactly = 3) { session.quickEvaluate(any(), any()) }
                coVerify(exactly = 0) { session.evaluateWatch(any(), any()) }
                val allCleared = model.perform(DebugIntent.ClearEvaluationHistory)
                assertEquals(cleared.copy(pinnedEvaluationHistory = emptyList()), allCleared)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun historyIsBoundedAndClearingItKeepsTheCurrentResult() =
        runTest {
            val model = evaluationModel()
            coEvery { session.quickEvaluate(any(), 1) } returns Result.success(EvaluateResponseBody("42"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                repeat(23) { model.perform(DebugIntent.EvaluateExpression("expr$it")) }
                val latest = model.state.value
                assertEquals((22 downTo 3).map { "expr$it" }, latest.evaluationHistory)
                assertTrue(model.idleState().evaluationHistory.isEmpty())
                val cleared = model.perform(DebugIntent.ClearEvaluationHistory)
                assertTrue(cleared.evaluationHistory.isEmpty())
                assertEquals(latest.quickEvaluation, cleared.quickEvaluation)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun variableWatchesUseAdapterExpressionsAndReuseIndependentCachedResults() =
        runTest {
            val model = evaluationModel()
            val client = session.client
            val array =
                DapVariable("Values", "{int[1]}", "int[]", evaluateName = "  data.Values  ", variablesReference = 8)
            val item = DapVariable("[0]", "42", evaluateName = "data.Values[0]")
            coEvery { client.variables(7) } returns
                Result.success(listOf(array, DapVariable("group", "", evaluateName = " ")))
            coEvery { client.variables(8) } returns Result.success(listOf(item))
            coEvery { session.evaluateWatch(any(), 2) } returns Result.success(EvaluateResponseBody("new frame"))
            try {
                runCurrent()
                val locals = model.perform(DebugIntent.ToggleVariable(7)).variables
                assertNull(locals.last().evaluateName)
                assertTrue(model.perform(DebugIntent.AddVariableWatch(locals.last())).watches.isEmpty())
                val expanded = model.perform(DebugIntent.ToggleVariable(8)).variables
                val source = expanded[1]
                assertTrue(source.expanded)
                val add = DebugIntent.AddVariableWatch(source)
                val saved = model.perform(add)
                assertEquals(expanded, saved.variables)
                val watch = saved.watches.single()
                assertEquals("data.Values", watch.expr)
                assertEquals(array.value, watch.value)
                assertEquals(WatchEvaluation.COMPLETE, watch.evaluation)
                val root = watch.variables.single()
                assertEquals(0, root.depth)
                assertEquals(watch.expr, root.name)
                assertFalse(root.expanded)
                assertEquals(source.kind, root.kind)
                val nested = model.perform(DebugIntent.ToggleWatchVariable(watch.id, 8))
                val element =
                    nested.watches
                        .single()
                        .variables
                        .last()
                val added = model.perform(DebugIntent.AddVariableWatch(element))
                assertEquals(listOf("data.Values", "data.Values[0]"), added.watches.map { it.expr })
                assertEquals("42", added.watches.last().value)
                assertEquals(nested.watches.single(), added.watches.first())
                val disabled = model.perform(DebugIntent.SetWatchEnabled(watch.id, false))
                assertEquals(disabled.watches, model.perform(add).watches)
                coVerify(exactly = 0) { session.evaluateWatch(any(), 1) }
                frame.value = caller
                runCurrent()
                val refreshed = model.state.value.watches
                assertEquals("new frame", refreshed.last().value)
                assertFalse(refreshed.first().enabled)
                model.perform(DebugIntent.RemoveWatch(watch.id))
                assertEquals(listOf(refreshed.last()), model.perform(add).watches)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun disabledVariableWatchStartsEmptyAndOnlyRefreshesOnRequest() =
        runTest {
            val model = evaluationModel()
            val client = session.client
            val array = DapVariable("Values", "{int[1]}", "int[]", evaluateName = "data.Values", variablesReference = 8)
            coEvery { client.variables(7) } returns Result.success(listOf(array))
            coEvery { client.variables(8) } returns Result.success(listOf(DapVariable("[0]", "42")))
            coEvery { session.evaluateWatch("data.Values", 2) } returns
                Result.success(EvaluateResponseBody("{int[2]}", "int[]", variablesReference = 9))
            try {
                runCurrent()
                model.perform(DebugIntent.ToggleVariable(7))
                val rows = model.perform(DebugIntent.ToggleVariable(8)).variables
                val source = rows[1]
                assertTrue(source.expanded)
                val saved = model.perform(DebugIntent.AddVariableWatch(source, enabled = false))
                assertEquals(rows, saved.variables)
                val watch = saved.watches.single()
                assertEquals("data.Values", watch.expr)
                assertFalse(watch.enabled)
                assertEquals(WatchEvaluation.IDLE, watch.evaluation)
                assertEquals("—", watch.value)
                assertTrue(watch.variables.isEmpty())
                assertEquals(saved.watches, model.perform(DebugIntent.AddVariableWatch(source)).watches)
                frame.value = caller
                runCurrent()
                assertEquals(saved.watches, model.state.value.watches)
                coVerify(exactly = 0) { session.evaluateWatch(any(), any()) }
                val refreshed = model.perform(DebugIntent.RefreshWatch(watch.id)).watches.single()
                assertEquals("{int[2]}", refreshed.value)
                assertEquals(9, refreshed.variables.single().reference)
                assertFalse(refreshed.enabled)
                coVerify(exactly = 1) { session.evaluateWatch("data.Values", 2) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun watchingQuickEvaluateChildrenKeepsTheDialogAndRejectsDismissedRows() =
        runTest {
            val model = evaluationModel()
            val client = session.client
            val child = DapVariable("Count", "12", evaluateName = "data.Count")
            coEvery { client.variables(7) } returns Result.success(listOf(child))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate("data"))
                model.perform(DebugIntent.EvaluateExpression("data"))
                val result = checkNotNull(model.perform(DebugIntent.ToggleEvaluationVariable(7)).quickEvaluation)
                val add = DebugIntent.AddVariableWatch(result.variables.last())
                val saved = model.perform(add)
                assertEquals(result, saved.quickEvaluation)
                assertEquals("data.Count", saved.watches.single().expr)
                assertEquals("12", saved.watches.single().value)
                model.perform(DebugIntent.RemoveWatch("data.Count"))
                val manual = model.perform(add.copy(enabled = false))
                assertEquals(result, manual.quickEvaluation)
                assertFalse(manual.watches.single().enabled)
                assertEquals(WatchEvaluation.IDLE, manual.watches.single().evaluation)
                model.perform(DebugIntent.RemoveWatch("data.Count"))
                model.perform(DebugIntent.CloseQuickEvaluate)
                assertTrue(model.perform(add).watches.isEmpty())
                coVerify(exactly = 0) { session.evaluateWatch(any(), any()) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun savingQuickEvaluationReusesTheValueAndKeepsExpansionIndependent() =
        runTest {
            val model = evaluationModel()
            val client = session.client
            coEvery { client.variables(7) } returns Result.success(listOf(DapVariable("count", "12")))
            coEvery { session.evaluateWatch("data", 2) } returns Result.success(EvaluateResponseBody("new frame"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate("data"))
                model.perform(DebugIntent.EvaluateExpression("data"))
                val expanded = model.perform(DebugIntent.ToggleEvaluationVariable(7)).quickEvaluation
                val saved = model.perform(DebugIntent.AddWatch("  data  "))
                assertEquals(expanded, saved.quickEvaluation)
                val watch = saved.watches.single()
                assertEquals("{Sample}", watch.value)
                assertFalse(watch.variables.single().expanded)
                assertEquals(saved.watches, model.perform(DebugIntent.AddWatch("data")).watches)
                model.perform(DebugIntent.CloseQuickEvaluate)
                val nested = model.perform(DebugIntent.ToggleWatchVariable("data", 7))
                assertEquals(
                    listOf("data", "count"),
                    nested.watches
                        .single()
                        .variables
                        .map { it.name },
                )
                coVerify(exactly = 1) { session.quickEvaluate("data", 1) }
                coVerify(exactly = 0) { session.evaluateWatch(any(), 1) }
                frame.value = caller
                runCurrent()
                val refreshed =
                    model.state.value.watches
                        .single()
                assertEquals("new frame", refreshed.value)
                assertTrue(refreshed.variables.isEmpty())
            } finally {
                model.dispose()
            }
        }

    @Test
    fun addingEditedInputEvaluatesTheNewExpressionOnlyOnce() =
        runTest {
            val model = evaluationModel()
            coEvery { session.evaluateWatch("count + 1", 1) } returns Result.success(EvaluateResponseBody("42"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate("data"))
                model.perform(DebugIntent.EvaluateExpression("data"))
                model.perform(DebugIntent.AddWatch("  "))
                model.perform(DebugIntent.AddWatch("count + 1"))
                val state = model.perform(DebugIntent.AddWatch(" count + 1 "))
                val watch = state.watches.single()
                assertEquals("count + 1", watch.expr)
                assertEquals("42", watch.value)
                assertTrue(watch.variables.isEmpty())
                assertEquals("data", state.quickEvaluation?.expression)
                coVerify(exactly = 1) { session.evaluateWatch(any(), 1) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun resultExpansionRetriesAndCachesChildrenIndependentlyOfLocals() =
        runTest {
            val model = evaluationModel()
            val client = session.client
            val expand = DebugIntent.ToggleEvaluationVariable(7)
            val array = DapVariable("Values", "{int[1]}", "int[]", variablesReference = 8)
            coEvery { client.variables(7) } returnsMany
                listOf(Result.failure(IllegalStateException("Unavailable")), Result.success(listOf(array)))
            coEvery { client.variables(8) } returns Result.success(listOf(DapVariable("[0]", "42")))
            try {
                runCurrent()
                val locals = model.perform(DebugIntent.OpenQuickEvaluate()).variables
                val initial = model.perform(DebugIntent.EvaluateExpression("data")).quickEvaluation
                assertEquals("data", initial?.variables?.single()?.name)
                coVerify(exactly = 0) { client.variables(any()) }
                val failed = model.perform(expand).quickEvaluation
                assertEquals("Unavailable", failed?.variables?.single()?.failure)
                model.perform(expand)
                val nested = model.perform(DebugIntent.ToggleEvaluationVariable(8))
                assertEquals(listOf("data", "Values", "[0]"), nested.quickEvaluation?.variables?.map { it.name })
                assertEquals(locals, nested.variables)
                assertEquals(initial, model.perform(expand).quickEvaluation)
                assertEquals(nested.quickEvaluation, model.perform(expand).quickEvaluation)
                coVerify(exactly = 1) { session.quickEvaluate("data", 1) }
                coVerify(exactly = 2) { client.variables(7) }
                coVerify(exactly = 1) { client.variables(8) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun delayedChildrenCannotReplaceAnotherEvaluationWithTheSameReference() =
        runTest {
            val model = evaluationModel()
            val delayed = CompletableDeferred<List<DapVariable>>()
            coEvery { session.client.variables(7) } coAnswers { Result.success(delayed.await()) }
            val evaluate = DebugIntent.EvaluateExpression("data")
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate())
                model.perform(evaluate)
                val pending = launch { model.perform(DebugIntent.ToggleEvaluationVariable(7)) }
                runCurrent()
                val loading = model.state.value.quickEvaluation
                assertTrue(loading?.variables?.single()?.loading == true)
                val fresh = model.perform(evaluate)
                delayed.complete(listOf(DapVariable("stale", "0")))
                pending.join()
                assertEquals(fresh.quickEvaluation, model.state.value.quickEvaluation)
                assertEquals(fresh.variables, model.state.value.variables)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun changingFramesDiscardsOldChildrenAndMovesTheSelectedMarker() =
        runTest {
            val response = CompletableDeferred<List<DapVariable>>()
            coEvery { session.client.variables(7) } coAnswers { Result.success(response.await()) }
            val model = pausedModel()
            try {
                val expand = launch { model.perform(DebugIntent.ToggleVariable(7)) }
                runCurrent()
                assertTrue(
                    model.state.value.variables
                        .single()
                        .loading,
                )
                frame.value = caller
                runCurrent()
                response.complete(listOf(DapVariable("stale", "0")))
                expand.join()
                assertEquals(
                    2,
                    model.state.value.frames
                        .single { it.isCurrent }
                        .id,
                )
                assertFalse(
                    model.state.value.variables
                        .single()
                        .expanded,
                )
                status.value = DebugState.RUNNING
                runCurrent()
                assertTrue(
                    model.state.value.variables
                        .isEmpty(),
                )
                assertTrue(
                    model.state.value.variableValues
                        .isEmpty(),
                )
            } finally {
                model.dispose()
            }
        }

    @Test
    fun movingWatchesKeepsPendingChildrenAndDoesNotReevaluateExpressions() =
        runTest {
            val model = pausedModel()
            val delayed = CompletableDeferred<List<DapVariable>>()
            val client = session.client
            coEvery { session.evaluateWatch("data", 1) } returns
                Result.success(EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7))
            coEvery { session.evaluateWatch("missing", 1) } returns
                Result.failure(IllegalStateException("Unknown name"))
            coEvery { session.evaluateWatch("count", 1) } returns Result.success(EvaluateResponseBody("42"))
            coEvery { client.variables(7) } coAnswers { Result.success(delayed.await()) }
            try {
                runCurrent()
                model.perform(DebugIntent.AddWatch("data"))
                model.perform(DebugIntent.AddWatch("missing"))
                model.perform(DebugIntent.AddWatch("count"))
                val pending = launch { model.perform(DebugIntent.ToggleWatchVariable("data", 7)) }
                runCurrent()
                val moved = model.perform(DebugIntent.MoveWatch("data", "count"))
                assertEquals(listOf("missing", "count", "data"), moved.watches.map { it.id })
                assertTrue(moved.watches.first().error)
                delayed.complete(listOf(DapVariable("child", "12")))
                pending.join()
                val expanded =
                    model.state.value.watches
                        .last()
                assertEquals(listOf("data", "child"), expanded.variables.map { it.name })
                val restored = model.perform(DebugIntent.MoveWatch("data", "missing"))
                assertEquals(expanded, restored.watches.first())
                assertEquals(listOf("data", "missing", "count"), restored.watches.map { it.id })
                for ((from, to) in listOf("count" to "count", "gone" to "count", "data" to "gone")) {
                    assertEquals(restored, model.perform(DebugIntent.MoveWatch(from, to)))
                }
                coVerify(exactly = 3) { session.evaluateWatch(any(), 1) }
                coVerify(exactly = 1) { client.variables(7) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun manualRefreshEvaluatesOnlyTheRequestedWatchAndReplacesOldChildren() =
        runTest {
            val model = pausedModel()
            val client = session.client
            val result = EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7)
            coEvery { session.evaluateWatch("data", 1) } returns Result.success(result)
            coEvery { session.evaluateWatch("count", any()) } returns Result.success(EvaluateResponseBody("9"))
            val delayed = CompletableDeferred<List<DapVariable>>()
            coEvery { client.variables(7) } coAnswers { Result.success(delayed.await()) }
            val refresh = DebugIntent.RefreshWatch("data")
            val expand = DebugIntent.ToggleWatchVariable("data", 7)
            try {
                runCurrent()
                model.perform(DebugIntent.AddWatch("count"))
                model.perform(DebugIntent.AddWatch("data"))
                val loading = launch { model.perform(expand) }
                runCurrent()
                val fresh = model.perform(refresh).watches
                delayed.complete(listOf(DapVariable("old", "1")))
                loading.join()
                assertEquals(fresh, model.state.value.watches)
                assertFalse(
                    fresh
                        .last()
                        .variables
                        .single()
                        .expanded,
                )
                val disabled = model.perform(DebugIntent.SetWatchEnabled("data", false)).watches
                val once = model.perform(refresh).watches
                assertEquals(fresh.last().copy(enabled = false), once.last())
                coEvery { client.variables(7) } returns Result.success(listOf(DapVariable("new", "2")))
                val expanded = model.perform(expand).watches.last()
                assertEquals(listOf("data", "new"), expanded.variables.map { it.name })
                coVerify(exactly = 1) { session.evaluateWatch("count", 1) }
                coVerify(exactly = 3) { session.evaluateWatch("data", 1) }
                frame.value = caller
                runCurrent()
                assertEquals(disabled, model.state.value.watches)
                coVerify(exactly = 0) { session.evaluateWatch("data", 2) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun manualRefreshRejectsDuplicateRequestsAndDropsRepliesAfterResuming() =
        runTest {
            val model = pausedModel()
            val reply = CompletableDeferred<EvaluateResponseBody>()
            coEvery { session.evaluateWatch("slow", 1) } returns Result.success(EvaluateResponseBody("1"))
            val refresh = DebugIntent.RefreshWatch("slow")
            try {
                runCurrent()
                model.perform(DebugIntent.AddWatch("slow"))
                val idle = model.perform(DebugIntent.SetWatchEnabled("slow", false)).watches
                coEvery { session.evaluateWatch("slow", 1) } returns Result.failure(IllegalStateException("Try again"))
                val error = model.perform(refresh).watches.single()
                assertTrue(error.error)
                assertFalse(error.enabled)
                assertEquals("Try again", error.value)
                coEvery { session.evaluateWatch("slow", 1) } coAnswers { Result.success(reply.await()) }
                val pending = launch { model.perform(refresh) }
                runCurrent()
                val loading =
                    model.state.value.watches
                        .single()
                assertEquals(WatchEvaluation.PENDING, loading.evaluation)
                assertFalse(loading.error)
                assertEquals(loading, model.perform(refresh).watches.single())
                status.value = DebugState.RUNNING
                runCurrent()
                reply.complete(EvaluateResponseBody("late"))
                pending.join()
                assertEquals(idle, model.state.value.watches)
                assertEquals(idle, model.perform(refresh).watches)
                coVerify(exactly = 3) { session.evaluateWatch("slow", 1) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun addingDisabledWatchesWhilePausedSkipsEvaluationAndIgnoresCachedResults() =
        runTest {
            val model = evaluationModel()
            coEvery { session.evaluateWatch("expensive()", 2) } returns Result.success(EvaluateResponseBody("42"))
            try {
                runCurrent()
                model.perform(DebugIntent.OpenQuickEvaluate("data"))
                val quick = model.perform(DebugIntent.EvaluateExpression("data")).quickEvaluation
                assertEquals("{Sample}", quick?.result)
                val pinned = model.perform(DebugIntent.SetEvaluationHistoryPinned("data", true))
                val add = DebugIntent.AddWatch(pinned.pinnedEvaluationHistory.single(), enabled = false)
                val added = model.perform(add)
                assertEquals(pinned.copy(watches = added.watches), added)
                assertEquals(added, model.perform(add))
                coVerify(exactly = 1) { session.quickEvaluate(any(), any()) }
                val saved = model.perform(DebugIntent.AddWatch("  expensive()  ", enabled = false))
                assertEquals(listOf("data", "expensive()"), saved.watches.map { it.expr })
                assertTrue(saved.watches.all { !it.enabled && it.evaluation == WatchEvaluation.IDLE })
                assertTrue(saved.watches.all { it.value == "—" && it.variables.isEmpty() })
                assertEquals(quick, saved.quickEvaluation)
                assertEquals(saved.watches, model.perform(DebugIntent.AddWatch("expensive()")).watches)
                frame.value = caller
                runCurrent()
                assertEquals(saved.watches, model.state.value.watches)
                coVerify(exactly = 0) { session.evaluateWatch(any(), any()) }
                val refreshed = model.perform(DebugIntent.RefreshWatch("expensive()")).watches.last()
                assertEquals("42", refreshed.value)
                assertFalse(refreshed.enabled)
                coVerify(exactly = 1) { session.evaluateWatch("expensive()", 2) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun disabledWatchSkipsEditsAndFrameChangesUntilEnabledOnce() =
        runTest {
            every { session.isDotNet } returns true
            every { session.exceptionError } returns MutableStateFlow(null)
            val model = pausedModel()
            val sample = EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7)
            coEvery { session.evaluateWatch("data", 1) } returns Result.success(sample)
            coEvery { session.evaluateWatch("other", 2) } returns Result.success(EvaluateResponseBody("42"))
            coEvery { session.evaluateWatch("count", any()) } returns Result.success(EvaluateResponseBody("9"))
            coEvery { session.quickEvaluate("other", 1) } returns Result.success(sample)
            try {
                runCurrent()
                model.perform(DebugIntent.AddWatch("data"))
                model.perform(DebugIntent.AddWatch("count"))
                val disabled = model.perform(DebugIntent.SetWatchEnabled("data", false)).watches.first()
                assertFalse(disabled.enabled)
                assertTrue(disabled.variables.isEmpty())
                assertEquals("—", disabled.value)
                model.perform(DebugIntent.OpenQuickEvaluate("other"))
                val quick = model.perform(DebugIntent.EvaluateExpression("other"))
                assertEquals(sample.result, quick.quickEvaluation?.result)
                val edited = model.perform(DebugIntent.EditWatch("data", "other")).watches.first()
                assertEquals(disabled.copy(id = "other", expr = "other"), edited)
                frame.value = caller
                runCurrent()
                assertEquals(
                    edited,
                    model.state.value.watches
                        .first(),
                )
                coVerify(exactly = 0) { session.evaluateWatch("other", any()) }
                val enable = DebugIntent.SetWatchEnabled("other", true)
                val refreshed = model.perform(enable).watches
                assertEquals(listOf("42", "9"), refreshed.map { it.value })
                assertEquals(refreshed, model.perform(enable).watches)
                coVerify(exactly = 1) { session.evaluateWatch("other", 2) }
                coVerify(exactly = 1) { session.evaluateWatch("count", 2) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun disablingAWatchDiscardsLateEvaluationsAndChildrenAcrossReenable() =
        runTest {
            val model = pausedModel()
            val client = session.client
            val result = EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7)
            val reply = CompletableDeferred<EvaluateResponseBody>()
            val children = CompletableDeferred<List<DapVariable>>()
            coEvery { session.evaluateWatch("data", 1) } coAnswers { Result.success(reply.await()) }
            coEvery { client.variables(7) } coAnswers { Result.success(children.await()) }
            val disable = DebugIntent.SetWatchEnabled("data", false)
            val enable = DebugIntent.SetWatchEnabled("data", true)
            try {
                val pending = launch { model.perform(DebugIntent.AddWatch("data")) }
                runCurrent()
                val off = model.perform(disable).watches
                reply.complete(result)
                pending.join()
                assertEquals(off, model.state.value.watches)
                val fresh = model.perform(enable).watches
                val expanding = launch { model.perform(DebugIntent.ToggleWatchVariable("data", 7)) }
                runCurrent()
                assertEquals(off, model.perform(disable).watches)
                model.perform(enable)
                children.complete(listOf(DapVariable("stale", "0")))
                expanding.join()
                assertEquals(fresh, model.state.value.watches)
                coVerify(exactly = 1) { client.variables(7) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun watchEditsReplaceOnlyTheTargetAndIgnoreBlankDuplicateOrStaleEdits() =
        runTest {
            val model = pausedModel()
            coEvery { session.evaluateWatch("data", 1) } returns
                Result.success(EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7))
            coEvery { session.evaluateWatch("missing", 1) } returns
                Result.failure(IllegalStateException("Unknown name"))
            coEvery { session.evaluateWatch("count", 1) } returns Result.success(EvaluateResponseBody("42"))
            try {
                runCurrent()
                model.perform(DebugIntent.AddWatch("missing"))
                val original = model.perform(DebugIntent.AddWatch("data")).watches
                for (expr in listOf(" ", " data ", " missing ")) {
                    assertEquals(original, model.perform(DebugIntent.EditWatch("missing", expr)).watches)
                }
                val edited = model.perform(DebugIntent.EditWatch("missing", "  count  ")).watches
                assertEquals(listOf("count", "data"), edited.map { it.expr })
                assertEquals("42", edited.first().value)
                assertFalse(edited.first().error)
                assertEquals(original.last(), edited.last())
                assertEquals(edited, model.perform(DebugIntent.EditWatch("missing", "stale")).watches)
                coVerify(exactly = 1) { session.evaluateWatch("count", 1) }
                coVerify(exactly = 1) { session.evaluateWatch("missing", 1) }
                coVerify(exactly = 1) { session.evaluateWatch("data", 1) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun editingAWatchDropsPendingChildrenEvenWhenTheNewExpressionReusesItsReference() =
        runTest {
            val model = pausedModel()
            val delayed = CompletableDeferred<List<DapVariable>>()
            val client = session.client
            coEvery { session.evaluateWatch(any(), 1) } returns
                Result.success(EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7))
            coEvery { client.variables(7) } coAnswers { Result.success(delayed.await()) }
            try {
                runCurrent()
                model.perform(DebugIntent.AddWatch("data"))
                val pending = launch { model.perform(DebugIntent.ToggleWatchVariable("data", 7)) }
                runCurrent()
                val updated = model.perform(DebugIntent.EditWatch("data", "other"))
                val row =
                    updated.watches
                        .single()
                        .variables
                        .single()
                assertEquals("other", row.name)
                assertFalse(row.expanded)
                delayed.complete(listOf(DapVariable("old", "0")))
                pending.join()
                assertEquals(updated.watches, model.state.value.watches)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun watchesWithSharedReferencesHaveSeparateChildrenAndRefreshWithTheFrame() =
        runTest {
            val model = pausedModel()
            val client = session.client
            val result = EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7)
            coEvery { session.evaluateWatch(any(), 1) } returns Result.success(result)
            coEvery { session.evaluateWatch("data", 2) } returns Result.success(EvaluateResponseBody("42"))
            coEvery { session.evaluateWatch("other", 2) } returns Result.failure(IllegalStateException("Out of scope"))
            coEvery { client.variables(7) } returns Result.success(listOf(DapVariable("child", "12")))
            try {
                runCurrent()
                model.perform(DebugIntent.AddWatch("data"))
                val initial = model.perform(DebugIntent.AddWatch("other"))
                coVerify(exactly = 0) { client.variables(any()) }
                val toggle = DebugIntent.ToggleWatchVariable("data", 7)
                val expanded = model.perform(toggle)
                assertEquals(
                    listOf("data", "child"),
                    expanded.watches
                        .first()
                        .variables
                        .map { it.name },
                )
                assertEquals(initial.watches.last(), expanded.watches.last())
                assertEquals(initial.variables, expanded.variables)
                assertEquals(initial.watches, model.perform(toggle).watches)
                assertEquals(expanded.watches, model.perform(toggle).watches)
                coVerify(exactly = 1) { client.variables(7) }
                coVerify(exactly = 1) { session.evaluateWatch("data", 1) }
                frame.value = caller
                runCurrent()
                val refreshed = model.perform(toggle).watches
                assertEquals(listOf("42", "Out of scope"), refreshed.map { it.value })
                assertTrue(refreshed.last().error)
                assertTrue(refreshed.all { it.variables.isEmpty() })
                status.value = DebugState.RUNNING
                runCurrent()
                assertTrue(
                    model.state.value.watches
                        .all { it.value == "—" && !it.error },
                )
                coVerify(exactly = 1) { client.variables(7) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun delayedWatchChildrenCannotPopulateARecreatedWatchOrAnotherFrame() =
        runTest {
            val model = pausedModel()
            val client = session.client
            val result = EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7)
            coEvery { session.evaluateWatch("data", any()) } returns Result.success(result)
            val add = DebugIntent.AddWatch("data")
            val toggle = DebugIntent.ToggleWatchVariable("data", 7)
            try {
                runCurrent()
                val original = model.perform(add).watches
                for (remove in listOf(true, false)) {
                    val delayed = CompletableDeferred<List<DapVariable>>()
                    coEvery { client.variables(7) } coAnswers { Result.success(delayed.await()) }
                    val pending = launch { model.perform(toggle) }
                    runCurrent()
                    val loading =
                        model.state.value.watches
                            .single()
                    assertTrue(loading.variables.single().loading)
                    if (remove) {
                        model.perform(DebugIntent.RemoveWatch("data"))
                        model.perform(add)
                    } else {
                        frame.value = caller
                        runCurrent()
                    }
                    delayed.complete(listOf(DapVariable("stale", "0")))
                    pending.join()
                    assertEquals(original, model.state.value.watches)
                }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun watchRepliesNeverReinsertRemovedExpressionsOrRerunUnrelatedWatches() =
        runTest {
            val response = CompletableDeferred<String>()
            coEvery { session.evaluateWatch("count", 1) } returns Result.success(EvaluateResponseBody("12"))
            coEvery { session.evaluateWatch("slow", 1) } coAnswers
                { Result.success(EvaluateResponseBody(response.await())) }
            val model = pausedModel()
            try {
                model.perform(DebugIntent.AddWatch("count"))
                val pending = launch { model.perform(DebugIntent.AddWatch("slow")) }
                runCurrent()
                model.perform(DebugIntent.RemoveWatch("slow"))
                response.complete("too late")
                pending.join()
                assertEquals(
                    "12",
                    model.state.value.watches
                        .single()
                        .value,
                )
                coVerify(exactly = 1) { session.evaluateWatch("count", 1) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun stepCommandsShowProgressAndRejectASecondStepUntilTheReply() =
        runTest {
            val reply = CompletableDeferred<Result<Unit>>()
            coEvery { session.stepOver() } coAnswers { reply.await() }
            val model = pausedModel()
            try {
                val step = launch { model.perform(DebugIntent.StepOver) }
                runCurrent()
                assertEquals("Stepping…", model.state.value.pendingCommand)
                model.perform(DebugIntent.StepOver)
                reply.complete(Result.failure(IllegalStateException("Thread exited")))
                step.join()
                assertEquals("Thread exited", model.state.value.commandError)
                assertEquals(null, model.state.value.pendingCommand)
                coVerify(exactly = 1) { session.stepOver() }
            } finally {
                model.dispose()
            }
        }
}
