package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val CONTEXT_LINES = 3
private const val MIN_HIDDEN_LINES = 3

/** Compute candidate sections once while aligning the file, never while scrolling or typing. */
internal fun DiskDiff.foldRanges(
    changes: List<Int>,
    showWhitespace: Boolean,
    checkActive: () -> Unit,
): List<IntRange> {
    if (changes.isEmpty()) return emptyList()
    return buildList {
        var start = 0
        for (change in changes) {
            checkActive()
            val end = change - CONTEXT_LINES
            if (end - start >= MIN_HIDDEN_LINES) add(start until end)
            var next = change + 1
            while (next < editor.size && isChanged(next, showWhitespace)) {
                if (next % 512 == 0) checkActive()
                next++
            }
            start = next + CONTEXT_LINES
        }
        if (editor.size - start >= MIN_HIDDEN_LINES) add(start until editor.size)
    }
}

private const val REVEAL_STEP = 5

/** The original range identifies the control even as its hidden middle shrinks. */
internal data class DiskFold(
    val section: IntRange,
    val hidden: IntRange = section,
) {
    val count: Int get() = hidden.last - hidden.first + 1
    val canStep: Boolean get() = count > REVEAL_STEP
    val canReset: Boolean get() = count > 0 && hidden != section

    fun showFirst(): DiskFold = if (canStep) copy(hidden = hidden.first + REVEAL_STEP..hidden.last) else open()

    fun showLast(): DiskFold = if (canStep) copy(hidden = hidden.first..hidden.last - REVEAL_STEP) else open()

    // Keep an empty gap at the original start so the Hide button precedes the reopened lines.
    private fun open(): DiskFold = copy(hidden = section.first until section.first)

    fun reset(): DiskFold = DiskFold(section)

    fun toggle(): DiskFold = if (hidden.isEmpty()) reset() else open()
}

internal data class MatchingFold(
    val rows: IntRange,
    val hits: IntRange,
) {
    val count: Int get() = hits.last - hits.first + 1

    // Only unchanged rows can be folded, but their gutter numbers can differ after an edit.
    fun location(diff: DiskDiff): String {
        fun range(
            first: Int?,
            last: Int?,
        ) = if (first == last) "$first" else "$first–$last"

        val editor = range(diff.editor[rows.first].number, diff.editor[rows.last].number)
        val disk = range(diff.disk[rows.first].number, diff.disk[rows.last].number)
        return when {
            editor != disk -> "Editor $editor\nDisk $disk"
            rows.first == rows.last -> "Line $editor"
            else -> "Lines $editor"
        }
    }
}

// The hit list is ordered by row, then pane. Keep just the endpoints for each matching section.
internal class DiskFoldNavigation(
    private val matches: DiskMatches,
    folds: List<DiskFold>,
) {
    private val groups =
        if (matches.hits.isEmpty()) {
            emptyList()
        } else {
            folds.mapNotNull { fold ->
                val hits = matches.indicesIn(fold.hidden)
                if (hits.isEmpty()) null else MatchingFold(fold.hidden, hits)
            }
        }

    val available: Boolean
        get() = groups.size > 1 || (groups.size == 1 && matches.index !in groups.first().hits)

    val total: Int get() = groups.size

    // A temporary search preview keeps its place. Manually exposed hits can sit between groups.
    val position: Int? get() = groupIndex().takeIf { it >= 0 }?.plus(1)

    operator fun get(index: Int): MatchingFold = groups[index]

    fun firstHit(index: Int): DiskHit = matches.hits[groups[index].hits.first]

    fun choose(index: Int): Int {
        val hits = groups[index].hits
        // Re-selecting this section should preserve the current pane and occurrence.
        return select(if (matches.index in hits) matches.index else hits.first)
    }

    private fun groupIndex(): Int {
        val current = matches.index
        return groups.binarySearch {
            when {
                it.hits.last < current -> -1
                it.hits.first > current -> 1
                else -> 0
            }
        }
    }

    fun move(direction: FoldDirection): Int {
        val group = groupIndex()
        // A visible hit between folds starts at the insertion point. Skip the entire current group otherwise.
        val next = if (group < 0) group.inv() else group + 1
        val previous = (if (group < 0) group.inv() else group) - 1
        val index =
            when (direction) {
                FoldDirection.NEXT -> groups[next % groups.size].hits.first
                FoldDirection.PREVIOUS -> groups[previous.mod(groups.size)].hits.last
            }
        return select(index)
    }

    private fun select(index: Int): Int {
        matches.selectFold(index)
        return matches.hits[index].row
    }
}

/** Search only needs to open a section if the active match is still hidden. */
internal fun List<DiskFold>.sectionAt(row: Int): DiskFold? {
    val index =
        binarySearch { fold ->
            when {
                row < fold.hidden.first -> 1
                row > fold.hidden.last -> -1
                else -> 0
            }
        }
    return getOrNull(index)
}

/** Map source rows to list items. One stable header replaces the remaining gap in each section. */
internal class DiskRows(
    rowCount: Int,
    private val sections: List<DiskFold>,
) {
    private val headers = IntArray(sections.size)
    val size: Int

    init {
        var offset = 0
        sections.forEachIndexed { index, fold ->
            headers[index] = fold.hidden.first + offset
            offset += 1 - fold.count
        }
        size = rowCount + offset
    }

    /** Difference navigation uses binary search. Avoid copying all block offsets on each fold. */
    fun blockItems(blocks: List<Int>): List<Int> {
        if (sections.isEmpty()) return blocks
        return object : AbstractList<Int>() {
            override val size: Int get() = blocks.size

            override fun get(index: Int): Int = item(blocks[index])
        }
    }

    fun header(item: Int): DiskFold? = sections.getOrNull(headers.binarySearch(item))

    /** Header keys are negative, leaving the original nonnegative row keys stable across folds. */
    fun key(item: Int): Int = header(item)?.section?.first?.inv() ?: row(item)

    fun row(item: Int): Int {
        val found = headers.binarySearch(item)
        if (found >= 0) return sections[found].hidden.first
        val index = -found - 2
        if (index < 0) return item
        return sections[index].hidden.last + (item - headers[index])
    }

    fun item(row: Int): Int {
        val found = sections.binarySearchBy(row) { it.hidden.first }
        val index = if (found >= 0) found else -found - 2
        if (index < 0) return row
        return headers[index] + (row - sections[index].hidden.last).coerceAtLeast(0)
    }
}

/**
 * The header keeps its key as it moves. Anchor the newly exposed rows by position instead
 * when the header is at the top or the added context would fall below the viewport.
 */
internal fun LazyListState.keepFoldVisible(
    item: Int,
    previous: DiskFold,
    next: DiskFold,
) {
    val first = firstVisibleItemIndex
    val header = item + next.hidden.first - previous.hidden.first
    if (header < first) {
        requestScrollToItem(header)
        return
    }
    if (next.hidden.isEmpty() || next.count >= previous.count) return
    val layout = layoutInfo
    val last = layout.visibleItemsInfo.lastOrNull { it.offset + it.size <= layout.viewportEndOffset }?.index ?: first
    val overflow = item + previous.count - next.count - last
    if (overflow > 0) {
        requestScrollToItem(minOf(item, first + overflow))
    } else if (item == first) {
        requestScrollToItem(first)
    }
}

// Source rows stay stable when opening a fold changes the number of list items above the origin.
internal data class DiskReviewPosition(
    val row: Int,
    val offset: Int,
    val horizontal: Double,
)

internal fun LazyListState.locateFold(
    rows: DiskRows,
    row: Int,
    horizontal: DiskComparisonScroll?,
    destinationRows: DiskRows = rows,
): DiskReviewPosition? {
    val item = destinationRows.item(row)
    val layout = layoutInfo
    val key = destinationRows.key(item)
    val header = layout.visibleItemsInfo.firstOrNull { it.key == key }
    if (header != null &&
        header.offset >= layout.viewportStartOffset &&
        header.offset + header.size <= layout.viewportEndOffset
    ) {
        return null
    }
    val origin =
        DiskReviewPosition(
            rows.row(firstVisibleItemIndex),
            firstVisibleItemScrollOffset,
            horizontal?.scrollOffset ?: 0.0,
        )
    requestScrollToItem(item)
    return origin
}

@Composable
internal fun DiskFoldButton(
    fold: DiskFold,
    hasCurrentMatch: Boolean = false,
    hiddenMatches: Int = 0,
    onFocusChange: (Boolean) -> Unit = {},
    onArrival: (() -> Unit)? = null,
    update: (DiskFold) -> Unit,
) {
    val center = remember { FocusRequester() }
    if (onArrival != null) {
        // The lazy list may only compose the destination after the scroll request.
        LaunchedEffect(Unit) {
            center.requestFocus()
            onArrival()
        }
    }
    val expanded = fold.hidden.isEmpty()
    val action = if (expanded) "Hide" else "Show"
    val count = if (expanded) fold.section.last - fold.section.first + 1 else fold.count
    val unit = if (count == 1) "line" else "lines"

    fun step(next: DiskFold) {
        if (!next.canStep) center.requestFocus()
        update(next)
    }

    fun reset() {
        center.requestFocus()
        update(fold.reset())
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = fold.canStep && maxWidth < Dimensions.popupSearchWidth.dp
        val icon =
            when {
                expanded -> Icons.Filled.ExpandLess
                compact -> null
                else -> Icons.Filled.ExpandMore
            }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            // The compact count is below the action. Keep the three button tops aligned.
            verticalAlignment = if (hiddenMatches > 0) Alignment.Top else Alignment.CenterVertically,
        ) {
            if (fold.canStep) {
                IntelliJButton("Show first $REVEAL_STEP", { step(fold.showFirst()) })
            }
            BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                val narrowMatch = hasCurrentMatch && maxWidth < Dimensions.popupSearchWidth.dp / 2
                val shortLabel = (compact && fold.canReset) || narrowMatch
                val label = if (shortLabel) "$action $count $unit" else "$action $count unchanged $unit"
                val matches =
                    when (hiddenMatches) {
                        0 -> null
                        1 -> "1 match"
                        else -> "$hiddenMatches matches"
                    }
                val wide = maxWidth >= Dimensions.dialogMinWidth.dp
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        IntelliJButton(
                            label,
                            { update(fold.toggle()) },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .focusRequester(center)
                                    .onFocusChanged { onFocusChange(it.isFocused) }
                                    .semantics {
                                        if (matches != null) contentDescription = "$label, $matches hidden"
                                        if (hasCurrentMatch) stateDescription = "Contains current match"
                                    },
                            icon = if (shortLabel) null else icon,
                        )
                        if (hasCurrentMatch) FoldMatchMarker(showLabel = wide)
                        if (wide && matches != null) {
                            FoldMatchCount(matches, Modifier.align(Alignment.CenterEnd).padding(end = Spacing.md.dp))
                        }
                    }
                    if (!wide && matches != null) {
                        FoldMatchCount(matches, Modifier.padding(top = Spacing.xxs.dp))
                    }
                }
            }
            if (fold.canStep) {
                IntelliJButton("Show last $REVEAL_STEP", { step(fold.showLast()) })
            }
            if (fold.canReset) {
                if (compact) {
                    ToolWindowButton(
                        Icons.Filled.RestartAlt,
                        ::reset,
                        "Reset section",
                        modifier = if (hiddenMatches > 0) Modifier.padding(top = Spacing.xs.dp) else Modifier,
                    )
                } else {
                    IntelliJButton("Reset section", ::reset, icon = Icons.Filled.RestartAlt)
                }
            }
        }
    }
}

@Composable
private fun FoldMatchCount(
    label: String,
    modifier: Modifier,
) {
    // The fold button announces the count and remains the only action.
    Box(modifier.clearAndSetSemantics {}) {
        Text(label, color = LocalIntelliJColors.current.textSecondary, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun FoldMatchMarker(showLabel: Boolean) {
    val colors = LocalIntelliJColors.current
    Row(
        Modifier.clearAndSetSemantics {}.padding(start = Spacing.md.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Search,
            contentDescription = null,
            modifier = Modifier.size(Dimensions.iconMd.dp),
            tint = colors.findMatchStripe,
        )
        if (showLabel) Text("Current match", color = colors.textPrimary, style = MaterialTheme.typography.labelMedium)
    }
}
