package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class RemoteEditBackup(
    val path: String,
    val resolved: String,
    val original: String,
    val text: String,
    val created: Long,
    val saving: Boolean,
)

@Immutable
internal data class RemoteEdit(
    val text: String,
    val latest: RemoteText? = null,
    val discarding: Boolean = false,
)

internal sealed interface RemoteEditIntent : ExplorerIntent {
    data object Start : RemoteEditIntent

    data class Type(
        val text: String,
    ) : RemoteEditIntent

    data object Review : RemoteEditIntent

    data object AcceptLatest : RemoteEditIntent

    data object Save : RemoteEditIntent

    data object Keep : RemoteEditIntent

    data object History : RemoteEditIntent

    data class Restore(
        val entry: RemoteEditBackup,
        val original: Boolean,
    ) : RemoteEditIntent

    data object Discard : RemoteEditIntent
}

/** Edits always start from the complete preview payload, never the displayed excerpt. */
internal class RemoteEditor(
    private val refresh: suspend (SshEndpoint, Boolean) -> Unit,
    private val copies: RemoteCopies,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    private suspend fun ExplorerState.refreshed(file: RemoteText): ExplorerState =
        withContext(Dispatchers.Default) {
            val size = file.text.encodeToByteArray().size
            val entries =
                page?.entries?.map {
                    if (relative(it.name) == file.path) it.copy(bytes = size, version = file.version) else it
                }
            copy(
                preview = file,
                previews = previews + (file.path to file.hash),
                page = if (entries == null) page else page.copy(entries = entries),
                selected = if (file.path in selected) selected + (file.path to size) else selected,
                edit = null,
                error = null,
                message = null,
            )
        }

    private fun review(
        before: ExplorerState,
        target: SshEndpoint,
        original: RemoteText,
        edit: RemoteEdit,
    ) {
        request(before, "Checking remote file…") {
            val latest = copies.preview(target, checkNotNull(before.resolved), original.path)
            if (latest.text == edit.text) {
                before.refreshed(latest).copy(message = "Remote file already matches your edits.")
            } else {
                before.copy(edit = edit.copy(latest = latest), error = null, message = null)
            }
        }
    }

    private fun persist(
        before: ExplorerState,
        target: SshEndpoint,
        original: RemoteText,
        edit: RemoteEdit,
        saving: Boolean,
    ) {
        val resolved = checkNotNull(before.resolved)
        val activity = if (saving) "Saving over SSH…" else "Keeping draft locally…"
        // Never allow an interrupted save to retry without a fresh comparison.
        val editing = before.copy(edit = edit.copy(latest = null))
        request(editing, activity) {
            try {
                if (saving) {
                    val file = copies.saveRemote(target, resolved, original, edit.text)
                    before.refreshed(file).copy(message = "Saved and verified over SSH.")
                } else {
                    copies.backUpEdit(target, resolved, original, edit.text, saving = false)
                    before.copy(edit = null, error = null, message = "Draft kept in Edit history.")
                }
            } finally {
                refresh(target, saving)
            }
        }
    }

    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val file = before.preview ?: return
        val edit = before.edit
        val clean = before.copy(error = null, message = null)
        if (intent == ExplorerIntent.Back) {
            val next =
                when {
                    edit == null -> null
                    edit.latest != null -> edit.copy(latest = null)
                    edit.text == file.text -> null
                    else -> edit.copy(discarding = !edit.discarding)
                }
            publish(clean.copy(edit = next, history = null))
            return
        }
        if (before.history != null) {
            if (intent is RemoteEditIntent.Restore && intent.entry in before.history) {
                val text = if (intent.original) intent.entry.original else intent.entry.text
                publish(clean.copy(edit = RemoteEdit(text), history = null))
            }
            return
        }
        if (edit == null) {
            when (intent) {
                RemoteEditIntent.Start -> {
                    publish(clean.copy(edit = RemoteEdit(file.text)))
                }

                RemoteEditIntent.History -> {
                    request(clean, "Reading local history…") {
                        val entries = copies.editHistory(target, checkNotNull(before.resolved), file.path)
                        clean.copy(history = entries)
                    }
                }

                else -> {
                    return
                }
            }
            return
        }
        when {
            edit.discarding -> {
                if (intent == RemoteEditIntent.Discard) publish(clean.copy(edit = null))
            }

            edit.latest != null -> {
                val latest = edit.latest
                if (latest.text != file.text && intent == RemoteEditIntent.AcceptLatest) {
                    request(clean, "Updating comparison…") {
                        clean.refreshed(latest).copy(edit = edit.copy(latest = null))
                    }
                } else if (latest.text == file.text && intent == RemoteEditIntent.Save) {
                    persist(clean, target, latest, edit, saving = true)
                }
            }

            intent is RemoteEditIntent.Type -> {
                publish(clean.copy(edit = edit.copy(text = intent.text)))
            }

            edit.text == file.text || edit.text.remoteTextProblem() != null -> {
                return
            }

            intent == RemoteEditIntent.Review -> {
                review(clean, target, file, edit)
            }

            intent == RemoteEditIntent.Keep -> {
                persist(clean, target, file, edit, saving = false)
            }
        }
    }
}
