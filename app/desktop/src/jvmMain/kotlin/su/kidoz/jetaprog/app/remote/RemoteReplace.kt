package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException

internal data class Replacement(
    val original: RemoteText,
    val text: String,
    val count: Int,
)

internal data class SavedReplacement(
    val bytes: Int,
    val version: String,
)

internal data class ReplaceResult(
    val saved: Map<String, SavedReplacement>,
) {
    val verified get() = saved.size

    fun update(state: ExplorerState): ExplorerState {
        val page = state.page ?: return state
        val entries =
            page.entries.map { entry ->
                val file = saved[state.relative(entry.name)]
                if (file == null) entry else entry.copy(bytes = file.bytes, version = file.version)
            }
        val selected = state.selected.mapValues { (path, bytes) -> saved[path]?.bytes ?: bytes }
        return state.copy(page = page.copy(entries = entries), selected = selected)
    }
}

internal fun String.replacementProblem(): String? =
    if (length > 1024 || '\n' in this || '\r' in this) {
        "Use a single line of up to 1,024 characters."
    } else {
        remoteTextProblem()
    }

/** Apply the returned UTF-16 ranges exactly once, including case variants and literal metacharacters. */
internal fun RemoteText.replaced(
    hits: List<SearchHit>,
    replacement: String,
): Replacement? {
    require(replacement.replacementProblem() == null)
    var cursor = 0
    var count = 0
    val output =
        buildString {
            for (hit in hits) {
                check(hit.line > 0 && hit.match.isNotEmpty() && hit.offset >= cursor && hit.current(this@replaced)) {
                    "$path changed or has overlapping matches. Search again."
                }
                append(text, cursor, hit.offset)
                append(replacement)
                if (hit.match != replacement) count++
                cursor = hit.offset + hit.match.length
            }
            append(text, cursor, text.length)
        }
    output.remoteTextProblem()?.let { error("$path · $it") }
    return if (output == text) null else Replacement(this, output, count)
}

internal val RemoteSearchState.canReplace get() =
    query.contents && results != null && !results.limited && results.hits.isNotEmpty() && outdated.isEmpty()

@Immutable
internal data class ReplaceState(
    val matches: Map<String, List<SearchHit>>,
    val selected: Set<String> = matches.keys,
    val text: String = "",
    val changes: List<Replacement> = emptyList(),
    val diff: Replacement? = null,
    val confirming: Boolean = false,
    val result: ReplaceResult? = null,
) {
    val backLabel get() =
        when {
            diff != null || confirming -> "Back to review"
            changes.isNotEmpty() && result == null -> "Back to selection"
            else -> "Back to results"
        }

    fun back(): ReplaceState? =
        when {
            result != null -> null
            diff != null || confirming -> copy(diff = null, confirming = false)
            changes.isNotEmpty() -> copy(changes = emptyList())
            else -> null
        }
}

internal sealed interface ReplaceIntent : ExplorerIntent {
    data object Open : ReplaceIntent

    data class Type(
        val text: String,
    ) : ReplaceIntent

    data class Pick(
        val path: String,
        val include: Boolean,
    ) : ReplaceIntent

    data class All(
        val include: Boolean,
    ) : ReplaceIntent

    data object Preview : ReplaceIntent

    data class Diff(
        val path: String,
    ) : ReplaceIntent

    data object Confirm : ReplaceIntent

    data object Apply : ReplaceIntent
}

internal class RemoteReplace(
    private val copies: RemoteCopies,
    private val refresh: suspend (SshEndpoint, Boolean) -> Unit,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val search = before.search ?: return
        val resolved = before.resolved ?: return
        if (before.preview != null) return
        val clean = before.copy(error = null, message = null)

        fun show(next: ReplaceState?) = publish(clean.copy(replacing = next))

        val state = before.replacing
        if (state == null) {
            if (intent == ReplaceIntent.Open && search.canReplace) {
                show(ReplaceState(checkNotNull(search.results).hits.groupBy { it.path }))
            }
            return
        }
        when {
            intent == ExplorerIntent.Back -> {
                show(state.back())
            }

            state.result != null || state.diff != null || !search.canReplace -> {
                return
            }

            intent is ReplaceIntent.Diff -> {
                val change = state.changes.find { it.original.path == intent.path } ?: return
                show(state.copy(diff = change, confirming = false))
            }

            state.confirming -> {
                if (intent != ReplaceIntent.Apply) return
                val paths = state.changes.map { it.original.path }.toSet()
                val expired = clean.copy(search = search.copy(outdated = search.outdated + paths))
                request(expired, "Backing up and replacing remote files…") {
                    try {
                        val result = copies.applyReplacements(target, resolved, state.changes)
                        result.update(expired).copy(replacing = state.copy(confirming = false, result = result))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        val reason =
                            (failure as? IllegalStateException)?.message ?: "Check the connection and search again."
                        expired.copy(replacing = null, error = reason)
                    } finally {
                        refresh(target, true)
                    }
                }
            }

            state.changes.isNotEmpty() -> {
                if (intent == ReplaceIntent.Confirm) show(state.copy(confirming = true))
            }

            intent == ReplaceIntent.Preview -> {
                if (state.selected.isEmpty() || state.text.replacementProblem() != null) return
                request(clean, "Preparing replacement previews…") {
                    val selected = state.matches.filterKeys { it in state.selected }
                    val changes = copies.replacementPreview(target, resolved, selected, state.text)
                    clean.copy(replacing = state.copy(changes = changes))
                }
            }

            intent is ReplaceIntent.Type -> {
                show(state.copy(text = intent.text))
            }

            intent is ReplaceIntent.All -> {
                show(state.copy(selected = if (intent.include) state.matches.keys else emptySet()))
            }

            intent is ReplaceIntent.Pick && intent.path in state.matches -> {
                val selected = if (intent.include) state.selected + intent.path else state.selected - intent.path
                show(state.copy(selected = selected))
            }
        }
    }
}
