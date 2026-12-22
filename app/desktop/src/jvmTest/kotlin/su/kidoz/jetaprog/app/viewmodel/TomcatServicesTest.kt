package su.kidoz.jetaprog.app.viewmodel

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationManager
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.DeploymentSource
import su.kidoz.jetaprog.configuration.JvmConfigurationStorage
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TomcatServicesTest {
    @TempDir
    lateinit var root: File

    @Test
    fun failedPrerequisiteStopsTomcatAndFailsItsCompoundParent() {
        val manager = ConfigurationManager(JvmConfigurationStorage(root.resolve("ide")))
        val executor = JvmProcessExecutor()
        val java = File(System.getProperty("java.home"), "bin/java")
        val prerequisite =
            RunConfiguration(
                ConfigurationId("build"),
                "Build",
                ConfigurationType.APPLICATION,
                settings = ConfigurationSettings.Application(java.path, listOf("--invalid-test-option")),
            )
        val target =
            RunConfiguration(
                ConfigurationId("server"),
                "Server",
                ConfigurationType.TOMCAT_LOCAL,
                settings = TomcatLocalSettings("unused", DeploymentSource.WarFile("missing.war")),
                beforeLaunch = listOf(BeforeLaunchTask.RunConfiguration(prerequisite.id)),
            )
        val compound =
            RunConfiguration(
                ConfigurationId("group"),
                "Group",
                ConfigurationType.COMPOUND,
                settings = ConfigurationSettings.Compound(listOf(target.id)),
            )
        runBlocking(Dispatchers.Main) {
            val orchestrator = ExecutionOrchestrator(executor, this)
            val model =
                ConfigurationViewModel(
                    manager,
                    executor,
                    mockk(),
                    mockk(),
                    orchestrator,
                    mockk(),
                    discoverPython = { false },
                )
            try {
                assertTrue(manager.initialize(root.path).isSuccess)
                listOf(prerequisite, target, compound).forEach { assertTrue(manager.addConfiguration(it).isSuccess) }
                assertEquals(3, model.perform(ConfigurationIntent.Initialize(root.path)).configurations.size)
                for (entry in listOf(target, compound)) {
                    model.dispatch(ConfigurationIntent.Run(entry.id))
                    val result =
                        withTimeout(15000) {
                            model.state.first { it.outputConfigurationId == entry.id && !it.isRunning }
                        }
                    assertEquals(-1, result.lastExecutionExitCode)
                    assertTrue(result.executionOutput.any { "Build:" in it.text }, result.executionOutput.toString())
                    assertFalse(result.executionOutput.any { "WAR file missing" in it.text })
                }
            } finally {
                model.dispose()
                orchestrator.dispose()
            }
        }
    }

    @Test
    fun runPanelTracksConcurrentServersAndStopsOnlyTheSelectedProcess() {
        val home = System.getenv("JETAPROG_TEST_TOMCAT")
        assumeTrue(!home.isNullOrBlank())
        val manager = ConfigurationManager(JvmConfigurationStorage(root.resolve("ide")))
        val model =
            ConfigurationViewModel(
                manager,
                JvmProcessExecutor(),
                mockk(),
                mockk(),
                mockk(),
                mockk(),
                discoverPython = { false },
            )
        val app = root.resolve("web").apply { mkdirs() }

        fun config(name: String) =
            RunConfiguration(
                ConfigurationId(name),
                name,
                ConfigurationType.TOMCAT_LOCAL,
                settings =
                    TomcatLocalSettings(
                        home,
                        DeploymentSource.ExplodedWar(app.path),
                        httpPort = ServerSocket(0).use { it.localPort },
                    ),
                allowParallelRun = true,
            )
        runBlocking(Dispatchers.Main) {
            val first = config("First")
            val second = config("Second")

            suspend fun ready(target: RunConfiguration) {
                val state =
                    withTimeout(20000) {
                        model.state.first { state ->
                            target.id !in state.runningServers ||
                                state.executionOutput.any { it.text.startsWith("Tomcat listening") }
                        }
                    }
                assertTrue(target.id in state.runningServers, state.executionOutput.toString())
            }
            try {
                assertTrue(manager.initialize(root.path).isSuccess)
                assertTrue(manager.addConfiguration(first).isSuccess)
                assertTrue(manager.addConfiguration(second).isSuccess)
                assertEquals(2, model.perform(ConfigurationIntent.Initialize(root.path)).configurations.size)
                for (target in listOf(first, second)) {
                    assertTrue(model.perform(ConfigurationIntent.Run(target.id)).isRunning)
                    ready(target)
                }
                assertEquals(2, model.state.value.runningServers.size)
                assertEquals(first.id, model.perform(ConfigurationIntent.ShowServer(first.id)).outputConfigurationId)
                assertEquals(listOf(second.id), model.perform(ConfigurationIntent.Stop).runningServers)
                assertTrue(model.perform(ConfigurationIntent.Restart).isRunning)
                ready(second)
                assertFalse(model.perform(ConfigurationIntent.Stop).isRunning)
            } finally {
                model.dispose()
            }
        }
    }
}
