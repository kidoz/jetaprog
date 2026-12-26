package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

internal enum class QueuePhase { SELECT, REVIEW, RUNNING, STOPPING, FINISHED }

internal enum class TransferStatus(
    val label: String,
) {
    WAITING("Waiting"),
    ACTIVE("In progress"),
    DONE("Complete"),
    FAILED("Failed"),
    INTERRUPTED("Interrupted"),
    CANCELLED("Cancelled"),
}

@Immutable
internal data class QueueEntry(
    val change: RemoteChange,
    val status: TransferStatus = TransferStatus.WAITING,
    val error: String? = null,
) {
    val upload get() = change.direction == SyncDirection.PUSH
    val retryable get() =
        status == TransferStatus.FAILED || status == TransferStatus.INTERRUPTED ||
            status == TransferStatus.CANCELLED
}

@Immutable
internal data class QueueState(
    val entries: List<QueueEntry>,
    val selected: Set<String> = emptySet(),
    val phase: QueuePhase = QueuePhase.SELECT,
    val problem: String? = null,
) {
    val active get() = phase == QueuePhase.RUNNING || phase == QueuePhase.STOPPING
    val chosen get() = entries.filter { it.change.path in selected }
}

internal sealed interface QueueIntent : RemoteIntent {
    data object Open : QueueIntent

    data class Pick(
        val path: String,
        val include: Boolean,
    ) : QueueIntent

    data class Group(
        val direction: SyncDirection,
        val include: Boolean,
    ) : QueueIntent

    data object Review : QueueIntent

    data object Start : QueueIntent

    data object Cancel : QueueIntent

    data class Retry(
        val path: String,
    ) : QueueIntent

    data object Resume : QueueIntent

    data object Back : QueueIntent
}

/** One dialog runs one immutable selection. The original hashes stay pinned through all retries. */
internal class RemoteQueue(
    private val state: MutableStateFlow<RemoteState>,
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val dirty: (File) -> Boolean,
    private val reload: (File, List<File>) -> Unit,
    private val refresh: () -> Unit,
) {
    private var worker: Job? = null

    private fun publish(queue: QueueState?) {
        state.update { it.copy(queue = queue) }
    }

    fun dispatch(intent: QueueIntent) {
        val before = state.value
        val plan = before.plan ?: return
        val queue = before.queue
        if (queue == null) {
            if (intent != QueueIntent.Open || before.review != null || before.pending != null ||
                before.recovery != null
            ) {
                return
            }
            val entries = plan.changes.filterNot { it.needsResolution }.map { QueueEntry(it) }
            if (entries.isNotEmpty()) publish(QueueState(entries))
            return
        }
        if (queue.active) {
            if (intent == QueueIntent.Cancel && queue.phase == QueuePhase.RUNNING) {
                publish(queue.copy(phase = QueuePhase.STOPPING))
                worker?.cancel()
            }
            return
        }
        when (intent) {
            QueueIntent.Back -> {
                when (queue.phase) {
                    QueuePhase.REVIEW -> {
                        publish(queue.copy(phase = QueuePhase.SELECT))
                    }

                    QueuePhase.FINISHED -> {
                        state.update { it.copy(queue = null, plan = null) }
                        refresh()
                    }

                    else -> {
                        publish(null)
                    }
                }
            }

            is QueueIntent.Pick -> {
                if (queue.phase != QueuePhase.SELECT || queue.entries.none { it.change.path == intent.path }) return
                val paths = if (intent.include) queue.selected + intent.path else queue.selected - intent.path
                publish(queue.copy(selected = paths, problem = null))
            }

            is QueueIntent.Group -> {
                if (queue.phase != QueuePhase.SELECT) return
                val group =
                    queue.entries
                        .filter { it.change.direction == intent.direction }
                        .map { it.change.path }
                        .toSet()
                val paths = if (intent.include) queue.selected + group else queue.selected - group
                publish(queue.copy(selected = paths, problem = null))
            }

            QueueIntent.Review -> {
                if (queue.phase != QueuePhase.SELECT || queue.selected.isEmpty()) return
                val problem = plan.queueProblem(queue.chosen)
                if (problem == null) {
                    publish(queue.copy(phase = QueuePhase.REVIEW))
                } else {
                    publish(queue.copy(problem = problem))
                }
            }

            QueueIntent.Start -> {
                if (queue.phase == QueuePhase.REVIEW) run(plan, queue.copy(entries = queue.chosen))
            }

            is QueueIntent.Retry -> {
                if (queue.phase != QueuePhase.FINISHED) return
                val item = queue.entries.singleOrNull { it.change.path == intent.path && it.retryable } ?: return
                val pending = queue.replace(item.copy(status = TransferStatus.WAITING, error = null))
                run(plan, pending, retry = item.status != TransferStatus.CANCELLED)
            }

            QueueIntent.Resume -> {
                if (queue.phase != QueuePhase.FINISHED) return
                val remaining =
                    queue.entries.map {
                        if (it.status == TransferStatus.CANCELLED) it.copy(status = TransferStatus.WAITING) else it
                    }
                if (remaining.any { it.status == TransferStatus.WAITING }) run(plan, queue.copy(entries = remaining))
            }

            QueueIntent.Open, QueueIntent.Cancel -> {
                return
            }
        }
    }

    private fun QueueState.replace(entry: QueueEntry) =
        copy(entries = entries.map { if (it.change.path == entry.change.path) entry else it })

    private fun run(
        plan: RemotePlan,
        batch: QueueState,
        retry: Boolean = false,
    ) {
        publish(batch.copy(phase = QueuePhase.RUNNING))
        worker =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    for (item in batch.entries) {
                        if (item.status != TransferStatus.WAITING) continue
                        ensureActive()
                        mark(item.copy(status = TransferStatus.ACTIVE))
                        val result =
                            try {
                                val files = copies.transfer(plan, item.change, retry, dirty).filterNot(dirty)
                                if (files.isNotEmpty()) reload(plan.directory, files)
                                item.copy(status = TransferStatus.DONE)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                val message =
                                    (failure as? IllegalStateException)?.message
                                        ?: "Transfer failed. Check permissions."
                                item.copy(status = TransferStatus.FAILED, error = message)
                            }
                        mark(result)
                    }
                } finally {
                    state.update { current ->
                        val queue = checkNotNull(current.queue)
                        val entries =
                            queue.entries.map {
                                when (it.status) {
                                    TransferStatus.WAITING -> it.copy(status = TransferStatus.CANCELLED)
                                    TransferStatus.ACTIVE -> it.copy(status = TransferStatus.INTERRUPTED)
                                    else -> it
                                }
                            }
                        current.copy(queue = queue.copy(entries = entries, phase = QueuePhase.FINISHED))
                    }
                }
            }
    }

    private fun mark(entry: QueueEntry) {
        state.update { it.copy(queue = checkNotNull(it.queue).replace(entry)) }
    }
}

/** Reserve growth without relying on another transfer succeeding or freeing space first. */
private fun RemotePlan.queueProblem(entries: List<QueueEntry>): String? {
    var localCount = localSizes.size
    var remoteCount = remoteSizes.size
    var localTotal = localBytes
    var remoteTotal = remoteSizes.values.sum()
    for (item in entries) {
        val path = item.change.path
        val here = localSizes[path] ?: 0
        val there = remoteSizes[path] ?: 0
        if (item.upload) {
            if (item.change.remote == null) remoteCount++
            remoteTotal += (here - there).coerceAtLeast(0)
        } else {
            if (item.change.local == null) localCount++
            localTotal += (there - here).coerceAtLeast(0)
        }
    }
    return when {
        maxOf(localCount, remoteCount) > MAX_FILES -> "Select fewer files. Each side supports up to 1,500 files."
        maxOf(localTotal, remoteTotal) > MAX_TOTAL_BYTES -> "Select fewer files to stay within 12 MiB on each side."
        else -> null
    }
}
