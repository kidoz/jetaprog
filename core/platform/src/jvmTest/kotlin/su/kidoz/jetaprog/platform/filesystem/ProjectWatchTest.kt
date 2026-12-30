package su.kidoz.jetaprog.platform.filesystem

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Real WatchService events, including the polling implementation on macOS. */
class ProjectWatchTest {
    private val root = Files.createTempDirectory("project-watch").toRealPath().toFile()
    private val events = ConcurrentLinkedQueue<FileSystemEvent>()
    private val changes = Channel<Pair<Set<String>, CompletableDeferred<Unit>>>()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun overflowRequiresRescanEvenWithoutAPath() {
        val overflow =
            object : WatchEvent<Any> {
                override fun kind() = StandardWatchEventKinds.OVERFLOW

                override fun context(): Any? = null

                override fun count() = 2
            }
        assertTrue(requiresRescan(listOf(overflow, overflow)))
        assertFalse(requiresRescan(emptyList()))
    }

    @Test
    fun slowConsumerCanReconstructLargeDirectoryAfterBurst() =
        runBlocking {
            val ready = CompletableDeferred<Unit>()
            val names =
                java.util.concurrent.ConcurrentHashMap
                    .newKeySet<String>()
            val job =
                launch(Dispatchers.IO) {
                    val tabs =
                        flow {
                            emit(emptySet<String>())
                            ready.complete(Unit)
                        }
                    JvmFileSystem().watchProject(root.path, tabs).collect { event ->
                        delay(2)
                        if (event.type == FileSystemEventType.RESCAN && event.path == root.path) {
                            names.addAll(root.list().orEmpty())
                        } else {
                            names.add(File(event.path).name)
                        }
                    }
                }
            try {
                withTimeout(5000) { ready.await() }
                repeat(5000) { root.resolve("file-$it").createNewFile() }
                withTimeout(12000) {
                    while (names.size != 5000) delay(50)
                }
                assertTrue(names == root.list().orEmpty().toSet())
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun pasteIsWatchedOnlyAfterTheCompletedFolderMovesIntoPlace() =
        watching {
            val staging = Files.createTempDirectory(root.toPath(), ".jetaprog-paste-")
            val copy = staging.resolve("folder")
            Files.createDirectories(copy.resolve("nested"))
            // Let the watcher process staging before attempting the move.
            await(root.resolve(".jetaprog-paste-notes").apply { writeText("ordinary file") })
            assertFalse(events.any { File(it.path).toPath().startsWith(staging) })

            val target = root.resolve("folder")
            Files.move(copy, target.toPath())
            await(target, FileSystemEventType.CREATED)
            await(target.resolve("nested/child.kt").apply { writeText("source") })
        }

    @Test
    fun existingEnvironmentReportsOnlyInterpreterInputsAndExplicitFiles() {
        val env = root.resolve(".venv")
        val packages = env.resolve("lib/site-packages").apply { mkdirs() }
        val bin = env.resolve("bin").apply { mkdir() }
        val scripts = env.resolve("Scripts").apply { mkdir() }
        val tab = packages.resolve("tab.py").apply { writeText("original") }
        val other = packages.resolve("other.py")
        watching {
            other.writeText("ignored")
            bin.resolve("pip").writeText("ignored")
            val config = env.resolve("pyvenv.cfg").apply { writeText("home = /usr") }
            val unix = bin.resolve("python").apply { writeText("unix") }
            val windows = scripts.resolve("python.exe").apply { writeText("windows") }
            await(config)
            await(unix)
            await(windows)
            tabs(tab)
            tab.appendText(" changed")
            other.appendText(" ignored")
            await(tab)
            tabs()
            assertFalse(events.any { it.path == other.path || it.path == bin.resolve("pip").path })
            events.clear()
            tab.appendText(" closed")
            await(root.resolve("main.kt").apply { writeText("source") })
            assertFalse(events.any { it.path == tab.path })
            assertFalse(events.any { it.path == other.path || it.path == bin.resolve("pip").path })
        }
    }

    @Test
    fun environmentCreatedLaterCanBeReplaced() =
        watching {
            val env = root.resolve(".venv")
            val packages = env.resolve("lib/site-packages").apply { mkdirs() }
            await(env)
            val bin = env.resolve("bin").apply { mkdir() }
            await(bin)
            val dependency = packages.resolve("dependency.py").apply { writeText("ignored") }
            await(bin.resolve("python").apply { writeText("interpreter") })
            assertFalse(events.any { it.path == dependency.path })
            assertTrue(env.deleteRecursively())
            await(env, FileSystemEventType.DELETED)
            events.clear()
            env.mkdirs()
            await(env, FileSystemEventType.CREATED)
            await(env.resolve("pyvenv.cfg").apply { writeText("version = 3.13") })
            assertFalse(events.any { it.path == dependency.path })
        }

    @Test
    fun sourceTreeBecomesAnEnvironmentOnlyWhileMarked() {
        val folder = root.resolve("venv")
        val src = folder.resolve("src").apply { mkdirs() }
        watching {
            await(src.resolve("first.py").apply { writeText("ordinary source") })
            val marker = folder.resolve("pyvenv.cfg").apply { writeText("home = /usr") }
            await(marker)
            val ignored = src.resolve("ignored.py").apply { writeText("ignored") }
            await(root.resolve("sibling.kt").apply { writeText("still watched") })
            assertTrue(marker.delete())
            await(marker, FileSystemEventType.DELETED)
            await(src.resolve("last.py").apply { writeText("ordinary source") })
            assertFalse(events.any { it.path == ignored.path })
        }
    }

    @Test
    fun explicitlySelectedEnvironmentIsAProjectRoot() {
        val env = root.resolve(".venv")
        val sources = env.resolve("lib/site-packages").apply { mkdirs() }
        env.resolve("pyvenv.cfg").writeText("home = /usr")
        watching(env) {
            await(sources.resolve("open.py").apply { writeText("source") })
        }
    }

    private fun watching(
        directory: File = root,
        check: suspend () -> Unit,
    ) = runBlocking {
        // Acknowledging the emission establishes registration before each disk mutation.
        val openFiles =
            flow {
                for ((files, ready) in changes) {
                    emit(files)
                    ready.complete(Unit)
                }
            }
        val job =
            launch(Dispatchers.IO) {
                JvmFileSystem().watchProject(directory.path, openFiles).collect { events.add(it) }
            }
        try {
            tabs()
            check()
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun tabs(vararg files: File) {
        withTimeout(10_000) {
            val ready = CompletableDeferred<Unit>()
            changes.send(files.map { it.path }.toSet() to ready)
            ready.await()
        }
    }

    private suspend fun await(
        file: File,
        type: FileSystemEventType? = null,
    ) {
        withTimeout(10_000) {
            while (events.none { it.path == file.path && (type == null || type == it.type) }) {
                delay(25)
            }
        }
    }
}
