package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import su.kidoz.jetaprog.build.server.TomcatRunner
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.DeploymentSource
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.URLClassLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TomcatDebugTest {
    @TempDir
    lateinit var root: File

    private var adapter: RunningProcess? = null

    @Test
    fun debuggerResumesCatalinaAndDetachesWithoutKillingTheServer() {
        val home = System.getenv("JETAPROG_TEST_TOMCAT")
        assumeTrue(!home.isNullOrBlank())
        val settings =
            TomcatLocalSettings(
                home,
                DeploymentSource.ExplodedWar("web"),
                httpPort = freePort(),
                debugPort = freePort(),
            )
        val config =
            RunConfiguration(
                ConfigurationId("test"),
                "Tomcat",
                ConfigurationType.TOMCAT_LOCAL,
                settings = settings,
            )
        root.resolve("web").mkdirs()
        root.resolve("web/index.html").writeText("running")
        val url = URI("http://127.0.0.1:${settings.httpPort}/index.html").toURL()
        val executor = JvmProcessExecutor()
        val runner = TomcatRunner(executor, root, ::println)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val service = DebugService(adapterExecutor(executor), scope)
        runBlocking {
            val server =
                launch {
                    runner.run(settings, debug = true) {
                        val session = service.startDebugSession(config, root.path).getOrThrow()
                        assertEquals(config, session.configuration)
                    }
                }
            try {
                withTimeout(30000) {
                    while (withContext(Dispatchers.IO) { runCatching { url.readText() }.getOrNull() } != "running") {
                        delay(200)
                    }
                }
                val session =
                    service.sessions.value.values
                        .single()
                session.refreshThreads()
                assertTrue(session.threads.value.isNotEmpty())
                service.stopSession(session.id)
                assertEquals("running", url.readText())
            } finally {
                server.cancelAndJoin()
                service.dispose()
                scope.cancel()
                val process = checkNotNull(adapter)
                withTimeout(5000) { process.waitFor() }
                assertTrue(!process.isAlive)
            }
        }
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    // Gradle isolates the test runtime behind a class loader rather than java.class.path.
    private fun adapterExecutor(delegate: ProcessExecutor): ProcessExecutor {
        val loader = javaClass.classLoader as? URLClassLoader
        val classpath =
            loader?.urLs?.joinToString(File.pathSeparator) { File(it.toURI()).path }
                ?: System.getProperty("java.class.path")
        return object : ProcessExecutor by delegate {
            override suspend fun start(config: ProcessConfig): Result<RunningProcess> {
                val command = config.command.toMutableList()
                command[command.indexOf("-cp") + 1] = classpath
                return delegate
                    .start(
                        config.copy(command = command, workingDirectory = null),
                    ).onSuccess { adapter = it }
            }
        }
    }
}
