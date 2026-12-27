package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.ui.panels.ConflictBlock
import su.kidoz.jetaprog.app.ui.panels.firstConflict
import su.kidoz.jetaprog.vcs.containsConflictMarkers

internal val GitAction.isConflict get() = this == GitAction.CONFLICT || this == GitAction.RESOLVE

private val leftoverMarker = Regex("""(?m)^(?:<{7,}|>{7,}|\|{7,}|={7,})(?:[ \t].*)?\r?$""")

internal fun String.resolutionProblem(): String? {
    mergeProblem()?.let { return it }
    if (containsConflictMarkers(this) || leftoverMarker.containsMatchIn(this)) {
        return "Remove all conflict markers before staging."
    }
    return null
}

@Serializable
internal data class ConflictSnapshot(
    val path: String,
    val base: String? = null,
    val ours: String,
    val theirs: String,
    val working: String,
    val token: String,
    val rebase: Boolean,
) {
    val currentLabel get() = if (rebase) "Onto branch" else "Current"
    val incomingLabel get() = if (rebase) "Replayed commit" else "Incoming"

    fun validate(expected: String) {
        check(path == expected && gitToken.matches(token))
        check(listOfNotNull(base, ours, theirs, working).all { it.remoteTextProblem() == null })
    }
}

internal enum class ConflictOverlay {
    VERSIONS,
    CONFIRM,
    DISCARD,
}

internal enum class ConflictChoice {
    OURS,
    THEIRS,
    BOTH,
}

private fun String.blocks(): List<ConflictBlock> =
    buildList {
        var offset = 0
        while (offset < length) {
            val block = firstConflict(this@blocks, offset) ?: break
            add(block)
            offset = block.range.last + 1
        }
    }

@Immutable
internal data class ConflictState(
    val file: ConflictSnapshot,
    val text: String = file.working,
    val index: Int = 0,
    val editing: Boolean = false,
    val overlay: ConflictOverlay? = null,
    val previous: String? = null,
    val interrupted: Boolean = false,
) {
    val blocks by lazy { text.blocks() }
    val block get() = blocks.getOrNull(index)
    val problem by lazy { text.resolutionProblem() }
    val title get() =
        when {
            overlay == ConflictOverlay.DISCARD -> "Discard resolution?"
            overlay == ConflictOverlay.CONFIRM -> "Review resolution"
            overlay == ConflictOverlay.VERSIONS -> "Compare versions"
            interrupted -> "Unconfirmed resolution"
            else -> "Resolve conflict"
        }
    val backLabel get() = if (overlay == null) "Back to changes" else "Back to result"

    fun take(choice: ConflictChoice): ConflictState {
        val selected = block ?: return this
        val replacement =
            when (choice) {
                ConflictChoice.OURS -> selected.left
                ConflictChoice.THEIRS -> selected.right
                ConflictChoice.BOTH -> selected.left + selected.right
            }
        val remaining = blocks.size - 1
        return copy(
            text = text.replaceRange(selected.range, replacement),
            index = minOf(index, (remaining - 1).coerceAtLeast(0)),
            previous = text,
        )
    }
}

internal sealed interface ConflictIntent : GitIntent {
    data class Open(
        val path: String,
    ) : ConflictIntent

    data class Select(
        val index: Int,
    ) : ConflictIntent

    data class Take(
        val side: ConflictChoice,
    ) : ConflictIntent

    data class Edit(
        val text: String,
    ) : ConflictIntent

    data object ToggleEditor : ConflictIntent

    data object Undo : ConflictIntent

    data object Compare : ConflictIntent

    data object Review : ConflictIntent

    data object Stage : ConflictIntent

    data object Discard : ConflictIntent
}

/** Start from the host's actual working file, preserving edits outside the selected marker block. */
internal class RemoteConflict(
    private val copies: RemoteCopies,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val resolved = before.resolved ?: return
        val git = before.git ?: return
        val state = git.conflict
        val clean = before.copy(error = null, message = null)

        fun show(next: ConflictState?) = publish(clean.copy(git = git.copy(conflict = next)))

        if (state == null) {
            val status = git.status ?: return
            if (intent !is ConflictIntent.Open || status.diff != null || git.log != null || git.stash != null ||
                git.sync != null || git.branches != null || git.commit != null ||
                status.entries.none { it.path == intent.path && it.codes == "UU" }
            ) {
                return
            }
            request(clean, "Reading conflict versions…") {
                val query = GitRequest(GitAction.CONFLICT, path = intent.path)
                val response = copies.git(target, resolved, query)
                check(status.head == response.head && status.branch == response.branch) {
                    "Branch changed. Refresh Git status."
                }
                clean.copy(git = git.copy(conflict = ConflictState(checkNotNull(response.conflict))))
            }
            return
        }
        if (intent == ExplorerIntent.Back) {
            val next =
                when {
                    state.overlay != null -> state.copy(overlay = null)
                    state.text != state.file.working -> state.copy(overlay = ConflictOverlay.DISCARD)
                    else -> null
                }
            show(next)
            return
        }
        if (state.overlay != null) {
            if (state.overlay == ConflictOverlay.DISCARD && intent == ConflictIntent.Discard) show(null)
            if (state.overlay == ConflictOverlay.CONFIRM && intent == ConflictIntent.Stage &&
                !state.interrupted && state.problem == null
            ) {
                stage(clean, target, resolved, state)
            }
            return
        }
        if (state.interrupted) return
        when (intent) {
            is ConflictIntent.Select -> {
                if (!state.editing && intent.index in state.blocks.indices) {
                    show(state.copy(index = intent.index))
                }
            }

            is ConflictIntent.Take -> {
                if (!state.editing) show(state.take(intent.side))
            }

            is ConflictIntent.Edit -> {
                if (state.editing || state.block == null) {
                    show(state.copy(text = intent.text, editing = true, index = 0, previous = null))
                }
            }

            ConflictIntent.ToggleEditor -> {
                show(state.copy(editing = !state.editing))
            }

            ConflictIntent.Compare -> {
                show(state.copy(overlay = ConflictOverlay.VERSIONS))
            }

            ConflictIntent.Review -> {
                if (state.problem == null) show(state.copy(overlay = ConflictOverlay.CONFIRM))
            }

            ConflictIntent.Undo -> {
                state.previous?.let { show(state.copy(text = it, previous = null, editing = false)) }
            }

            else -> {
                return
            }
        }
    }

    private fun stage(
        before: ExplorerState,
        target: SshEndpoint,
        resolved: String,
        state: ConflictState,
    ) {
        val file = state.file
        val draft = before.git?.commitDraft.orEmpty()
        val recovery = state.copy(interrupted = true, overlay = null)
        val waiting = RemoteGitState(branchAction = GitAction.RESOLVE, conflict = recovery, commitDraft = draft)
        val base = ExplorerState(resolved = resolved, monitor = MonitorState(enabled = before.monitor.enabled))
        request(base.copy(git = waiting), "Saving and staging the resolution…") {
            val input = GitRequest(GitAction.RESOLVE, path = file.path, token = file.token, resolution = state.text)
            val written = copies.git(target, resolved, input)
            val refreshed = copies.git(target, resolved, GitRequest(GitAction.STATUS))
            check(
                written.head == refreshed.head && written.branch == refreshed.branch &&
                    refreshed.entries.none { it.path == file.path && it.codes == "UU" },
            ) { "Resolution unconfirmed." }
            val root = copies.browse(target, FolderQuery("", 0, FOLDER_PAGE_SIZE), resolved)
            base.copy(
                page = root.page,
                skipped = root.skipped,
                git = RemoteGitState(status = refreshed, commitDraft = draft),
                message = "Resolved and staged " + file.path + " on the host.",
            )
        }
    }
}
