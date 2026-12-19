package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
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

    fun showFirst(): DiskFold = if (canStep) copy(hidden = hidden.first + REVEAL_STEP..hidden.last) else open()

    fun showLast(): DiskFold = if (canStep) copy(hidden = hidden.first..hidden.last - REVEAL_STEP) else open()

    // Keep an empty gap at the original start so the Hide button precedes the reopened lines.
    private fun open(): DiskFold = copy(hidden = section.first until section.first)

    fun toggle(): DiskFold = if (hidden.isEmpty()) DiskFold(section) else open()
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

@Composable
internal fun DiskFoldButton(
    fold: DiskFold,
    update: (DiskFold) -> Unit,
) {
    val center = remember { FocusRequester() }
    val expanded = fold.hidden.isEmpty()
    val action = if (expanded) "Hide" else "Show"
    val count = if (expanded) fold.section.last - fold.section.first + 1 else fold.count
    val unit = if (count == 1) "line" else "lines"

    fun step(next: DiskFold) {
        if (!next.canStep) center.requestFocus()
        update(next)
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val icon =
            when {
                expanded -> Icons.Filled.ExpandLess
                fold.canStep && maxWidth < Dimensions.popupSearchWidth.dp -> null
                else -> Icons.Filled.ExpandMore
            }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
            if (fold.canStep) {
                IntelliJButton("Show first $REVEAL_STEP", { step(fold.showFirst()) })
            }
            IntelliJButton(
                "$action $count unchanged $unit",
                { update(fold.toggle()) },
                modifier = Modifier.weight(1f).focusRequester(center),
                icon = icon,
            )
            if (fold.canStep) {
                IntelliJButton("Show last $REVEAL_STEP", { step(fold.showLast()) })
            }
        }
    }
}
