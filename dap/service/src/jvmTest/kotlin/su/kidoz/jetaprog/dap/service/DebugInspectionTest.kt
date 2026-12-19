package su.kidoz.jetaprog.dap.service

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.dap.client.DapClient
import su.kidoz.jetaprog.dap.protocol.DapBreakpoint
import su.kidoz.jetaprog.dap.protocol.DapEvent
import su.kidoz.jetaprog.dap.protocol.DapScope
import su.kidoz.jetaprog.dap.protocol.DapSource
import su.kidoz.jetaprog.dap.protocol.DapSourceBreakpoint
import su.kidoz.jetaprog.dap.protocol.DapStackFrame
import su.kidoz.jetaprog.dap.protocol.DapThread
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.protocol.EvaluateContext
import su.kidoz.jetaprog.dap.protocol.EvaluateResponseBody
import su.kidoz.jetaprog.dap.protocol.StoppedEventBody
import su.kidoz.jetaprog.dap.protocol.StoppedReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DebugInspectionTest {
    @Test
    fun cursorRestoresDisabledMarkerOnFailedResumeAndRejectsAnUnverifiedLine() =
        runTest {
            val client = mockk<DapClient>(relaxed = true)
            val events = MutableSharedFlow<DapEvent>()
            every { client.events } returns events
            every { client.adapterCapabilities } returns null
            val file = "/src/Main.kt"
            val disabled = UserBreakpoint(file, 9, enabled = false)
            val session = DebugSession("test", mockk(), client, backgroundScope, initialBreakpoints = listOf(disabled))
            val requests = mutableListOf<List<Int>>()
            coEvery { client.setBreakpoints(any(), any()) } coAnswers {
                val lines = secondArg<List<DapSourceBreakpoint>>().map { it.line }
                requests += lines
                Result.success(lines.map { DapBreakpoint(verified = it == 9, line = it) })
            }
            coEvery { client.threads() } returns Result.success(emptyList())
            coEvery { client.stackTrace(1) } returns Result.success(emptyList())
            coEvery { client.continueExecution(1) } returns Result.failure(IllegalStateException("Resume failed"))
            session.startEventListener()
            runCurrent()
            assertTrue(session.runToCursor(file, 9).isFailure)
            assertTrue(requests.isEmpty())
            events.emit(
                DapEvent(1, event = "stopped", body = Json.parseToJsonElement("""{"reason":"step","threadId":1}""")),
            )
            runCurrent()
            assertTrue(session.runToCursor(file, 10).isFailure)
            assertEquals("Resume failed", session.runToCursor(file, 9).exceptionOrNull()?.message)
            assertEquals(listOf(listOf(10), emptyList(), listOf(9), emptyList()), requests)
            assertEquals(
                disabled,
                session.breakpointManager
                    .getBreakpointsForFile(file)
                    .single()
                    .userBreakpoint,
            )
            session.dispose()
        }

    @Test
    fun temporaryStopsRespectAdapterIdsAndNeverConsumeOtherStopReasons() =
        runTest {
            val client = mockk<DapClient>()
            every { client.adapterCapabilities } returns null
            val requests = mutableListOf<List<Int>>()
            coEvery { client.setBreakpoints(any(), any()) } coAnswers {
                val lines = secondArg<List<DapSourceBreakpoint>>().map { it.line }
                requests += lines
                Result.success(lines.map { DapBreakpoint(id = it + 100, verified = true, line = it) })
            }
            val file = "/src/Main.kt"
            val temporary = UserBreakpoint(file, 8, temporaryId = "once")
            val permanent = UserBreakpoint(file, 9)
            val manager = BreakpointManager(client, listOf(temporary, permanent))
            manager.syncAllBreakpoints()
            val hit = StoppedEventBody(StoppedReason.BREAKPOINT, threadId = 1, hitBreakpointIds = listOf(108))
            manager.handleBreakpointStop(hit.copy(reason = StoppedReason.STEP))
            manager.handleBreakpointStop(hit.copy(reason = StoppedReason.PAUSE))
            manager.handleBreakpointStop(hit.copy(reason = StoppedReason.EXCEPTION))
            manager.handleBreakpointStop(hit.copy(hitBreakpointIds = listOf(109)))
            assertEquals(listOf(listOf(8, 9)), requests)
            manager.handleBreakpointStop(hit)
            manager.handleBreakpointStop(hit)
            assertEquals(listOf(listOf(8, 9), listOf(9)), requests)
            assertTrue(manager.wasConsumed("once"))
            // A delayed editor update must not re-arm the old marker.
            manager.replaceFileBreakpoints(file, listOf(temporary, permanent))
            assertEquals(listOf(9), requests.last())
            manager.addBreakpoint(file, 8, temporaryId = "another")
            assertEquals(listOf(9, 8), requests.last())
        }

    @Test
    fun dependenciesArmOncePerSessionAcrossFilesAndRespectMuteAndSourceMoves() =
        runTest {
            val client = mockk<DapClient>()
            every { client.adapterCapabilities } returns null
            val requests = mutableListOf<List<Int>>()
            coEvery { client.setBreakpoints(any(), any()) } coAnswers {
                val lines = secondArg<List<DapSourceBreakpoint>>().map { it.line }
                requests += lines
                Result.success(lines.map { DapBreakpoint(id = it, verified = true, line = it) })
            }
            val start = UserBreakpoint("/Start.kt", 1, triggerKey = "a")
            val next = UserBreakpoint("/Next.kt", 2, triggerKey = "b", dependsOn = "a")
            val end = UserBreakpoint("/Next.kt", 3, dependsOn = "b")
            val markers = listOf(start, next, end)
            val manager = BreakpointManager(client, markers)
            manager.syncAllBreakpoints()
            val hit = StoppedEventBody(StoppedReason.BREAKPOINT, threadId = 1, hitBreakpointIds = listOf(1))
            manager.handleBreakpointStop(hit.copy(reason = StoppedReason.STEP))
            manager.handleBreakpointStop(hit.copy(hitBreakpointIds = listOf(2)))
            assertEquals(listOf(listOf(1), emptyList()), requests)
            manager.handleBreakpointStop(hit)
            manager.handleBreakpointStop(hit)
            assertEquals(listOf(listOf(1), emptyList(), listOf(2)), requests)
            manager.setBreakpointEnabled(next.filePath, next.line, false)
            assertTrue(requests.last().isEmpty())
            manager.replaceFileBreakpoints(next.filePath, listOf(next.copy(line = 4), end))
            assertEquals(listOf(4), requests.last())
            manager.handleBreakpointStop(hit.copy(hitBreakpointIds = listOf(4)))
            assertEquals(listOf(4, 3), requests.last())
            BreakpointManager(client, markers).syncAllBreakpoints()
            assertTrue(requests.last().isEmpty())
        }

    @Test
    fun fallbackRequiresTheStoppedThreadsExactLocationAndAnEnabledMarker() =
        runTest {
            val client = mockk<DapClient>()
            val file = "/src/Main.kt"
            val bp = UserBreakpoint(file, 8, temporaryId = "once")
            val manager = BreakpointManager(client, listOf(bp))
            every { client.adapterCapabilities } returns null
            coEvery { client.setBreakpoints(any(), any()) } coAnswers {
                val lines = secondArg<List<DapSourceBreakpoint>>()
                Result.success(lines.map { DapBreakpoint(verified = true, line = 10) })
            }
            val hit = StoppedEventBody(StoppedReason.BREAKPOINT, threadId = 2)
            var frame = DapStackFrame(1, "read", DapSource(path = "/other/Main.kt"), 10, 1)
            coEvery { client.stackTrace(2, levels = 1) } coAnswers { Result.success(listOf(frame)) }
            manager.syncAllBreakpoints()
            manager.handleBreakpointStop(hit)
            assertEquals(setOf(bp.id), manager.breakpoints.value.keys)
            manager.setBreakpointEnabled(file, 8, false)
            frame = frame.copy(source = DapSource(path = file))
            manager.handleBreakpointStop(hit)
            assertEquals(setOf(bp.id), manager.breakpoints.value.keys)
            manager.setBreakpointEnabled(file, 8, true)
            manager.handleBreakpointStop(hit)
            assertTrue(manager.breakpoints.value.isEmpty())
        }

    @Test
    fun newStopsAndThreadSwitchesReplaceTheStackAndIgnoreLateLocals() =
        runTest {
            val client = mockk<DapClient>(relaxed = true)
            val events = MutableSharedFlow<DapEvent>()
            val top = DapStackFrame(1, "read", line = 23, column = 1)
            val caller = DapStackFrame(2, "main", line = 44, column = 1)
            val other = DapStackFrame(3, "poll", line = 5, column = 1)
            val delayed = CompletableDeferred<List<DapVariable>>()
            every { client.events } returns events
            coEvery { client.threads() } returns Result.success(listOf(DapThread(1, "app"), DapThread(2, "io")))
            coEvery { client.stackTrace(1) } returns Result.success(listOf(top, caller))
            coEvery { client.stackTrace(2) } returns Result.success(listOf(other))
            coEvery { client.scopes(any()) } coAnswers {
                Result.success(listOf(DapScope("locals", variablesReference = firstArg())))
            }
            var value = "first"
            coEvery { client.variables(1) } coAnswers { Result.success(listOf(DapVariable("id", value))) }
            coEvery { client.variables(2) } coAnswers { Result.success(delayed.await()) }
            coEvery { client.variables(3) } returns Result.success(listOf(DapVariable("io", "42")))
            val session = DebugSession("test", mockk(), client, backgroundScope)
            session.startEventListener()
            runCurrent()
            val stop =
                DapEvent(1, event = "stopped", body = Json.parseToJsonElement("""{"reason":"step","threadId":1}"""))
            events.emit(stop)
            runCurrent()
            assertEquals(top, session.selectedFrame.value)
            val watch = EvaluateResponseBody("{Sample}", "Sample", variablesReference = 7)
            coEvery { client.evaluate("data", top.id, EvaluateContext.WATCH) } returns Result.success(watch)
            assertEquals(watch, session.evaluateWatch("data", top.id).getOrThrow())
            assertTrue(session.evaluateWatch("data", caller.id).isFailure)
            val first = session.inspectionId
            assertEquals(
                "first",
                session.variables.value
                    .single()
                    .value,
            )

            value = "second"
            events.emit(stop.copy(seq = 2))
            runCurrent()
            assertTrue(session.inspectionId > first)
            assertEquals(
                "second",
                session.variables.value
                    .single()
                    .value,
            )
            val selection = launch { session.selectFrame(caller) }
            runCurrent()
            assertEquals(caller, session.selectedFrame.value)
            assertTrue(session.variables.value.isEmpty())
            session.selectThread(2)
            delayed.complete(listOf(DapVariable("old", "0")))
            selection.join()
            assertEquals(2, session.currentThread.value)
            assertEquals(other, session.selectedFrame.value)
            assertEquals(
                "io",
                session.variables.value
                    .single()
                    .name,
            )
            events.emit(DapEvent(3, event = "continued", body = Json.parseToJsonElement("""{"threadId":2}""")))
            runCurrent()
            assertTrue(session.variables.value.isEmpty())
            assertTrue(session.stackFrames.value.isEmpty())
            assertEquals(DebugState.RUNNING, session.state.value)
            assertTrue(session.evaluateWatch("data", top.id).isFailure)

            // Resume while the new top frame is still loading.
            val pending = CompletableDeferred<List<DapVariable>>()
            coEvery { client.variables(1) } coAnswers { Result.success(pending.await()) }
            events.emit(stop.copy(seq = 4))
            runCurrent()
            assertEquals(top, session.selectedFrame.value)
            events.emit(DapEvent(5, event = "continued", body = Json.parseToJsonElement("""{"threadId":1}""")))
            runCurrent()
            assertEquals(DebugState.RUNNING, session.state.value)
            pending.complete(listOf(DapVariable("late", "42")))
            runCurrent()
            assertTrue(session.variables.value.isEmpty())
            session.dispose()
        }
}
