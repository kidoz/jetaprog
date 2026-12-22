package su.kidoz.jetaprog.app.dotnet

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/** Live netcoredbg PID attach and detach without terminating the target process. */
@EnabledIfEnvironmentVariable(named = "JETAPROG_NETCOREDBG", matches = ".+")
class DotNetPidAttachLiveTest {
    @Test
    fun attachByPidConnectsAndDetachLeavesTargetAlive() =
        runBlocking<Unit> {
            val debugger = System.getenv("JETAPROG_NETCOREDBG")
            val root = Files.createTempDirectory("pid-attach").toRealPath().toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val processes = JvmProcessExecutor()
            var targetProc: Process? = null
            try {
                root.resolve("AttachDemo.csproj").writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>""",
                )
                root.resolve("Program.cs").writeText(
                    """
                    using System;
                    using System.IO;
                    using System.Threading;
                    for (int i = 0; i < 200; i++) {
                        File.AppendAllText("heartbeat.txt", i.ToString() + "\n");
                        Thread.Sleep(100);
                    }
                    """.trimIndent(),
                )
                val build = processes.execute(listOf("dotnet", "build"), root.path, emptyMap(), 120_000).getOrThrow()
                assertTrue(build.isSuccess, build.stdout + build.stderr)
                val dll = root.resolve("bin/Debug/net10.0/AttachDemo.dll").absolutePath

                val proc = ProcessBuilder("dotnet", dll).directory(root).redirectErrorStream(true).start()
                targetProc = proc
                val heartbeat = root.resolve("heartbeat.txt")
                withTimeout(10_000) {
                    while (!heartbeat.isFile || heartbeat.readLines().isEmpty()) delay(50)
                }

                val tools = DotNetToolchain(debugger = debugger)
                val service =
                    DebugService(processes, scope, {
                        su.kidoz.jetaprog.dap.service
                            .DotNetBreakpoints()
                    }) { tools }
                try {
                    val config =
                        RunConfiguration(
                            ConfigurationId.generate(),
                            "Attach PID",
                            ConfigurationType.DOTNET_DEBUG,
                            settings =
                                ConfigurationSettings.DotNetDebug(
                                    programPath = dll,
                                    attachProcessId = proc.pid().toInt(),
                                ),
                        )
                    val session = service.startDebugSession(config, root.path).getOrThrow()
                    delay(500)
                    service.stopSession(session.id)
                    delay(500)
                    assertTrue(proc.isAlive, "attached target must still be alive after debugger stop/detach")
                    assertTrue(service.sessions.value.isEmpty(), "debug session should be removed after stop")
                } finally {
                    service.dispose()
                }
            } finally {
                targetProc?.destroy()
                scope.cancel()
                root.deleteRecursively()
            }
        }
}
