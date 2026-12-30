package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.navigation.DefaultNavigationService
import su.kidoz.jetaprog.app.navigation.ProjectSearchIndex
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.MentionMatch
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.timelineEntries
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.measureTime

/** Time the actual palette lookup independently of debounce, network and rendering. */
class AgentWorkspaceBenchmark {
    @Test
    fun paletteAndTimeline() =
        runBlocking {
            val root = createTempDirectory("agent-scale").toFile().canonicalFile
            try {
                val init = JvmProcessExecutor().execute(listOf("git", "init", "-q"), workingDirectory = root.path)
                check(init.getOrThrow().isSuccess)
                repeat(100) { module ->
                    val dir = root.resolve("module$module").apply { mkdir() }
                    repeat(200) { n -> dir.resolve("Item${module}_$n.kt").writeText("package example") }
                }
                val queries = List(20) { n -> "Item${(n * 29) % 100}_${n + 100}.kt" }
                println("SCALE files=20000 queries=20")
                search(root, queries, false)
                search(root, queries, true)
                val turns =
                    List(5000) { i ->
                        Turn.Agent("t$i", "now", listOf(Block.Text("answer", "Message $i")))
                    }
                val times =
                    List(21) {
                        measureTime {
                            val entries = timelineEntries(turns)
                            assertEquals(5000, entries.size)
                            assertEquals("Message 4999", entries.last().title)
                        }.inWholeMicroseconds
                    }
                report("timeline5000", times)
            } finally {
                root.deleteRecursively()
            }
        }

    private suspend fun search(
        root: File,
        queries: List<String>,
        reuse: Boolean,
    ) {
        val reads = AtomicInteger()
        val disk = JvmFileSystem()
        val fs =
            object : FileSystem by disk {
                override suspend fun listDirectory(path: String): Result<List<FileEntry>> {
                    reads.incrementAndGet()
                    return disk.listDirectory(path)
                }
            }
        val index = ProjectSearchIndex(fs, root.path)
        val service =
            if (reuse) {
                DefaultNavigationService(null, fs, workspacePath = root.path, projectFiles = index::files)
            } else {
                DefaultNavigationService(null, fs, workspacePath = root.path)
            }
        val vm =
            AgentSessionViewModel(root.path, fs, mentionSearch = { query ->
                service.searchFiles(query, SearchScope.PROJECT, 8).map {
                    MentionMatch(it.target.name, it.target.filePath)
                }
            })
        try {
            vm.savedLayout()
            val times =
                (listOf("Item99_199.kt") + queries).map { query ->
                    measureTime {
                        val match = vm.paletteFiles(query).matches.single()
                        assertEquals(query, match.label)
                        check(File(match.path).isFile)
                    }.inWholeMicroseconds
                }
            report(if (reuse) "watched" else "rebuild", times)
            println("SCALE reuse=$reuse directoryLists=${reads.get()}")
            if (reuse) {
                val before = reads.get()
                val scoped =
                    (listOf("Item99_199.kt") + queries).map { name ->
                        val folder = name.substringAfter("Item").substringBefore('_')
                        val query = "module$folder/$name"
                        index.clear()
                        measureTime {
                            val result = vm.paletteFiles(query)
                            assertEquals(query, result.matches.single().path)
                        }.inWholeMicroseconds
                    }
                report("scoped", scoped)
                assertEquals(queries.size + 1, reads.get() - before)
                println("SCALE scopedDirectoryLists=${reads.get() - before}")
                val new = root.resolve("module99/AddedFile.kt")
                new.writeText("package example")
                index.onEvent(FileSystemEvent(FileSystemEventType.CREATED, new.path, false))
                val created = vm.paletteFiles(new.name)
                assertEquals(new.path, created.matches.single().path)
                check(new.delete())
                index.onEvent(FileSystemEvent(FileSystemEventType.DELETED, new.path, false))
                check(vm.paletteFiles(new.name).matches.isEmpty())
                println("SCALE create=true delete=true")
            }
        } finally {
            vm.shutdown()
        }
    }

    private fun report(
        label: String,
        timings: List<Long>,
    ) {
        val warm = timings.drop(1).sorted()
        println("SCALE $label firstUs=${timings.first()} p50Us=${warm[9]} p95Us=${warm[18]} maxUs=${warm.last()}")
    }
}
