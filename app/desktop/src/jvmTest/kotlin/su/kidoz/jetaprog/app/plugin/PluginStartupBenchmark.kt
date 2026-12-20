package su.kidoz.jetaprog.app.plugin

import com.sun.management.OperatingSystemMXBean
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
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
            try {
                app.measureStartup(solution, solution, "PLUGIN_SAMPLE")
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}

internal suspend fun JetaProgApplication.measureStartup(
    entry: File,
    solution: File,
    label: String,
) {
    val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
    val heap = ManagementFactory.getMemoryMXBean()
    repeat(8) { index ->
        val elapsed = measureTime { openProject(entry.path) }
        val session = assertNotNull(this.session.value)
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
        assertEquals(entry == solution, session.dotNet.explicitSelection)
        session.assertIdleStartup()
        delay(500)
        heap.gc()
        delay(250)
        val used = heap.heapMemoryUsage.used / 1048576.0
        val cpu = os.processCpuTime
        val interval = measureTime { delay(1000) }
        val percent = (os.processCpuTime - cpu) * 100.0 / interval.inWholeNanoseconds
        session.assertIdleStartup()
        println(
            String.format(
                Locale.ROOT,
                "$label run=%d open_ms=%.2f heap_mib=%.2f idle_cpu_pct=%.2f",
                index,
                elapsed.inWholeNanoseconds / 1e6,
                used,
                percent,
            ),
        )
        closeProject()
        assertFalse(session.javaLevelsStarted, "Closing an idle project started Java analysis")
        assertTrue(session.initializedWorkspaceExtractors.isEmpty(), "Closing an idle project created extractors")
        assertNull(session.currentKotlinSymbolIndex, "Closing an idle project created the Kotlin index")
        assertNull(session.currentKotlinQuickFixes, "Closing an idle project created Kotlin quick fixes")
        assertFalse(session.kotlinAnalyzerInitialized, "Unexpected Kotlin analyzer after closing an idle project")
        assertFalse(session.kotlinRenameInitialized, "Closing an idle project created Kotlin rename")
        assertFalse(session.kotlinSearchInitialized, "Closing an idle project created Kotlin text search")
        assertNull(session.currentTextSearch, "Closing an idle project created Find in Files")
        assertNull(session.currentTerminal, "Closing an idle project created the terminal")
        assertNull(session.currentCommandPalette.value, "Closing an idle project created the command palette")
        assertNull(this.session.value)
    }
}

internal suspend fun ProjectSession.assertIdleStartup() {
    assertFalse(javaLevelsStarted, "Unexpected Java analysis on startup")
    assertTrue(initializedWorkspaceExtractors.isEmpty(), "Unexpected symbol extractors on startup")
    assertFalse(workspaceIndex.resident, "Unexpected workspace index on startup")
    assertNull(currentKotlinSymbolIndex, "Startup created the Kotlin index")
    assertFalse(kotlinIndex.resident, "Unexpected Kotlin index on startup")
    assertNull(currentKotlinQuickFixes, "Unexpected Kotlin quick fixes on startup")
    assertFalse(kotlinAnalyzerInitialized, "Unexpected Kotlin analyzer on startup")
    assertFalse(kotlinRenameInitialized, "Unexpected Kotlin rename creation on startup")
    assertFalse(kotlinSearchInitialized, "Unexpected Kotlin text search creation on startup")
    assertNull(currentTextSearch, "Unexpected Find in Files creation on startup")
    assertNull(currentTerminal, "Unexpected terminal creation on startup")
    assertNull(currentCommandPalette.value, "Unexpected command palette creation on startup")
    val database = databaseViewModel.state.value
    assertFalse(database.isLoadingProfiles || database.profilesLoaded, "Unexpected database profile read on startup")
    val agent = agentSessionViewModel.state.value
    assertTrue(agent.agentMenu.isEmpty() && agent.availableAgents.isEmpty(), "Unexpected agent discovery on startup")
    assertNull(pythonTools.value)
    assertFalse(languageRegistry.hasLspServer("python"))
    val report = pluginReports.first()
    assertTrue(report.plugins.none { it.active }, "Unexpected activation ${report.plugins.filter { it.active }}")
    assertTrue(report.servers.isEmpty(), "Unexpected startup servers ${report.servers}")
    assertFalse(embeddedServerRegistry.hasFactory("kotlin"))
    assertTrue(report.loadedFeatures.isEmpty(), "Unexpected startup work: ${report.loadedFeatures}")
}
