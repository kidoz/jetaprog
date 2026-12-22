package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DebugServicePythonAttachTest {
    @Test
    fun attachesOverTcpToRunningDebugpyProcessAndDetachesWithoutKillingIt() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")

        val port = ServerSocket(0).use { it.localPort }
        val dir = Files.createTempDirectory("jp-debugpy-attach").toRealPath().toFile()
        val script =
            """
            import debugpy
            debugpy.listen(("127.0.0.1", $port))
            print("READY", flush=True)
            value = 10
            import time
            deadline = time.time() + 30
            while time.time() < deadline:
                time.sleep(0.05)
            print("SURVIVED", value, flush=True)
            """.trimIndent()
        val scriptFile = File(dir, "target.py").apply { writeText(script) }
        val target = ProcessBuilder(python, "-Xfrozen_modules=off", scriptFile.absolutePath).directory(dir).start()
        val reader = target.inputStream.bufferedReader()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ready = runBlocking { kotlinx.coroutines.withContext(Dispatchers.IO) { reader.readLine() } }
            assertEquals("READY", ready)

            val service =
                DebugService(
                    processExecutor = JvmProcessExecutor(),
                    scope = scope,
                )
            runBlocking {
                val config =
                    RunConfiguration(
                        ConfigurationId.generate(),
                        "Attach test",
                        ConfigurationType.PYTHON,
                        settings =
                            ConfigurationSettings.Python(
                                scriptPath = "",
                                pythonInterpreter = python,
                                workingDirectory = dir.path,
                                attachHost = "127.0.0.1",
                                attachPort = port,
                            ),
                    )
                val session = service.startDebugSession(config, dir.path).getOrThrow()
                assertEquals(1, service.sessions.value.size)
                service.stopSession(session.id)
                assertEquals(0, service.sessions.value.size)
                service.dispose()
            }

            // Confirm the debuggee survived detachment, then terminate it normally.
            Thread.sleep(300)
            assertTrue(target.isAlive, "Target process must still be alive after debugger detaches")
            target.destroy()
            assertTrue(target.waitFor(5, TimeUnit.SECONDS))
        } finally {
            if (target.isAlive) target.destroyForcibly()
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
