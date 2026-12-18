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
import su.kidoz.jetaprog.dap.protocol.DapEvent
import su.kidoz.jetaprog.dap.protocol.DapScope
import su.kidoz.jetaprog.dap.protocol.DapStackFrame
import su.kidoz.jetaprog.dap.protocol.DapThread
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.protocol.EvaluateContext
import su.kidoz.jetaprog.dap.protocol.EvaluateResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DebugInspectionTest {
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
