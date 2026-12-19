package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.dap.client.DapClient
import su.kidoz.jetaprog.dap.jvm.DapServerConnection
import su.kidoz.jetaprog.dap.jvm.JvmDebugAdapter
import su.kidoz.jetaprog.dap.protocol.InitializeRequestArguments
import su.kidoz.jetaprog.dap.protocol.LaunchRequestArguments
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.tools.ToolProvider
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TemporaryBreakpointTest {
    @Test
    fun onlyFirstLoopIterationStopsBeforeThePermanentBreakpoint() = withLoop(counted = false)

    @Test
    fun thirdVisitStopsOnceEvenAfterRemovingAnotherBreakpoint() = withLoop(counted = true)

    @Test
    fun runToCursorPreservesCountsAndCancelsAtAnEarlierStop() = withLoop(counted = true, runToCursor = true)

    @Test
    fun dependentStopSkipsEarlyVisitsUntilTheTriggerHitsItsCount() = withLoop(counted = false, dependent = true)

    private fun withLoop(
        counted: Boolean,
        runToCursor: Boolean = false,
        dependent: Boolean = false,
    ) = runBlocking<Unit> {
        val root = createTempDirectory("temporary-stop").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val source = compileLoop(root)
            val temporary = UserBreakpoint(source.path, 6, temporaryId = "first")
            val permanent = UserBreakpoint(source.path, 8)
            val token = if (runToCursor) "third" else null
            val third = if (counted) UserBreakpoint(source.path, 5, hitCondition = "3", temporaryId = token) else null
            val loopback = InetAddress.getLoopbackAddress()
            val port = ServerSocket(0, 1, loopback).use { it.localPort }
            ServerSocket(0, 1, loopback).use { server ->
                Socket(loopback, server.localPort).use { socket ->
                    val peer = server.accept()
                    thread(isDaemon = true) {
                        peer.use {
                            JvmDebugAdapter(DapServerConnection(it.getInputStream(), it.getOutputStream())).run()
                        }
                    }
                    val client = DapClient(socket.getInputStream(), socket.getOutputStream(), scope)
                    val markers =
                        if (dependent) {
                            listOf(
                                UserBreakpoint(source.path, 6, hitCondition = "2", triggerKey = "counted"),
                                UserBreakpoint(source.path, 5, temporaryId = "child", dependsOn = "counted"),
                                permanent,
                            )
                        } else {
                            listOfNotNull(temporary, permanent, third)
                        }
                    val config =
                        RunConfiguration(
                            ConfigurationId.generate(),
                            "Loop",
                            ConfigurationType.GRADLE,
                            settings = ConfigurationSettings.Gradle(":run"),
                        )
                    val session = DebugSession("loop", config, client, scope, initialBreakpoints = markers)
                    try {
                        withTimeout(60_000) {
                            runLoop(session, root, port, markers, runToCursor)
                        }
                    } finally {
                        runCatching { client.disconnect(terminateDebuggee = true) }.onFailure { /* Best effort. */ }
                        session.dispose()
                    }
                }
            }
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }

    private fun compileLoop(root: File): File {
        val source = root.resolve("Loop.java")
        source.writeText(
            """
            public class Loop {
                public static void main(String[] args) {
                    int sum = 0;
                    for (int i = 0; i < 5; i++) {
                        sum += i;
                        sum++;
                    }
                    System.out.println(sum);
                }
            }
            """.trimIndent(),
        )
        val compiler = assertNotNull(ToolProvider.getSystemJavaCompiler())
        assertEquals(0, compiler.run(null, null, null, "-g", source.path))
        return source
    }

    private suspend fun runLoop(
        session: DebugSession,
        root: File,
        port: Int,
        markers: List<UserBreakpoint>,
        runToCursor: Boolean,
    ) {
        val client = session.client
        client.start()
        val init = InitializeRequestArguments(adapterID = "jetaprog-jvm")
        assertTrue(client.initialize(init).isSuccess)
        val launch =
            LaunchRequestArguments(
                program = File(System.getProperty("java.home"), "bin/java").path,
                args =
                    listOf(
                        "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=$port",
                        "-cp",
                        root.path,
                        "Loop",
                    ),
                cwd = root.path,
                attachPort = port,
                sourceRoots = listOf(root.path),
            )
        assertTrue(client.launch(launch, session::startEventListener).isSuccess)
        assertEquals(6, session.selectedFrame.first { it != null }?.line)
        val manager = session.breakpointManager
        assertEquals(markers.any { it.temporaryId == "first" }, manager.wasConsumed("first"))
        assertEquals(markers.filter { it.temporaryId != "first" }.map { it.id }.toSet(), manager.breakpoints.value.keys)
        if (runToCursor) {
            val file = markers.first().filePath
            assertTrue(session.runToCursor(file, 99).isFailure)
            assertEquals(DebugState.PAUSED, session.state.value)
            // Reach visit two despite the third-visit count, then run to the next statement.
            assertEquals(5, resumeToLine(session) { session.runToCursor(file, 5) })
            assertTrue(!manager.wasConsumed("third"))
            assertEquals(6, resumeToLine(session) { session.runToCursor(file, 6) })
            // Visit three interrupts the run to line 6. Continuing must now reach line 8.
            assertEquals(5, resumeToLine(session) { session.runToCursor(file, 6) })
            assertTrue(manager.wasConsumed("third"))
        } else if (markers.any { it.hitCondition != null }) {
            assertEquals(5, resumeToLine(session))
            val variables = session.variables.first { rows -> rows.any { it.name == "i" } }
            assertEquals("2", variables.single { it.name == "i" }.value)
        }
        assertEquals(8, resumeToLine(session))
        assertTrue(session.continueExecution().isSuccess)
        assertEquals(0, session.exitCode.first { it != null })
    }

    private suspend fun resumeToLine(
        session: DebugSession,
        resume: suspend () -> Result<Unit> = session::continueExecution,
    ): Int? {
        // The inspection ID changes before the previous frame is cleared. Wait for a newly decoded
        // frame, even when the adapter stops again on the same line and reuses the frame ID.
        val previous = assertNotNull(session.selectedFrame.value)
        resume().getOrThrow()
        return session.selectedFrame.first { it != null && it !== previous }?.line
    }
}
