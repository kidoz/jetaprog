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
import su.kidoz.jetaprog.dap.protocol.DapStackFrame
import su.kidoz.jetaprog.dap.protocol.DapThread
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DebugSession
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    private fun pausedModel(): DebugViewModel {
        val service = mockk<DebugService>()
        every { session.state } returns status
        every { session.stackFrames } returns MutableStateFlow(listOf(top, caller))
        every { session.selectedFrame } returns frame
        every { session.threads } returns MutableStateFlow(listOf(DapThread(1, "main")))
        every { session.currentThread } returns MutableStateFlow(1)
        every { session.variables } returns
            MutableStateFlow(listOf(DapVariable("root", "List", variablesReference = 7)))
        every { session.breakpointManager.breakpoints } returns MutableStateFlow(emptyMap())
        every { service.sessions } returns MutableStateFlow(mapOf("test" to session))
        return DebugViewModel(service, "/proj", mockk<FileSystem>(relaxed = true))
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
    fun watchRepliesNeverReinsertRemovedExpressionsOrRerunUnrelatedWatches() =
        runTest {
            val response = CompletableDeferred<String>()
            coEvery { session.evaluate("count") } returns Result.success("12")
            coEvery { session.evaluate("slow") } coAnswers { Result.success(response.await()) }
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
                coVerify(exactly = 1) { session.evaluate("count") }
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
