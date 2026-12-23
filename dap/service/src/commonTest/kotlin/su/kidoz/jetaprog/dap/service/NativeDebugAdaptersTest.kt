package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NativeDebugAdaptersTest {
    @Test
    fun autoModePrefersLldbDapAndFallsBackToLegacyBinary() {
        val modern =
            resolveNativeDebug(NativeDebugOptions(), "/ws") { name ->
                when (name) {
                    "lldb-dap", "lldb-vscode" -> "/usr/bin/$name"
                    else -> null
                }
            }
        assertEquals("/usr/bin/lldb-dap", modern.adapter.command.first())
        assertEquals("lldb-dap", modern.adapterId)
        assertTrue(modern.adapter.isNative)

        val legacy =
            resolveNativeDebug(NativeDebugOptions(), "/ws") { name ->
                if (name == "lldb-vscode") "/usr/bin/lldb-vscode" else null
            }
        assertEquals("/usr/bin/lldb-vscode", legacy.adapter.command.first())
    }

    @Test
    fun gdbModeUsesDapInterpreterAndExplicitOverrideWins() {
        val gdb = resolveNativeDebug(NativeDebugOptions(debugger = "gdb", executable = "/opt/gdb"), "/ws") { null }
        assertEquals(listOf("/opt/gdb", "--interpreter=dap"), gdb.adapter.command)
        assertEquals("gdb", gdb.adapterId)
        assertTrue(gdb.adapter.isNative)
    }

    @Test
    fun serviceMapsCmakeMesonAndApplicationConfigsToNativeAdapters() {
        val executor =
            object : ProcessExecutor {
                override suspend fun execute(
                    command: List<String>,
                    workingDirectory: String?,
                    environment: Map<String, String>,
                    timeoutMillis: Long,
                ): Result<ProcessResult> = Result.failure(UnsupportedOperationException())

                override suspend fun executeShell(
                    command: String,
                    workingDirectory: String?,
                    environment: Map<String, String>,
                    timeoutMillis: Long,
                ): Result<ProcessResult> = Result.failure(UnsupportedOperationException())

                override suspend fun start(config: ProcessConfig): Result<RunningProcess> =
                    Result.failure(UnsupportedOperationException())
            }
        val service =
            DebugService(
                processExecutor = executor,
                scope = CoroutineScope(EmptyCoroutineContext),
                nativeDebugOptions = { NativeDebugOptions() },
            )
        service.findNativeExecutable = { name -> if (name == "lldb-dap") "/usr/bin/lldb-dap" else null }

        val configs =
            listOf(
                ConfigurationSettings.Application(executablePath = "/ws/app"),
                ConfigurationSettings.CMakeBuild(targets = listOf("app")),
                ConfigurationSettings.MesonRun(executable = "app"),
            )
        for (settings in configs) {
            val adapter =
                service.getDebugAdapterConfig(
                    su.kidoz.jetaprog.configuration.RunConfiguration(
                        su.kidoz.jetaprog.configuration.ConfigurationId
                            .generate(),
                        "test",
                        ConfigurationType.APPLICATION,
                        settings = settings,
                    ),
                    "/ws",
                )
            assertNotNull(adapter)
            assertEquals("/usr/bin/lldb-dap", adapter.command.first())
        }
    }
}
