package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry

/** Parsed once per patch, independent of file name, syntax theme and presentation mode. */
internal class DiffReview(
    val old: List<DiffLine>,
    val new: List<DiffLine>,
) {
    // A patch may omit the interpreter. Use the available source once for all its rows.
    val plLanguage by lazy {
        val lines = if (new.any { it.number != null }) new else old
        val sample =
            buildString {
                for (line in lines) {
                    if (line.number == null) continue
                    appendLine(line.text.take(8192 - length))
                    if (length >= 8192) break
                }
            }
        LanguageDefinitionRegistry.detect("diff.pl", sample)
    }

    val additions = new.count { it.kind == DiffKind.ADD }
    val deletions = old.count { it.kind == DiffKind.DELETE }
    val hasOriginal = old.any { it.number != null }
    val unified = buildUnifiedDiffRows(old, new)
    val blocks = changeBlockIndices(old, new)
    val unifiedBlocks = blocks.map(unified::unifiedIndex)
}

internal val emptyReview = DiffReview(emptyList(), emptyList())

private fun prepareReview(
    diff: String,
    checkActive: () -> Unit = {},
): DiffReview {
    val (old, new) = parseUnifiedDiff(diff, checkActive)
    checkActive()
    return DiffReview(old, new)
}

/**
 * Keep only two modest patches while the viewer is open. Git still refreshes the
 * actual text on every selection. A path or revision alone cannot prove freshness.
 */
@Composable
internal fun rememberDiffReview(diff: String): DiffReview? {
    val cache = remember { ArrayDeque<Pair<String, DiffReview>>() }
    if (diff.isEmpty()) return emptyReview
    var review by remember(diff) {
        val cached = cache.firstOrNull { it.first == diff }?.second
        mutableStateOf(cached ?: if (diff.needsBackgroundParsing()) null else prepareReview(diff))
    }
    LaunchedEffect(diff) {
        val parsed = review ?: withContext(Dispatchers.Default) { prepareReview(diff) { ensureActive() } }
        if (diff.length <= MAX_CACHED_CHARS && parsed.old.size <= MAX_CACHED_ROWS) {
            cache.removeAll { it.second === parsed }
            if (cache.size == MAX_PATCHES) cache.removeFirst()
            cache.addLast(diff to parsed)
        }
        review = parsed
    }
    return review
}

// Both total length and short-line density can make parsing expensive.
private fun String.needsBackgroundParsing(): Boolean {
    if (length >= BACKGROUND_THRESHOLD) return true
    if (length < MAX_INLINE_LINES) return false
    var breaks = 0
    for (char in this) {
        if ((char == '\n' || char == '\r') && ++breaks >= MAX_INLINE_LINES) return true
    }
    return false
}

private const val BACKGROUND_THRESHOLD = 1024 * 1024
private const val MAX_INLINE_LINES = 50_000
private const val MAX_PATCHES = 2
private const val MAX_CACHED_CHARS = 2 * 1024 * 1024
private const val MAX_CACHED_ROWS = 50_000

/** A short last page can clamp multiple requested differences to the same scroll position. */
internal class DiffNavigation(
    private val list: LazyListState,
    private val blocks: List<Int>,
) {
    private var landing by mutableStateOf<Pair<Int, Int>?>(null)
    val current by derivedStateOf {
        val top = list.firstVisibleItemIndex
        val lastVisible =
            list.layoutInfo.visibleItemsInfo
                .lastOrNull()
                ?.index ?: 0
        val match = blocks.binarySearch(top)
        val preceding = if (match >= 0) match else -match - 2
        landing?.takeIf { it.first == top }?.second ?: when {
            preceding >= 0 -> preceding
            blocks.isNotEmpty() && blocks.first() <= lastVisible -> 0
            else -> -1
        }
    }

    suspend fun move(step: Int) {
        if (blocks.isEmpty()) return
        val start = if (current < 0 && step < 0) 0 else current
        select((start + step + blocks.size) % blocks.size)
    }

    /** Restore the same difference when a layout change moves its first visible row. */
    suspend fun select(index: Int) {
        list.scrollToItem(blocks[index])
        landing = list.firstVisibleItemIndex to index
    }
}

/** Loading placeholders never replace the last real position. Keep offsets, never patch text. */
@Composable
internal fun rememberReviewPosition(
    viewports: WorkspaceViewports,
    key: WorkspaceViewports.DiffKey?,
    review: DiffReview,
    unified: Boolean,
): LazyListState {
    val list = remember { LazyListState() }
    DisposableEffect(key, review, unified) {
        val saved = key?.let { viewports.diffPositions[it] }
        if (review.old.isNotEmpty()) {
            if (saved == null) {
                list.requestScrollToItem(0)
            } else {
                val aligned = saved.aligned.coerceAtMost(review.old.lastIndex)
                val rows = review.unified
                val sameRow = saved.unified in rows.indices && rows.alignedIndex(saved.unified) == aligned
                val index =
                    when {
                        !unified -> aligned
                        sameRow -> saved.unified
                        else -> rows.unifiedIndex(aligned)
                    }
                list.requestScrollToItem(index, saved.offset)
            }
        }
        onDispose {
            val row = list.firstVisibleItemIndex
            val rows = review.unified
            if (key != null && row < (if (unified) rows.size else review.old.size)) {
                val aligned = if (unified) rows.alignedIndex(row) else row
                val single = if (unified) row else rows.unifiedIndex(row)
                val positions = viewports.diffPositions
                positions.remove(key)
                positions[key] = WorkspaceViewports.DiffPosition(aligned, single, list.firstVisibleItemScrollOffset)
                if (positions.size > MAX_POSITIONS) positions.remove(positions.keys.first())
            }
        }
    }
    return list
}

private const val MAX_POSITIONS = 128
