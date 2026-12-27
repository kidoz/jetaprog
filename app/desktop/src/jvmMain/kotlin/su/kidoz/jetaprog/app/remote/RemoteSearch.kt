package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange
import kotlinx.serialization.Serializable

@Serializable
internal data class SearchQuery(
    val folder: String,
    val term: String,
    val contents: Boolean,
    val recursive: Boolean,
    val caseSensitive: Boolean,
    val word: Boolean,
    val mask: String,
) {
    val problem: String? get() =
        when {
            folder.isNotEmpty() && !folder.split('/').all(::allowedSegment) -> {
                "Choose a valid folder."
            }

            term.isEmpty() -> {
                "Enter a search term."
            }

            term.length > 128 || term.any { it == '\n' || it == '\r' || it == '\u0000' } -> {
                "Use a single line of up to 128 characters."
            }

            mask.length > 128 || mask.any { it.isISOControl() || it in "/\\" } ||
                mask.count { it == ',' } > 7 || mask.count { it == '*' } > 8 -> {
                "Use up to eight file patterns, separated by commas."
            }

            else -> {
                null
            }
        }
}

@Serializable
internal data class SearchHit(
    val path: String,
    val version: String,
    val line: Int,
    val column: Int,
    val offset: Int,
    val prefix: String,
    val match: String,
    val suffix: String,
) {
    val position get() = if (line > 0) "$path:$line:$column" else path
    val range get() = if (line > 0) TextRange(offset, offset + match.length) else null

    fun current(file: RemoteText): Boolean =
        file.path == path && file.version == version &&
            (line == 0 || file.text.startsWith(match, offset))
}

@Serializable
internal data class SearchResults(
    val hits: List<SearchHit>,
    val checked: Int,
    val skipped: Int,
    val limited: Boolean,
) {
    fun validate(query: SearchQuery) {
        check(hits.size <= 200 && checked >= 0 && skipped >= 0) { "Invalid search results." }
        for (hit in hits) {
            val parent = hit.path.substringBeforeLast('/', "")
            val nested = query.recursive && (query.folder.isEmpty() || parent.startsWith(query.folder + "/"))
            check(hit.path.split('/').all(::allowedSegment) && (parent == query.folder || nested)) {
                "Search returned a file outside the requested folder."
            }
            check(hit.match.isNotEmpty() && hit.match.length <= 256 && hit.version.isNotBlank()) {
                "Invalid search match."
            }
            if (query.contents) {
                check(
                    hit.line > 0 && hit.column > 0 && hit.offset in hit.prefix.length..MAX_FILE_BYTES &&
                        hit.prefix.length <= 96 && hit.suffix.length <= 144,
                ) { "Invalid search position." }
            } else {
                check(hit.line == 0 && hit.prefix + hit.match + hit.suffix == hit.path.substringAfterLast('/')) {
                    "Unexpected filename match."
                }
            }
        }
    }
}

@Immutable
internal data class RemoteSearchState(
    val query: SearchQuery,
    val results: SearchResults? = null,
    val opened: SearchHit? = null,
    val outdated: Set<String> = emptySet(),
) {
    fun refreshed(file: RemoteText): RemoteSearchState =
        if (opened != null && !opened.current(file)) {
            copy(opened = null, outdated = outdated + file.path)
        } else {
            this
        }
}

internal sealed interface SearchIntent : ExplorerIntent {
    data object Open : SearchIntent

    data class Configure(
        val query: SearchQuery,
    ) : SearchIntent

    data object Run : SearchIntent

    data class Show(
        val hit: SearchHit,
        val edit: Boolean,
    ) : SearchIntent
}

/** A search requests excerpts only. Opening a match fetches exactly one current file. */
internal class RemoteSearch(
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
        if (before.reviewing || before.preview != null) return
        val clean = before.copy(error = null, message = null)
        val state = before.search
        if (state == null) {
            if (intent == SearchIntent.Open) {
                val query = SearchQuery(before.folder, "", false, true, false, false, "")
                publish(clean.copy(search = RemoteSearchState(query)))
            }
            return
        }
        when (intent) {
            ExplorerIntent.Back -> {
                publish(clean.copy(search = null))
            }

            is SearchIntent.Configure -> {
                if (intent.query.folder == before.folder && intent.query != state.query) {
                    publish(clean.copy(search = RemoteSearchState(intent.query)))
                }
            }

            SearchIntent.Run -> {
                if (state.query.problem != null) return
                request(clean, "Searching remote files…") {
                    val results = copies.search(target, resolved, state.query)
                    clean.copy(search = RemoteSearchState(state.query, results))
                }
            }

            is SearchIntent.Show -> {
                val hit = intent.hit
                if (hit !in state.results?.hits.orEmpty() || hit.path in state.outdated) return
                request(clean, "Opening search result…") {
                    val file = copies.preview(target, resolved, hit.path)
                    if (!hit.current(file)) {
                        clean.copy(
                            search = state.copy(outdated = state.outdated + hit.path),
                            error = "File changed since the search. Search again to open the latest matches.",
                        )
                    } else {
                        clean.refreshed(file).copy(
                            search = state.copy(opened = hit),
                            edit = if (intent.edit) RemoteEdit(file.text, selection = hit.range) else null,
                        )
                    }
                }
            }

            else -> {
                return
            }
        }
    }
}
