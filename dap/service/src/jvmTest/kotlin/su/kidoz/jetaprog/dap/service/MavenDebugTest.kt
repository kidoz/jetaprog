package su.kidoz.jetaprog.dap.service

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.JavaCommand
import su.kidoz.jetaprog.configuration.mavenLaunch
import su.kidoz.jetaprog.dap.jvm.JdiDebugTarget
import su.kidoz.jetaprog.dap.protocol.ContinuedEventBody
import su.kidoz.jetaprog.dap.protocol.DapBreakpoint
import su.kidoz.jetaprog.dap.protocol.DapSourceBreakpoint
import su.kidoz.jetaprog.dap.protocol.ExitedEventBody
import su.kidoz.jetaprog.dap.protocol.OutputEventBody
import su.kidoz.jetaprog.dap.protocol.StoppedEventBody
import su.kidoz.jetaprog.dap.protocol.ThreadEventBody
import su.kidoz.jetaprog.platform.process.CommandResolver
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MavenDebugTest {
    private class Events : JdiDebugTarget.Listener {
        val ready = CompletableFuture<Unit>()
        val stop = CompletableFuture<StoppedEventBody>()
        val exit = CompletableFuture<Int>()
        val output = StringBuffer()

        override fun onInitialized() {
            ready.complete(Unit)
        }

        override fun onStopped(body: StoppedEventBody) {
            stop.complete(body)
        }

        override fun onOutput(body: OutputEventBody) {
            output.append(body.output)
            println(body.output)
        }

        override fun onExited(body: ExitedEventBody) {
            exit.complete(body.exitCode)
        }

        override fun onContinued(body: ContinuedEventBody) = Unit

        override fun onThread(body: ThreadEventBody) = Unit

        override fun onBreakpointChanged(breakpoint: DapBreakpoint) = Unit

        override fun onTerminated() = Unit
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_MAVEN_FIXTURE", matches = ".+")
    fun breakInSelectedApplication() {
        val root = System.getenv("JETAPROG_MAVEN_FIXTURE")?.let(::File) ?: return
        val goals = mapOf("plain" to "compile exec:java", "boot" to "spring-boot:run", "micro" to "mn:run")
        for ((module, goal) in goals) {
            val port = ServerSocket(0).use { it.localPort }
            val dir = root.resolve(module)
            val args = listOf("-B", "-o", "-s", root.resolve("settings.xml").path, "-f", dir.resolve("pom.xml").path)
            val profile =
                when (module) {
                    "boot" -> listOf("-Dspring-boot.run.profiles=local,dev")
                    "micro" -> listOf("-Dmicronaut.environments=local,dev")
                    else -> emptyList()
                }
            val config =
                ConfigurationSettings
                    .Java(
                        JavaCommand.DEBUG,
                        JavaBuildTool.MAVEN,
                        goal,
                        executable = CommandResolver.resolve("mvn"),
                        buildArguments = args + profile,
                    ).mavenLaunch(dir.path, port)
            val events = Events()
            val target = JdiDebugTarget(events)
            val source = dir.resolve("src/main/java/demo/App.java")
            try {
                target.launch(config.command, dir.path, config.environment, "127.0.0.1", port, 30_000, listOf(dir.path))
                events.ready.get(35, TimeUnit.SECONDS)
                target.setBreakpoints(source.path, listOf(DapSourceBreakpoint(line = 4)))
                target.configurationDone()
                val thread = requireNotNull(events.stop.get(30, TimeUnit.SECONDS).threadId)
                val frame = target.stackTrace(thread, 0, 1).first()
                assertEquals(source.path, frame.source?.path)
                assertTrue(frame.name.contains("App.main"))
                target.resume(thread)
                assertEquals(0, events.exit.get(30, TimeUnit.SECONDS))
                val expected = if (module == "plain") "true" else "[local, dev]"
                assertTrue("PROBE $module $expected" in events.output)
            } finally {
                target.disconnect(true)
            }

            val stopped = Events()
            val second = JdiDebugTarget(stopped)
            try {
                second.launch(config.command, dir.path, config.environment, "127.0.0.1", port, 30_000, listOf(dir.path))
                stopped.ready.get(35, TimeUnit.SECONDS)
            } finally {
                second.disconnect(true)
            }
            stopped.exit.get(15, TimeUnit.SECONDS)
            val listening =
                runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1000) } }.isSuccess
            assertFalse(listening, "Debug port still open after Stop in $module")
        }
    }
}
