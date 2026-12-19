package su.kidoz.jetaprog.app.plugin

import com.sun.management.OperatingSystemMXBean
import com.sun.management.UnixOperatingSystemMXBean
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.measureTime

/** Compare idle project costs in one headless IDE, including a return to the welcome screen. */
class ProjectIdleBenchmark {
    private val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
    private val heap = ManagementFactory.getMemoryMXBean()

    private data class Case(
        val name: String,
        val entry: File,
        val solution: File? = entry.takeIf { it.isFile },
    )

    @Test
    fun compareOpenAndClosedSessions() =
        runBlocking {
            val root = Files.createTempDirectory("idle-projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val cases = fixtures(root)
                app.initialize()
                // Warm every case, then rotate the first case to distribute JVM warmup effects.
                repeat(cases.size + 1) { round ->
                    for (offset in cases.indices) {
                        val case = cases[(round + offset) % cases.size]
                        app.sample(case, round)
                    }
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun fixtures(root: File): List<Case> {
        val empty = root.resolve("empty").apply { mkdir() }
        val single = createSolution(root.resolve("single").apply { mkdir() })
        val mixed = root.resolve("mixed").apply { mkdir() }
        val solution = createSolution(mixed)
        mixed.resolve("pyproject.toml").writeText("[project]\nname = 'demo'")
        mixed.resolve("package.json").writeText("""{"name":"web"}""")
        addFiles(mixed)
        val python = root.resolve("python").apply { mkdir() }
        val node = root.resolve("node").apply { mkdir() }
        // Identical payloads distinguish the cost of watching each dependency directory.
        addFiles(python.resolve(".venv/lib/site-packages"))
        addFiles(node.resolve("node_modules"))
        return listOf(
            Case("empty", empty),
            Case("single", single),
            Case("mixed-folder", mixed, solution),
            Case("mixed-solution", solution),
            Case("venv", createSolution(python)),
            Case("node-modules", createSolution(node)),
        )
    }

    private fun addFiles(root: File) {
        repeat(128) { module ->
            val folder = root.resolve("module$module").apply { mkdirs() }
            repeat(8) { index ->
                folder.resolve("script$index.py").writeText("value = $index")
                folder.resolve("script$index.ts").writeText("export const value = $index")
            }
        }
    }

    private suspend fun JetaProgApplication.sample(
        case: Case,
        round: Int,
    ) {
        val opening = measureTime { openProject(case.entry.path) }
        val reference = checkSession(case)
        delay(500)
        val openHeap = settledHeap()
        val openFiles = fileCount()
        val start = os.processCpuTime
        val interval = measureTime { delay(1500) }
        val end = os.processCpuTime
        val cpu = if (start >= 0 && end >= start) (end - start) * 100.0 / interval.inWholeNanoseconds else null
        assertNotNull(session.value).assertIdleStartup()
        closeProject()
        assertNull(session.value)
        delay(500)
        val closedHeap = settledHeap()
        println(
            "PROJECT_IDLE case=${case.name} round=$round open_us=${opening.inWholeMicroseconds} " +
                "heap_open_kib=$openHeap heap_closed_kib=$closedHeap cpu_pct=$cpu " +
                "fds_open=$openFiles fds_closed=${fileCount()} collected=${reference.refersTo(null)}",
        )
    }

    private suspend fun JetaProgApplication.checkSession(case: Case): WeakReference<ProjectSession> {
        val current = assertNotNull(session.value)
        assertEquals(case.solution?.path, current.dotNet.state.value.entry)
        assertEquals(case.entry.isFile, current.dotNet.explicitSelection)
        current.assertIdleStartup()
        return WeakReference(current)
    }

    private suspend fun settledHeap(): Long {
        heap.gc()
        delay(200)
        return heap.heapMemoryUsage.used / 1024
    }

    private fun fileCount(): Long? = (os as? UnixOperatingSystemMXBean)?.openFileDescriptorCount
}
