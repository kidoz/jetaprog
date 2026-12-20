package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.image.ImagePreview
import su.kidoz.jetaprog.app.image.decodeImage
import su.kidoz.jetaprog.app.terminal.TerminalPlacement
import su.kidoz.jetaprog.app.terminal.TerminalPng
import kotlin.math.roundToInt

private val terminalDecoder = Dispatchers.Default.limitedParallelism(1)

// One owner per upload, even when a client repositions it. Leaving the composition cancels queued decodes.
@Composable
private fun rememberTerminalBitmap(image: TerminalPng): State<ImageBitmap?> =
    produceState<ImageBitmap?>(null) {
        var preview: ImagePreview? = null
        try {
            withContext(terminalDecoder) {
                preview = decodeImage(image.bytes, pngPixelLimit = image.pixels)
            }
            value = preview?.bitmap
            awaitDispose { }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Malformed terminal output must not prevent subsequent frames from rendering.
        } finally {
            preview?.close()
        }
    }

@Composable
internal fun Modifier.terminalImages(
    images: List<TerminalPlacement>,
    list: LazyListState,
    gridRows: Int,
    cellWidth: Float,
    cellHeight: Int,
): Modifier {
    if (images.isEmpty()) return this
    val bitmaps =
        images.map { it.image }.distinct().associateWith { image ->
            key(image) { rememberTerminalBitmap(image) }
        }
    return drawWithContent {
        drawContent()
        val layout = list.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull() ?: return@drawWithContent
        if (first.index >= gridRows) return@drawWithContent
        val line = first.key as? Long ?: return@drawWithContent
        val gridBottom = first.offset + (gridRows - first.index) * cellHeight
        clipRect(bottom = minOf(size.height, gridBottom.toFloat())) {
            for (placement in images) {
                val bitmap = bitmaps[placement.image]?.value ?: continue
                val top = first.offset + (placement.line - line) * cellHeight
                val height = placement.rows * cellHeight
                if (top >= size.height || top + height <= 0) continue
                val width = placement.columns * cellWidth
                val scale = minOf(width / bitmap.width, height.toFloat() / bitmap.height)
                val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
                val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
                val x = (placement.column * cellWidth + (width - w) / 2).roundToInt()
                val y = top.toInt() + (height - h) / 2
                drawImage(bitmap, dstOffset = IntOffset(x, y), dstSize = IntSize(w, h))
            }
        }
    }
}
