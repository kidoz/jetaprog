package su.kidoz.jetaprog.app.plugin

import com.sun.management.OperatingSystemMXBean
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.JetaProgApplication
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

internal fun createSolution(root: File): File {
    root.resolve("Program.cs").writeText("""Console.WriteLine("Hello");""")
    root.resolve("App.csproj").writeText(
        """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>""",
    )
    return root.resolve("App.slnx").apply { writeText("""<Solution><Project Path="App.csproj" /></Solution>""") }
}

/** Opt-in measurements of the desktop project lifecycle, without rendering a window. */
class PluginStartupBenchmark {
    @Test
    fun openCSharpSolution() =
        runBlocking {
            val root = Files.createTempDirectory("plugin-startup").toRealPath().toFile()
            val solution = createSolution(root)
            val app = JetaProgApplication(mcpPort = 0)
            val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
            val heap = ManagementFactory.getMemoryMXBean()
            try {
                repeat(8) { index ->
                    val elapsed = measureTime { app.openProject(solution.path) }
                    val session = assertNotNull(app.session.value)
                    assertEquals(solution.path, session.dotNet.state.value.entry)
                    assertEquals(
                        "App.csproj",
                        File(
                            session.dotNet.state.value.targets
                                .single()
                                .path,
                        ).name,
                    )
                    assertFalse(session.dotNet.state.value.evaluated)
                    assertNull(session.pythonTools.value)
                    assertFalse(session.languageRegistry.hasLspServer("python"))
                    val report = session.pluginReports.first()
                    assertTrue(report.plugins.none { it.active })
                    assertTrue(report.servers.isEmpty())
                    assertTrue(report.loadedFeatures.isEmpty(), "Unexpected startup work: ${report.loadedFeatures}")
                    delay(500)
                    heap.gc()
                    delay(250)
                    val used = heap.heapMemoryUsage.used / 1048576.0
                    val cpu = os.processCpuTime
                    val interval = measureTime { delay(1000) }
                    val percent = (os.processCpuTime - cpu) * 100.0 / interval.inWholeNanoseconds
                    println(
                        String.format(
                            Locale.ROOT,
                            "PLUGIN_SAMPLE run=%d open_ms=%.2f heap_mib=%.2f idle_cpu_pct=%.2f",
                            index,
                            elapsed.inWholeNanoseconds / 1e6,
                            used,
                            percent,
                        ),
                    )
                    app.closeProject()
                    assertNull(app.session.value)
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
