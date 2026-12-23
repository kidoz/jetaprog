package su.kidoz.jetaprog.platform.filesystem

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Workspace scans skip build output and tool state, wherever they start from. */
class ScanExclusionsTest {
    @Test
    fun buildOutputAndToolStateAreExcludedByName() {
        assertTrue(ScanExclusions.isExcludedDirectoryName("build"))
        assertTrue(ScanExclusions.isExcludedDirectoryName(".git"))
        assertTrue(ScanExclusions.isExcludedDirectoryName("node_modules"))
        assertFalse(ScanExclusions.isExcludedDirectoryName("src"))
        assertFalse(ScanExclusions.isExcludedDirectoryName("buildSrc"))
        assertFalse(ScanExclusions.isExcludedDirectoryName("outbox"))
    }

    @Test
    fun aPathIsExcludedWhenAnyOfItsDirectoriesIs() {
        assertTrue(ScanExclusions.isExcludedRelativePath("build/libs/app.jar"))
        assertTrue(ScanExclusions.isExcludedRelativePath(".git/HEAD"))
        assertTrue(ScanExclusions.isExcludedRelativePath("core/vcs/build/reports/a.txt"))
        assertTrue(ScanExclusions.isExcludedRelativePath("core\\vcs\\build\\reports\\a.txt"))
        assertFalse(ScanExclusions.isExcludedRelativePath("core/vcs/src/Vcs.kt"))
        assertFalse(ScanExclusions.isExcludedRelativePath("build.gradle.kts"))
        assertFalse(ScanExclusions.isExcludedRelativePath(""))
        assertFalse(ScanExclusions.isExcludedRelativePath("app/src/jvmMain/kotlin/a/build/Task.kt"))
        assertFalse(ScanExclusions.isExcludedRelativePath("src\\main\\java\\build\\Task.java"))
        assertTrue(ScanExclusions.isExcludedRelativePath("app/build/src/jvmMain/kotlin/build/Task.kt"))
    }

    @Test
    fun theOutputNamesAreTheOnesTheSymbolIndexSkips() {
        assertEquals(
            setOf("build", "out", "dist", "node_modules", "target", "bin", "obj"),
            ScanExclusions.OUTPUT_DIRECTORY_NAMES,
        )
        assertEquals(
            ScanExclusions.OUTPUT_DIRECTORY_NAMES + ScanExclusions.TOOL_STATE_DIRECTORY_NAMES,
            ScanExclusions.EXCLUDED_DIRECTORY_NAMES,
        )
    }
}

/** The recursive watcher reports source changes only, not churn under build output or tool state. */
class JvmFileSystemWatchTest {
    private val root = Files.createTempDirectory("jvm-fs-watch").toFile()

    @Test
    fun recursiveWatchSkipsExcludedDirectories() =
        runBlocking {
            val source = root.resolve("src").apply { mkdirs() }
            val pkg = root.resolve("src/commonMain/kotlin/a/build").apply { mkdirs() }
            val output = root.resolve("build").apply { mkdirs() }
            val toolState = root.resolve(".git").apply { mkdirs() }
            val events = mutableListOf<String>()
            val job =
                launch(Dispatchers.IO) {
                    JvmFileSystem().watch(root.path, recursive = true).collect { events += it.path }
                }

            suspend fun awaitEvent(file: java.io.File) {
                val absolute = file.absolutePath
                withTimeout(10_000) {
                    while (absolute !in events) {
                        file.writeText("changed ${events.size}")
                        delay(100)
                    }
                }
            }

            // Registration is asynchronous: wait until a source change is reported.
            awaitEvent(source.resolve("Main.kt"))
            awaitEvent(pkg.resolve("Task.kt"))
            events.clear()

            // Churn where nobody listens must stay silent.
            repeat(3) { output.resolve("report$it.txt").writeText("output") }
            toolState.resolve("HEAD").writeText("ref: refs/heads/main")
            delay(1500)

            assertTrue(events.none { path -> ScanExclusions.isExcludedRelativePath(path.removePrefix(root.path)) })
            awaitEvent(source.resolve("Other.kt"))
            job.cancelAndJoin()
            root.deleteRecursively()
            Unit
        }
}
