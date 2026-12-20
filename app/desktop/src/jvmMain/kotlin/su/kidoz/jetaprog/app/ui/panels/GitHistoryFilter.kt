package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.vcs.VcsBranch
import su.kidoz.jetaprog.vcs.VcsRevision
import java.util.regex.PatternSyntaxException
import kotlin.time.Duration.Companion.seconds

internal data class HistoryMatches<T>(
    val items: List<T> = emptyList(),
    val error: String? = null,
    val scanned: Int = items.size,
    val more: Boolean = false,
    val searching: Boolean = false,
)

internal fun filterGitCommits(
    commits: List<VcsRevision>,
    query: String,
): List<VcsRevision> = matchHistory(commits, query, false, VcsRevision::fields).items

internal fun VcsRevision.fields(): List<String> = listOf(message, author, authorEmail, hash, shortHash) + refs

internal fun VcsBranch.fields(): List<String> = listOfNotNull(name, sha)

private class SearchInput(
    private val value: String,
    private val checkActive: () -> Unit,
) : CharSequence by value {
    private var reads = 0

    override fun get(index: Int): Char {
        if (++reads % 4096 == 0) checkActive()
        return value[index]
    }

    override fun toString(): String = value
}

internal fun <T> matchHistory(
    items: List<T>,
    query: String,
    regex: Boolean,
    fields: (T) -> List<String>,
    checkActive: () -> Unit = {},
): HistoryMatches<T> {
    val needle = query.trim()
    if (needle.isEmpty()) return HistoryMatches(items)
    val pattern =
        try {
            if (regex) Regex(needle, RegexOption.IGNORE_CASE) else null
        } catch (_: PatternSyntaxException) {
            return HistoryMatches(error = "Invalid regular expression")
        }
    return HistoryMatches(
        items.filter { item ->
            checkActive()
            fields(item).any {
                pattern?.containsMatchIn(SearchInput(it, checkActive)) ?: it.contains(needle, ignoreCase = true)
            }
        },
    )
}

@Composable
internal fun <T> historyMatches(
    items: List<T>,
    query: String,
    regex: Boolean,
    fields: (T) -> List<String>,
): HistoryMatches<T> {
    if (query.isBlank()) return HistoryMatches(items)
    var matches by remember(items, query, regex) { mutableStateOf(HistoryMatches<T>(error = "Searching…")) }
    LaunchedEffect(items, query, regex) {
        matches = matchPage(items, query, regex, fields)
    }
    return matches
}

private suspend fun <T> matchPage(
    items: List<T>,
    query: String,
    regex: Boolean,
    fields: (T) -> List<String>,
): HistoryMatches<T> =
    withContext(Dispatchers.Default) {
        try {
            withTimeoutOrNull(2.seconds) { matchHistory(items, query, regex, fields) { ensureActive() } }
                ?: HistoryMatches(error = "Search timed out")
        } catch (_: StackOverflowError) {
            HistoryMatches(error = "Pattern too complex")
        }
    }

private const val SEARCH_BATCH = 1000
internal const val RESULT_PAGE = 250

/** Scan older history without retaining nonmatches. Changing the query or scope cancels the scan. */
@Composable
internal fun revisionMatches(
    state: VcsState,
    model: VcsReviewModel,
    query: String,
    regex: Boolean,
    limit: Int,
): HistoryMatches<VcsRevision> {
    val loaded = state.commitLog
    if (query.isBlank()) return HistoryMatches(loaded, more = state.hasMoreHistory)
    val branch = state.historyBranch
    var matches by remember(model, loaded, branch, state.hasMoreHistory, query, regex) {
        mutableStateOf(HistoryMatches<VcsRevision>(searching = true))
    }
    LaunchedEffect(model, loaded, branch, state.hasMoreHistory, query, regex, limit) {
        if (matches.scanned == 0) {
            val first = matchPage(loaded, query, regex, VcsRevision::fields)
            matches = first.copy(scanned = loaded.size, more = state.hasMoreHistory)
        }
        if (!matches.more || matches.error != null || matches.items.size >= limit) return@LaunchedEffect
        matches = matches.copy(searching = true)
        delay(250)
        while (matches.more && matches.items.size < limit) {
            val batch =
                model.historyPage(branch, matches.scanned, SEARCH_BATCH + 1).getOrElse {
                    matches = matches.copy(error = it.message ?: "Could not read history", searching = false)
                    return@LaunchedEffect
                }
            val page = batch.take(SEARCH_BATCH)
            val found = matchPage(page, query, regex, VcsRevision::fields)
            if (found.error != null) {
                matches = matches.copy(error = found.error, searching = false)
                return@LaunchedEffect
            }
            // A concurrent ref update can move an item across a page boundary.
            matches =
                HistoryMatches(
                    items = (matches.items + found.items).distinctBy { it.hash },
                    scanned = matches.scanned + page.size,
                    more = batch.size > SEARCH_BATCH,
                    searching = true,
                )
        }
        matches = matches.copy(searching = false)
    }
    return matches
}
