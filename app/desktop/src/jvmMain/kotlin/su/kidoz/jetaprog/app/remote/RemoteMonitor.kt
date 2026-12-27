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
import kotlinx.serialization.Serializable

@Serializable
internal data class FileStatus(
    val path: String,
    val version: String? = null,
)

@Immutable
internal data class MonitorState(
    val enabled: Boolean = true,
    val checking: Boolean = false,
    val checkedAt: Long? = null,
    val failed: Boolean = false,
    val folderChanged: Boolean = false,
    val status: FileStatus? = null,
)

internal val ExplorerState.canMonitor get() =
    resolved != null && page != null && busy == null && management == null && git == null && !reviewing &&
        history == null && edit?.discarding != true && comparison == null && (search == null || preview != null)

internal val ExplorerState.fileChanged get() =
    preview != null && monitor.status?.path == preview.path &&
        monitor.status.version != (edit?.latest ?: preview).version

internal sealed interface MonitorIntent : ExplorerIntent {
    data class Enable(
        val enabled: Boolean,
    ) : MonitorIntent

    data object Check : MonitorIntent

    data object Tick : MonitorIntent

    data object Compare : MonitorIntent

    data object Load : MonitorIntent
}

/** Background checks never replace the foreground request, draft, selection or scroll state. */
internal class RemoteMonitor(
    private val state: MutableStateFlow<RemoteState>,
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    private var worker: Job? = null

    fun transition(
        previous: ExplorerState?,
        next: ExplorerState?,
    ): ExplorerState? {
        val switched =
            previous?.preview?.path != next?.preview?.path ||
                previous?.folder != next?.folder || previous?.offset != next?.offset
        if (switched || next?.canMonitor != true || (previous?.monitor?.enabled != next.monitor.enabled)) {
            worker?.cancel()
            worker = null
        }
        if (next == null) return null
        val monitor =
            when {
                switched -> MonitorState(enabled = next.monitor.enabled)
                worker == null && next.monitor.checking -> next.monitor.copy(checking = false)
                else -> next.monitor
            }
        return next.copy(monitor = monitor)
    }

    private suspend fun inspect(
        before: ExplorerState,
        target: SshEndpoint,
    ): MonitorState {
        val resolved = checkNotNull(before.resolved)
        val file = before.preview
        val status = file?.let { copies.status(target, resolved, it.path) }
        val changed =
            if (file == null) {
                val query = FolderQuery(before.folder, before.offset, FOLDER_PAGE_SIZE)
                val snapshot = copies.browse(target, query, resolved)
                snapshot.page != before.page || snapshot.skipped != before.skipped
            } else {
                false
            }
        return MonitorState(
            enabled = before.monitor.enabled,
            status = status,
            folderChanged = changed,
            checkedAt = System.currentTimeMillis(),
        )
    }

    private fun checkNow(
        before: ExplorerState,
        target: SshEndpoint,
    ) {
        if (before.monitor.checking) return
        val watch = before.monitor
        state.update { it.copy(explorer = before.copy(monitor = watch.copy(checking = true))) }
        worker =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val result =
                    try {
                        inspect(before, target)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        watch.copy(checking = false, failed = true)
                    }
                ensureActive()
                state.update { current ->
                    val explorer = current.explorer ?: return@update current
                    if (!explorer.monitor.checking || current.target != target) return@update current
                    val updated = explorer.copy(monitor = result)
                    if (updated.fileChanged || result.folderChanged) {
                        current.copy(explorer = updated.copy(gitSnapshot = null), plan = null, excluded = emptySet())
                    } else {
                        current.copy(explorer = updated)
                    }
                }
            }
    }

    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val comparison = before.comparison
        if (comparison != null) {
            if (intent == ExplorerIntent.Back) publish(before.copy(comparison = null))
            if (intent == MonitorIntent.Load) {
                request(before, "Loading comparison base…") {
                    val edit = before.edit
                    val draft = if (edit?.text == before.preview?.text) comparison.text else edit?.text
                    before.refreshed(comparison).copy(comparison = null, edit = draft?.let { RemoteEdit(it) })
                }
            }
            return
        }
        if (!before.canMonitor) return
        val watch = before.monitor
        when (intent) {
            is MonitorIntent.Enable -> {
                publish(before.copy(monitor = watch.copy(enabled = intent.enabled, failed = false)))
            }

            MonitorIntent.Tick -> {
                if (watch.enabled && !watch.failed) checkNow(before, target)
            }

            MonitorIntent.Check -> {
                checkNow(before, target)
            }

            MonitorIntent.Compare -> {
                val file = before.preview ?: return
                if (!before.fileChanged || watch.status?.version == null) return
                request(before, "Reading current remote file…") {
                    val latest = copies.preview(target, checkNotNull(before.resolved), file.path)
                    before.copy(
                        comparison = latest,
                        monitor = watch.copy(status = FileStatus(latest.path, latest.version), failed = false),
                        error = null,
                        message = null,
                    )
                }
            }

            else -> {
                return
            }
        }
    }
}
