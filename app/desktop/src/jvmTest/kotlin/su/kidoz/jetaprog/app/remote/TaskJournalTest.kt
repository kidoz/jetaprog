package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TaskJournalTest {
    private val endpoint = SshEndpoint("dev@studio", "/srv/cart")
    private val task = WorktreeTask("agent/cart", "a".repeat(40), queuedAt = 1000)
    private val record = TaskRecord(endpoint, endpoint.folder, "codex-acp", task)

    private fun withStore(block: suspend (File) -> Unit) {
        val root = createTempDirectory("task-journal").toFile()
        try {
            runBlocking { withTimeout(30000) { block(root.resolve("private/history.json")) } }
        } finally {
            root.deleteRecursively()
        }
    }

    private suspend fun restored(file: File): TaskArchive = TaskJournal(file).apply { load() }.state.value

    @Test
    fun restartKeepsOptedInTextAndTemplatesButNeverReplaysUnfinishedTasks() =
        withStore { file ->
            val journal = TaskJournal(file)
            journal.load()
            val active = task.copy(id = "running", phase = TaskPhase.RUNNING, startedAt = 2000)
            coroutineScope {
                journal.record(this, record.copy(savedText = "saved explicitly"))
                journal.record(this, record.copy(task = active, sessionText = "session only"))
                journal.template(this, "  Unit tests  ", "Add tests")
                journal.template(this, "unit tests", "Do not replace")
            }
            assertNull(journal.state.value.error)
            assertFalse(file.readText().contains("session only"))
            if (file
                    .toPath()
                    .fileSystem
                    .supportedFileAttributeViews()
                    .contains("posix")
            ) {
                val mode = Files.getPosixFilePermissions(file.toPath())
                assertFalse(PosixFilePermission.OTHERS_READ in mode || PosixFilePermission.GROUP_READ in mode)
            }
            val archive = restored(file)
            assertEquals(2, archive.records.size)
            assertTrue(archive.records.all { it.task.phase == TaskPhase.FAILED && it.retryable })
            assertEquals(
                "Duration unknown",
                archive.records
                    .single { it.task.id == "running" }
                    .task
                    .duration(),
            )
            assertEquals("saved explicitly", archive.records.single { it.task.id == task.id }.retryText)
            assertEquals(mapOf("Unit tests" to "Add tests"), archive.templates)
            val reopened = TaskJournal(file)
            reopened.load()
            coroutineScope {
                reopened.remove(this, task.id)
                reopened.template(this, "Unit tests", null)
            }
            assertEquals(
                "running",
                restored(file)
                    .records
                    .single()
                    .task.id,
            )
            assertTrue(restored(file).templates.isEmpty())
            assertFalse(file.readText().contains("saved explicitly"))
        }

    @Test
    fun updatesOneRunInPlaceAndUsesExecutionTimeWithoutQueueWait() =
        withStore { file ->
            val journal = TaskJournal(file)
            journal.load()
            val running = task.copy(phase = TaskPhase.RUNNING, startedAt = 32000)
            val done = running.copy(phase = TaskPhase.COMPLETED, finishedAt = 105000)
            assertEquals("Waiting", task.duration())
            assertEquals("3s", running.duration(35000))
            assertEquals("1m 13s", done.duration(9999999))
            coroutineScope {
                journal.record(this, record)
                journal.record(this, record.copy(task = running))
                journal.remove(this, task.id)
                assertEquals(1, journal.state.value.records.size)
                journal.record(this, record.copy(task = done))
            }
            assertEquals(done, restored(file).records.single().task)
            assertTrue(TaskFilters("CART", "CODEX", TaskPhase.COMPLETED).matches(record.copy(task = done)))
            assertFalse(TaskFilters("shop").matches(record))
            assertFalse(TaskFilters(agent = "claude").matches(record))
            assertFalse(TaskFilters(phase = TaskPhase.FAILED).matches(record))
        }

    @Test
    fun limitsRetainActiveRunsAndProtectExistingTemplates() =
        withStore { file ->
            val past =
                (100 downTo 1).map { index ->
                    val done = task.copy(id = "task-$index", queuedAt = index.toLong(), phase = TaskPhase.COMPLETED)
                    record.copy(task = done)
                }
            val templates = (1..TEMPLATE_LIMIT).associate { "Template $it" to "Check $it" }
            file.parentFile.mkdirs()
            file.writeText(Json.encodeToString(TaskArchive(past, templates)))
            val journal = TaskJournal(file)
            journal.load()
            coroutineScope {
                journal.record(this, record.copy(task = task.copy(queuedAt = 0)))
                journal.record(this, record.copy(task = task.copy(id = "latest", phase = TaskPhase.COMPLETED)))
                journal.template(this, "Overflow", "Ignored")
                journal.template(this, "Template 1", null)
                journal.template(this, "Long", "x".repeat(TASK_TEXT_LIMIT + 1))
            }
            val records = journal.state.value.records
            assertEquals(101, records.size)
            assertTrue(records.last().task.active)
            assertTrue(records.none { it.task.id == "task-1" })
            val archive = restored(file)
            assertEquals(100, archive.records.size)
            assertEquals(
                "latest",
                archive.records
                    .first()
                    .task.id,
            )
            assertEquals(templates - "Template 1", archive.templates)
        }

    @Test
    fun corruptOrExternallyChangedHistoryIsNeverOverwritten() =
        withStore { file ->
            file.parentFile.mkdirs()
            file.writeText("broken")
            val journal = TaskJournal(file)
            journal.load()
            coroutineScope { journal.record(this, record) }
            assertNotNull(journal.state.value.error)
            assertEquals("broken", file.readText())
            file.writeText("{}")
            val next = TaskJournal(file)
            next.load()
            file.writeText("external change")
            coroutineScope { next.template(this, "Plan", "check") }
            assertNotNull(next.state.value.error)
            assertEquals("external change", file.readText())
        }

    @Test
    fun successAndFailureAreAnnouncedOnceAndPromptTextIsPrivateByDefault() =
        withStore { file ->
            val journal = TaskJournal(file)
            journal.load()
            val center = NotificationCenter()
            val reporter = TaskReporter(journal, center)
            coroutineScope {
                ChatFixture(this).use { fixture ->
                    val chat = fixture.model()
                    val copy = SavedWorkspace(fixture.host, "local", true)
                    val row =
                        WorktreeEntry(
                            fixture.remote.path,
                            task.base,
                            "refs/heads/topic",
                            false,
                            false,
                            false,
                            true,
                            0,
                            false,
                            "",
                        )
                    try {
                        chat.until { it.status == ChatStatus.OFFLINE }
                        chat.dispatch(ChatIntent.Adapter(fixture.adapter.path))
                        val offline = chat.until { it.adapter == fixture.adapter.path }
                        val failed = offline.assignment(copy, row, "private instruction")
                        withContext(Dispatchers.Main) {
                            assertNull(launchWorktreeTasks(listOf(failed), { chat }, reporter) { false })
                        }
                        val failure =
                            journal.state
                                .first { it.records.firstOrNull()?.retryable == true }
                                .records
                                .single()
                        assertEquals(failed.prompt, failure.retryText)
                        val retry = chat.state.value.assignment(copy, row, failure.retryText)
                        withContext(Dispatchers.Main) {
                            assertNull(launchWorktreeTasks(listOf(retry), { chat }, reporter) { true })
                        }
                        center.notifications.first { it.size == 2 }
                        assertEquals(1, fixture.events.count { it == "prompt private instruction" })
                    } finally {
                        chat.shutdown()
                    }
                }
            }
            val notifications = center.notifications.value
            assertEquals(
                listOf(NotificationSeverity.WARNING, NotificationSeverity.SUCCESS),
                notifications.map { it.severity },
            )
            assertTrue(notifications.none { it.message.orEmpty().contains("private instruction") })
            assertFalse(file.readText().contains("private instruction"))
            val result = restored(file)
            assertEquals(2, result.records.size)
            assertEquals(1, result.records.count { it.task.phase == TaskPhase.COMPLETED })
            assertTrue(result.records.all { it.retryText.isEmpty() })
        }
}
