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
    fun onlyFirstLoopIterationStopsBeforeThePermanentBreakpoint() =
        runBlocking<Unit> {
            val root = createTempDirectory("temporary-stop").toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val source = compileLoop(root)
                val temporary = UserBreakpoint(source.path, 5, temporaryId = "first")
                val permanent = UserBreakpoint(source.path, 7)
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
                        val markers = listOf(temporary, permanent)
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
                                runLoop(session, root, port, permanent)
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
                    for (int i = 0; i < 2; i++) {
                        sum += i;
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
        permanent: UserBreakpoint,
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
        assertEquals(5, session.selectedFrame.first { it != null }?.line)
        val manager = session.breakpointManager
        assertTrue(manager.wasConsumed("first"))
        assertEquals(setOf(permanent.id), manager.breakpoints.value.keys)
        val firstStop = session.inspectionId
        assertTrue(session.continueExecution().isSuccess)
        val next = session.selectedFrame.first { it != null && session.inspectionId > firstStop }
        assertEquals(7, next?.line)
        assertTrue(session.continueExecution().isSuccess)
        assertEquals(0, session.exitCode.first { it != null })
    }
}
