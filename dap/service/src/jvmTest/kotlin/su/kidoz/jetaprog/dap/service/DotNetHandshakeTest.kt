package su.kidoz.jetaprog.dap.service

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DotNetHandshakeTest {
    @Test
    fun earlyInitializedWaitsForLaunchButDoesNotRequireLaunchResponse() =
        exercise { service, adapter ->
            val target =
                RunConfiguration(
                    ConfigurationId.generate(),
                    ".NET",
                    ConfigurationType.DOTNET_DEBUG,
                    settings = ConfigurationSettings.DotNetDebug(programPath = "App.dll"),
                )
            val session = service.startDebugSession(target, ".").getOrThrow()
            assertEquals(session, service.getSession(session.id))
            assertEquals(listOf("initialize", "launch", "configurationDone"), adapter.commands)
        }

    @Test
    fun testHostGetsBreakpointsBeforeConfigurationDoneAndReleasesItsSession() =
        exercise { service, adapter ->
            val breakpoint = UserBreakpoint("/demo/Test.cs", 5)
            val handle = service.attachDotNetTestHost(".", 123, listOf(breakpoint)) { error("Unexpected Stop") }
            assertEquals(listOf("initialize", "attach", "setBreakpoints", "configurationDone"), adapter.commands)
            assertEquals(1, service.sessions.value.size)
            handle.close()
            assertEquals(0, service.sessions.value.size)
        }

    @Test
    fun onlyAdvertisedFiltersAreSentAndClearingThemUpdatesTheAdapter() =
        exercise { service, adapter ->
            adapter.capabilities =
                """
                {"supportsConditionalBreakpoints":true,
                "exceptionBreakpointFilters":[{"filter":"user-unhandled","label":"User-unhandled"}]}
                """.trimIndent()
            val breakpoint = UserBreakpoint("/demo/Test.cs", 5, condition = "x > 0")
            val handle =
                service.attachDotNetTestHost(
                    ".",
                    123,
                    listOf(breakpoint),
                    DotNetExceptionFilter.entries.toSet(),
                ) { error("Unexpected Stop") }
            val session =
                service.sessions.value.values
                    .single()
            assertEquals(
                listOf("initialize", "attach", "setBreakpoints", "setExceptionBreakpoints", "configurationDone"),
                adapter.commands,
            )
            val source =
                adapter.arguments
                    .getValue("setBreakpoints")
                    .getValue("breakpoints")
                    .jsonArray
                    .single()
            assertEquals(
                "x > 0",
                source.jsonObject
                    .getValue("condition")
                    .jsonPrimitive.content,
            )
            assertEquals(listOf("user-unhandled"), adapter.filters())
            assertTrue(
                session.exceptionError.value
                    .orEmpty()
                    .contains("all"),
            )
            session.setDotNetExceptions(emptySet())
            assertEquals(emptyList(), adapter.filters())
            assertEquals(null, session.exceptionError.value)
            handle.close()
        }

    @Test
    fun replacingAdjacentBreakpointsSendsOneCompleteSourceAndCanClearTheLastStop() =
        exercise { service, adapter ->
            adapter.capabilities = """{"supportsConditionalBreakpoints":true}"""
            val file = "/demo/Test.cs"
            val first = UserBreakpoint(file, 5, condition = "x > 0")
            val second = UserBreakpoint(file, 6, enabled = false)
            val other = UserBreakpoint("/demo/Other.cs", 5)
            val handle = service.attachDotNetTestHost(".", 123, listOf(first, second, other)) { error("Stop") }
            val session =
                service.sessions.value.values
                    .single()
            val manager = session.breakpointManager
            val before = adapter.commands.size
            val moved = listOf(first.copy(line = 6), second.copy(line = 7))
            manager.replaceFileBreakpoints(file, moved)
            assertEquals(listOf("setBreakpoints"), adapter.commands.drop(before))
            assertEquals(moved, manager.getBreakpointsForFile(file).map { it.userBreakpoint })
            val sent = adapter.sourceBreakpoints().single().jsonObject
            assertEquals("6", sent.getValue("line").jsonPrimitive.content)
            assertEquals("x > 0", sent.getValue("condition").jsonPrimitive.content)
            manager.replaceFileBreakpoints(file, emptyList())
            assertTrue(adapter.sourceBreakpoints().isEmpty())
            val remaining = manager.breakpoints.value.values
            assertEquals(other, remaining.single().userBreakpoint)
            handle.close()
        }

    @Test
    fun unsupportedConditionsDoNotBecomeUnconditionalStops() =
        exercise { service, adapter ->
            val bp = UserBreakpoint("/demo/Test.cs", 5, condition = "false")
            val handle = service.attachDotNetTestHost(".", 123, listOf(bp)) { error("Unexpected Stop") }
            val sent =
                adapter.arguments
                    .getValue("setBreakpoints")
                    .getValue("breakpoints")
                    .jsonArray
            assertTrue(sent.isEmpty())
            val session =
                service.sessions.value.values
                    .single()
            val state =
                session.breakpointManager.breakpoints.value
                    .getValue(bp.id)
            assertTrue(state.errorMessage.orEmpty().contains("does not support"))
            handle.close()
        }

    @Test
    fun unsupportedHitCountsNeverBecomeUnconditionalStops() =
        exercise { service, adapter ->
            val bp = UserBreakpoint("/demo/Test.cs", 5, hitCondition = "3")
            val handle = service.attachDotNetTestHost(".", 123, listOf(bp)) { error("Stop") }
            assertTrue(adapter.sourceBreakpoints().isEmpty())
            val session =
                service.sessions.value.values
                    .single()
            val states = session.breakpointManager.breakpoints.value
            val state = states.getValue(bp.id)
            assertEquals("The adapter does not support hit counts.", state.errorMessage)
            handle.close()
        }

    @Test
    fun adapterGetsHitCountOnLaunchAndEdit() =
        exercise { service, adapter ->
            adapter.capabilities = """{"supportsHitConditionalBreakpoints":true}"""
            val bp = UserBreakpoint("/demo/Test.cs", 5, hitCondition = "3")
            val handle = service.attachDotNetTestHost(".", 123, listOf(bp)) { error("Stop") }
            val sent = adapter.sourceBreakpoints().single().jsonObject
            assertEquals("3", sent.getValue("hitCondition").jsonPrimitive.content)
            val session =
                service.sessions.value.values
                    .single()
            session.breakpointManager.editBreakpoints(listOf(bp.copy(hitCondition = "4")))
            val edited = adapter.sourceBreakpoints().single().jsonObject
            assertEquals("4", edited.getValue("hitCondition").jsonPrimitive.content)
            handle.close()
        }

    @Test
    fun unsupportedLogpointsNeverBecomeStoppingBreakpoints() =
        exercise { service, adapter ->
            val log = UserBreakpoint("/demo/Test.cs", 5, logMessage = "n={n}")
            val stop = UserBreakpoint(log.filePath, 7)
            val handle = service.attachDotNetTestHost(".", 123, listOf(log, stop)) { error("Stop") }
            val sent = adapter.sourceBreakpoints().single().jsonObject
            assertEquals("7", sent.getValue("line").jsonPrimitive.content)
            val session =
                service.sessions.value.values
                    .single()
            val states = session.breakpointManager.breakpoints.value
            assertEquals("The adapter does not support logpoints.", states.getValue(log.id).errorMessage)
            handle.close()
        }

    @Test
    fun adapterGetsLogMessageOnLaunchAndOnEdit() =
        exercise { service, adapter ->
            adapter.capabilities = """{"supportsLogPoints":true}"""
            val log = UserBreakpoint("/demo/Test.cs", 5, logMessage = "n={n}")
            val handle = service.attachDotNetTestHost(".", 123, listOf(log)) { error("Stop") }
            val sent = adapter.sourceBreakpoints().single().jsonObject
            assertEquals("n={n}", sent.getValue("logMessage").jsonPrimitive.content)
            val session =
                service.sessions.value.values
                    .single()
            session.breakpointManager.editBreakpoints(listOf(log.copy(logMessage = "updated")))
            val edited = adapter.sourceBreakpoints().single().jsonObject
            assertEquals("updated", edited.getValue("logMessage").jsonPrimitive.content)
            handle.close()
        }

    @Test
    fun jvmLaunchInstallsSavedLogpointsBeforeConfigurationDone() {
        val log = UserBreakpoint("/demo/Main.java", 5, logMessage = "n={n}")
        exercise(DotNetBreakpoints(lines = listOf(log))) { service, adapter ->
            adapter.capabilities = """{"supportsLogPoints":true}"""
            val target =
                RunConfiguration(
                    ConfigurationId.generate(),
                    "JVM",
                    ConfigurationType.GRADLE,
                    settings = ConfigurationSettings.Gradle(":run"),
                )
            val session = service.startDebugSession(target, ".").getOrThrow()
            assertEquals(session, service.getSession(session.id))
            assertEquals(listOf("initialize", "launch", "setBreakpoints", "configurationDone"), adapter.commands)
            val sent = adapter.sourceBreakpoints().single().jsonObject
            assertEquals("n={n}", sent.getValue("logMessage").jsonPrimitive.content)
        }
    }

    private fun exercise(
        saved: DotNetBreakpoints = DotNetBreakpoints(),
        block: suspend (DebugService, EarlyAdapter) -> Unit,
    ) = runBlocking {
        val adapter = EarlyAdapter()
        val process = mockk<RunningProcess>(relaxed = true)
        every { process.inputStream } returns adapter.input
        every { process.outputStream } returns adapter
        val executor = mockk<ProcessExecutor>()
        coEvery { executor.start(any()) } returns Result.success(process)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val service = DebugService(executor, scope, dotNetBreakpoints = { saved })
        try {
            withTimeout(5000) { block(service, adapter) }
        } finally {
            service.dispose()
            scope.cancel()
            adapter.close()
        }
    }

    private class EarlyAdapter : ByteArrayOutputStream() {
        val input = PipedInputStream(8192)
        val commands = mutableListOf<String>()
        private val replies = PipedOutputStream(input)
        val arguments = mutableMapOf<String, JsonObject>()
        var capabilities = "{}"

        fun sourceBreakpoints() =
            arguments
                .getValue("setBreakpoints")
                .getValue("breakpoints")
                .jsonArray

        fun filters() =
            arguments
                .getValue("setExceptionBreakpoints")
                .getValue("filters")
                .jsonArray
                .map { it.jsonPrimitive.content }

        override fun flush() {
            val body = toString(Charsets.UTF_8).substringAfter("\r\n\r\n")
            reset()
            val request = Json.parseToJsonElement(body).jsonObject
            val command = request.getValue("command").jsonPrimitive.content
            val args = request["arguments"]
            if (args is JsonObject) arguments[command] = args
            commands.add(command)
            when (command) {
                "initialize" -> {
                    emit("""{"seq":1,"type":"event","event":"initialized"}""")
                    respond(1, command, capabilities)
                }

                "setExceptionBreakpoints" -> {
                    respond(commands.size, command)
                }

                "setBreakpoints" -> {
                    respond(commands.size, command, """{"breakpoints":[]}""")
                }

                "configurationDone" -> {
                    if (commands[1] == "attach") {
                        // netcoredbg sends the loaded modules before replying to configurationDone.
                        repeat(20) { emit("""{"seq":${it + 5},"type":"event","event":"module"}""") }
                    }
                    respond(commands.size, command)
                    respond(2, commands[1])
                }
            }
        }

        private fun respond(
            request: Int,
            command: String,
            body: String = "{}",
        ) {
            emit(
                """{"seq":${request + 1},"type":"response","request_seq":$request,"command":"$command","success":true,"body":$body}""",
            )
        }

        private fun emit(body: String) {
            replies.write("Content-Length: ${body.length}\r\n\r\n$body".toByteArray())
            replies.flush()
        }

        override fun close() {
            replies.close()
            super.close()
        }
    }
}
