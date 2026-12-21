package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A single scroll range for all attached code cells. A short row must never clamp a longer neighbor. */
internal class DiskComparisonScroll : ScrollbarAdapter {
    private data class Extent(
        val index: Int,
        val viewport: Int,
        val overflow: Int,
        val change: Float?,
    )

    private val rows = mutableStateMapOf<Any, Extent>()
    private val widest by derivedStateOf { rows.values.maxByOrNull { it.overflow } }
    private var position by mutableDoubleStateOf(0.0)
    val limit: Double get() = widest?.overflow?.toDouble() ?: 0.0
    override val viewportSize: Double get() = widest?.viewport?.toDouble() ?: 0.0
    override val contentSize: Double get() = viewportSize + limit
    override val scrollOffset: Double get() = position.coerceIn(0.0, limit)
    val offsetPx: Int get() = scrollOffset.roundToInt()
    val axisRange = ScrollAxisRange({ scrollOffset.toFloat() }, { limit.toFloat() })
    private val gestures = ScrollableState { delta -> moveBy(delta) }

    fun measure(
        id: Any,
        index: Int,
        change: Int?,
        layout: TextLayoutResult,
    ) {
        val width = layout.size.width
        val end = ceil(layout.getLineRight(0)).toInt()
        val x = change?.let { layout.getHorizontalPosition(it, usePrimaryDirection = true) }
        rows[id] = Extent(index, width, (end - width).coerceAtLeast(0), x)
    }

    /** Navigating back from a long line should not leave a shorter change outside the viewport. */
    fun reveal(index: Int) {
        val target = rows.values.filter { it.index == index }
        val first = target.mapNotNull { it.change }.minOrNull() ?: 0f
        position =
            when {
                target.none { it.overflow > 0 } -> 0.0
                first >= scrollOffset && first < scrollOffset + viewportSize -> scrollOffset
                else -> (first - viewportSize / 4).coerceIn(0.0, limit)
            }
    }

    fun revealMatch(
        layout: TextLayoutResult,
        start: Int,
        end: Int,
    ) {
        val x = layout.getHorizontalPosition(start, usePrimaryDirection = true)
        val right = layout.getHorizontalPosition(end, usePrimaryDirection = true)
        val width = layout.size.width
        if (x < scrollOffset || right > scrollOffset + width) {
            position = (x - (width - (right - x)).coerceAtLeast(0f) / 2).toDouble().coerceIn(0.0, limit)
        }
    }

    fun remove(id: Any) {
        rows.remove(id)
    }

    fun input(): Modifier = Modifier.scrollable(gestures, Orientation.Horizontal, reverseDirection = true)

    override suspend fun scrollTo(scrollOffset: Double) {
        position = scrollOffset.coerceIn(0.0, limit)
    }

    fun moveBy(delta: Float): Float {
        val previous = scrollOffset
        position = (previous + delta).coerceIn(0.0, limit)
        return (position - previous).toFloat()
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (limit == 0.0) return false
        val target =
            when {
                event.key == Key.MoveHome -> 0.0
                event.key == Key.MoveEnd -> limit
                event.isShiftPressed && event.key == Key.DirectionLeft -> scrollOffset - viewportSize / 2
                event.isShiftPressed && event.key == Key.DirectionRight -> scrollOffset + viewportSize / 2
                else -> return false
            }
        if (event.type == KeyEventType.KeyDown) position = target.coerceIn(0.0, limit)
        return true
    }
}

@Composable
internal fun ComparisonScrollBar(scroll: DiskComparisonScroll) {
    LaunchedEffect(scroll, scroll.limit) { scroll.scrollTo(scroll.scrollOffset) }
    if (scroll.limit <= 0.0) return
    HorizontalScrollbar(
        adapter = scroll,
        modifier =
            Modifier.fillMaxWidth().semantics {
                contentDescription = "Scroll both panes horizontally"
                horizontalScrollAxisRange = scroll.axisRange
                scrollBy { x, _ -> scroll.moveBy(x) != 0f }
            },
    )
}

@Composable
internal fun ComparisonCode(
    code: AnnotatedString,
    scroll: DiskComparisonScroll?,
    index: Int,
    change: Int?,
    target: DiskSearchTarget?,
    modifier: Modifier,
    color: Color = LocalIntelliJColors.current.textPrimary,
    fontSize: TextUnit = TextUnit.Unspecified,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    key(scroll) {
        val id = remember { Any() }
        val requester = remember { BringIntoViewRequester() }
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        DisposableEffect(scroll, id) { onDispose { scroll?.remove(id) } }
        if (target != null) {
            LaunchedEffect(target, layout) {
                val measured = layout ?: return@LaunchedEffect
                if (target.revealed || measured.layoutInput.text.text != code.text) return@LaunchedEffect
                val match = target.hit.match
                scroll?.revealMatch(measured, match.start, match.end)
                val rect = measured.getBoundingBox(match.start)
                requester.bringIntoView(rect)
                target.revealed = true
            }
        }
        // Clip only the code cell. Numbers, change signs and line endings stay in their own columns.
        Box(modifier.clipToBounds()) {
            val pan =
                if (scroll == null) {
                    Modifier
                } else {
                    Modifier.offset { IntOffset(-scroll.offsetPx, 0) }
                }
            Text(
                code,
                Modifier.fillMaxWidth().then(pan).bringIntoViewRequester(requester),
                fontFamily = JetaProgFonts.codeFont,
                color = color,
                fontSize = fontSize,
                softWrap = scroll == null,
                overflow = if (scroll == null) TextOverflow.Clip else TextOverflow.Visible,
                onTextLayout = {
                    scroll?.measure(id, index, change, it)
                    layout = it
                    onTextLayout?.invoke(it)
                },
            )
        }
    }
}
