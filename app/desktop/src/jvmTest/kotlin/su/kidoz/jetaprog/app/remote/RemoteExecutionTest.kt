package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.terminal.PtyTerminalBackend
import su.kidoz.jetaprog.app.terminal.TerminalBackendOutput
import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RemoteExecutionTest {
    private val target = SshEndpoint("fixture", "/srv/shop")
    private val local = File("SSH-shop").absolutePath

    private fun config(settings: ConfigurationSettings) =
        RunConfiguration(ConfigurationId.generate(), "Demo", ConfigurationType.PYTHON, settings = settings)

    @Test
    fun preparesPortableCommandsWithoutLookingForLocalTools() =
        runBlocking {
            val runner = ExecutionOrchestrator(JvmProcessExecutor(), this)
            try {
                val gradle = config(ConfigurationSettings.Gradle(":app:test", listOf("--info")))
                val node = config(ConfigurationSettings.Node(script = "start", arguments = listOf("two words")))
                val cargo = config(ConfigurationSettings.CargoRun(bin = "tool"))
                val cases =
                    listOf(
                        gradle to "'./gradlew' ':app:test' '--info'",
                        node to "'npm' 'run' 'start' '--' 'two words'",
                        cargo to "'cargo' 'run' '--bin=tool'",
                    )
                for ((configuration, command) in cases) {
                    val launch = runner.remoteCommand(configuration, local, target)
                    assertEquals("cd '/srv/shop' && exec $command", launch.preview)
                    val profile = target.terminal(launch)
                    assertEquals(SSH_PROFILE, profile.id)
                    assertEquals(launch.preview, profile.arguments.lines().last())
                    assertEquals("SSH · fixture · Demo", profile.name)
                }
            } finally {
                runner.dispose()
            }
        }

    @Test
    fun refusesUnsupportedTasksAndEnvironmentOverrides() =
        runBlocking {
            val runner = ExecutionOrchestrator(JvmProcessExecutor(), this)
            try {
                val python = ConfigurationSettings.Python("demo.py")
                val blocked =
                    listOf(
                        config(python.copy(workingDirectory = "../other")),
                        config(python.copy(envFile = ".env")),
                        config(python.copy(environment = mapOf("VARIABLE" to "local value"))),
                        config(python.copy(scriptArguments = listOf("line\nbreak"))),
                        config(python).copy(beforeLaunch = listOf(BeforeLaunchTask.Build)),
                        config(ConfigurationSettings.ShellScript("echo text", isFile = false)),
                        config(ConfigurationSettings.CMakeBuild()),
                    )
                for (configuration in blocked) {
                    assertFailsWith<IllegalArgumentException> { runner.remoteCommand(configuration, local, target) }
                }
                for (bad in listOf("", "codex --version", "-x", "agent\nname")) {
                    assertFailsWith<IllegalArgumentException> { RemoteAgent.CUSTOM.command(target, bad) }
                }
            } finally {
                runner.dispose()
            }
            Unit
        }

    @Test
    fun buildRunAndInteractiveAgentUseRemoteFilesAndReturnExitCodes() =
        runBlocking {
            val configFile = testConfig()
            val root = createTempDirectory("remote-run").toFile().canonicalFile
            val runner = ExecutionOrchestrator(JvmProcessExecutor(), this)
            try {
                val remote = root.resolve("remote O'Brien").apply { mkdir() }
                val localCopy = root.resolve("local").apply { mkdir() }
                val host = SshEndpoint("fixture", remote.path)

                suspend fun run(
                    command: RemoteCommand,
                    code: Int,
                    input: String? = null,
                ): String {
                    val profile = host.terminal(command)
                    val backend =
                        if (configFile == null) {
                            PtyTerminalBackend.start(listOf("/bin/sh", "-c", command.preview), localCopy.path)
                        } else {
                            val fixture = profile.copy(arguments = "-F\n$configFile\n" + profile.arguments)
                            PtyTerminalBackend.start(localCopy.path, profile = fixture)
                        }.getOrThrow()
                    try {
                        input?.let { backend.write("$it\r".encodeToByteArray()) }
                        val output = withTimeout(15000) { backend.output.toList() }
                        val text = output.filterIsInstance<TerminalBackendOutput.Text>().joinToString("") { it.value }
                        assertEquals(TerminalBackendOutput.Exited(code), output.last(), text)
                        return text
                    } finally {
                        backend.dispose()
                    }
                }

                val build = RemoteBuild.WRAPPER
                remote.resolve("gradlew").apply {
                    writeText("#!/bin/sh\nprintf '%s' \"\$1\" > result.txt\n")
                    check(setExecutable(true))
                }
                run(RemoteCommand(build.label, host.folder, build.arguments), 0)
                assertEquals("build", remote.resolve("result.txt").readText())
                val script = "tools/hello world.py"
                remote.resolve("tools").mkdir()
                remote.resolve(script).writeText("import sys, os\nprint(os.getcwd(), sys.argv[1])\nsys.exit(7)")
                val literal = "O'Brien \$HOME ; two words"
                val settings =
                    ConfigurationSettings.Python(
                        File(localCopy, script).path,
                        pythonInterpreter = "python3",
                        scriptArguments = listOf(literal),
                        workingDirectory = File(localCopy, "tools").path,
                    )
                val command = runner.remoteCommand(config(settings), localCopy.path, host)
                val result = run(command, 7)
                assertTrue(result.contains(remote.resolve("tools").path), result)
                assertTrue(result.contains(literal), result)
                val agent =
                    remote.resolve("agent cli").apply {
                        writeText("#!/bin/sh\nread -r task\nprintf 'received %s' \"\$task\" > response.txt\n")
                        check(setExecutable(true))
                    }
                run(RemoteAgent.CUSTOM.command(host, agent.path), 0, "test interaction")
                assertEquals("received test interaction", remote.resolve("response.txt").readText())
                assertTrue(localCopy.listFiles().orEmpty().isEmpty())
            } finally {
                runner.dispose()
                root.deleteRecursively()
            }
            Unit
        }
}
