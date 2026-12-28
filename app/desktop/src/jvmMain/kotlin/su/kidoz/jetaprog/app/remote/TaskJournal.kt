package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files

private const val HISTORY_LIMIT = 100
internal const val TEMPLATE_LIMIT = 32
internal const val TASK_TEXT_LIMIT = 16384

@Serializable
internal data class TaskRecord(
    val target: SshEndpoint,
    val resolved: String,
    val agent: String,
    val task: WorktreeTask,
    val savedText: String? = null,
    @Transient val sessionText: String? = null,
) {
    val retryText get() = savedText ?: sessionText.orEmpty()
    val retryable get() = task.phase == TaskPhase.FAILED || task.phase == TaskPhase.CANCELLED
}

@Immutable
@Serializable
internal data class TaskArchive(
    val records: List<TaskRecord> = emptyList(),
    val templates: Map<String, String> = emptyMap(),
    val integrations: List<IntegrationPlan> = emptyList(),
    @Transient val error: String? = null,
) {
    fun recover(): TaskArchive {
        val recovered =
            records.map { record ->
                val task = record.task
                if (task.active) {
                    record.copy(
                        task =
                            task.copy(
                                phase = TaskPhase.FAILED,
                                reason = "Interrupted before shutdown. Check the host before retrying.",
                            ),
                    )
                } else {
                    record
                }
            }
        check(integrations.distinctBy { it.id }.size == integrations.size)
        integrations.forEach { it.validate() }
        return copy(records = recovered.take(HISTORY_LIMIT), integrations = integrations.take(PLAN_LIMIT))
    }
}

internal fun WorktreeTask.duration(now: Long = System.currentTimeMillis()): String {
    val start = startedAt ?: return if (active) "Waiting" else "No execution"
    val end = finishedAt ?: if (active) now else return "Duration unknown"
    val seconds = (end - start).coerceAtLeast(0) / 1000
    return when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds / 3600}h ${seconds / 60 % 60}m"
    }
}

/** Shared by the desktop windows. Only explicit templates and opted-in task text reach the private file. */
internal class TaskJournal(
    private val file: File =
        File(JvmSettingsStorage().getPath(SettingsScope.IDE))
            .resolveSibling("ssh-tasks/history.json"),
) {
    private val json = Json { encodeDefaults = true }
    private val files = JvmFileSystem(privateStorage = true)
    private val lock = Mutex()
    private var loaded = false
    private var expected: String? = null
    private val mutable = MutableStateFlow(TaskArchive())
    val state = mutable.asStateFlow()

    suspend fun load() {
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (loaded) return@withLock
                try {
                    check(!Files.isSymbolicLink(file.toPath()))
                    val source = if (file.exists()) file.readText() else null
                    val data = source?.let { json.decodeFromString<TaskArchive>(it) } ?: TaskArchive()
                    check(data.records.distinctBy { it.task.id }.size == data.records.size)
                    expected = source
                    mutable.value = data.recover()
                    loaded = true
                } catch (_: Exception) {
                    mutable.update { it.copy(error = "Task history unavailable. The original file was left intact.") }
                }
            }
        }
    }

    private fun change(
        scope: CoroutineScope,
        edit: (TaskArchive) -> TaskArchive,
    ): Job {
        mutable.update(edit)
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + Dispatchers.IO) {
                lock.withLock {
                    if (!loaded) return@withLock
                    try {
                        check(!Files.isSymbolicLink(file.toPath()))
                        val next = json.encodeToString(mutable.value)
                        if (next != expected) {
                            if (expected == null) {
                                check(!file.exists())
                                files.writeText(file.path, next).getOrThrow()
                            } else {
                                check(files.writeReviewedText(file.path, next, expected) { true }.getOrThrow())
                            }
                            expected = next
                        }
                        mutable.update { it.copy(error = null) }
                    } catch (_: Exception) {
                        mutable.update {
                            it.copy(error = "Task history could not be saved. Check the local settings folder.")
                        }
                    }
                }
            }
        }
    }

    /** Reject a stale window's edit, including an attempt to resurrect a deleted plan. */
    fun integration(
        scope: CoroutineScope,
        previous: IntegrationPlan?,
        next: IntegrationPlan?,
    ): Job {
        val id = next?.id ?: checkNotNull(previous).id
        return change(scope) { archive ->
            val rows = archive.integrations
            if (rows.singleOrNull { it.id == id } !== previous) return@change archive
            val updated = listOfNotNull(next) + rows.filterNot { it.id == id }
            var idle = 0
            archive.copy(integrations = updated.filter { it.active || ++idle <= PLAN_LIMIT })
        }
    }

    fun record(
        scope: CoroutineScope,
        entry: TaskRecord,
    ) {
        change(scope) { archive ->
            val rows =
                (archive.records.filterNot { it.task.id == entry.task.id } + entry)
                    .sortedByDescending { it.task.queuedAt }
            var completed = 0
            archive.copy(records = rows.filter { it.task.active || ++completed <= HISTORY_LIMIT })
        }
    }

    fun remove(
        scope: CoroutineScope,
        id: String,
    ) {
        change(scope) { archive ->
            archive.copy(records = archive.records.filterNot { it.task.id == id && !it.task.active })
        }
    }

    fun template(
        scope: CoroutineScope,
        name: String,
        text: String?,
    ) {
        val key = name.trim()
        if (key.isEmpty() || key.length > 64 || key.any(Char::isISOControl)) return
        change(scope) { archive ->
            val templates = archive.templates
            when {
                text == null -> archive.copy(templates = templates - key)

                text.isBlank() || text.length > TASK_TEXT_LIMIT || templates.size >= TEMPLATE_LIMIT ||
                    templates.keys.any { it.equals(key, ignoreCase = true) } -> archive

                else -> archive.copy(templates = templates + (key to text))
            }
        }
    }
}

internal class TaskReporter(
    private val journal: TaskJournal,
    private val notifications: NotificationCenter,
) {
    fun report(
        scope: CoroutineScope,
        assignment: TaskAssignment,
        task: WorktreeTask,
    ) {
        val target = assignment.copy
        val text = assignment.prompt.takeIf { it.length <= TASK_TEXT_LIMIT }
        journal.record(
            scope,
            TaskRecord(
                target.target,
                target.resolved,
                assignment.adapter,
                task,
                savedText = text.takeIf { assignment.keepText },
                sessionText = text.takeIf { task.phase == TaskPhase.FAILED || task.phase == TaskPhase.CANCELLED },
            ),
        )
        if (task.active) return
        val title = "Worktree task ${task.phase.label.lowercase()}"
        val detail = "${task.branch} · ${task.duration()} · ${target.target.label}"
        when (task.phase) {
            TaskPhase.COMPLETED -> notifications.success(title, detail)
            TaskPhase.FAILED -> notifications.warning(title, detail)
            else -> notifications.info(title, detail)
        }
    }
}

@Immutable
internal data class TaskFilters(
    val project: String = "",
    val agent: String = "",
    val phase: TaskPhase? = null,
) {
    fun matches(record: TaskRecord): Boolean =
        record.target.label.contains(project.trim(), ignoreCase = true) &&
            record.agent.contains(agent.trim(), ignoreCase = true) &&
            (phase == null || phase == record.task.phase)
}

internal sealed interface JournalIntent : DashboardIntent {
    data class History(
        val filters: TaskFilters?,
    ) : JournalIntent

    data class Remove(
        val id: String,
    ) : JournalIntent

    data class Template(
        val name: String,
        val text: String?,
    ) : JournalIntent

    data class Restore(
        val id: String,
        val retryWith: RemoteChatState? = null,
    ) : JournalIntent
}
