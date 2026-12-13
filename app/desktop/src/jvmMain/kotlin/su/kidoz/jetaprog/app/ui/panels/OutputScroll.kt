package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * Compare the last measured rows with the incoming snapshot before the new layout.
 * Follow the tail only while the reader is at the bottom with nothing selected.
 * A burst may move the anchor beyond LazyColumn's nearby key lookup window.
 */
@Composable
internal fun LazyListState.rememberOutputSelection(
    size: Int,
    initiallyFollowing: Boolean = true,
    lineId: (Int) -> Long,
): SelectionState {
    val selection = remember(this) { SelectionState() }
    SideEffect {
        if (size == 0) {
            if (selection.selectedTexts.isNotEmpty()) selection.clear()
            return@SideEffect
        }
        if (isScrollInProgress) return@SideEffect
        val layout = layoutInfo
        val index = firstVisibleItemIndex
        val anchor = layout.visibleItemsInfo.firstOrNull { it.index == index }?.key as? Long
        val moved = anchor != null && (index >= size || lineId(index) != anchor)
        if (!moved && layout.totalItemsCount == size) return@SideEffect
        val following = if (layout.totalItemsCount == 0) initiallyFollowing else !canScrollForward
        if (following && selection.selectedTexts.isEmpty()) {
            requestScrollToItem(size - 1)
        } else if (moved) {
            // Use the nearest retained line when the reader's original line has expired.
            var low = 0
            var high = size
            while (low < high) {
                val middle = (low + high) / 2
                if (lineId(middle) < anchor) low = middle + 1 else high = middle
            }
            val next = low.coerceAtMost(size - 1)
            val retained = lineId(next) == anchor
            if (!retained) selection.clear()
            requestScrollToItem(next, if (retained) firstVisibleItemScrollOffset else 0)
        }
    }
    return selection
}
