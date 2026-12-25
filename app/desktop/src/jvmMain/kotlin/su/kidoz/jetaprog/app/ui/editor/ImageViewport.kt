package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** Per-tab presentation state, in device pixels. No decoded image survives a tab switch. */
internal class ImageViewport(
    private val controls: ImageControls = ImageControls(),
) {
    var frame by mutableStateOf(Size.Zero)
        private set
    private var source by mutableStateOf(Size.Zero)
    private var manualZoom by controls.zoom
    var checkerboard by controls.grid
    private var offset by mutableStateOf(Offset.Zero)
    var pan: Offset
        get() = bounded(offset)
        private set(value) {
            offset = value
        }

    private val fit: Float
        get() =
            if (frame.isEmpty() ||
                source.isEmpty()
            ) {
                1f
            } else {
                min(frame.width / source.width, frame.height / source.height)
            }

    val zoom: Float get() = manualZoom ?: min(1f, fit)
    val fitting: Boolean get() = manualZoom == null

    val topLeft: Offset
        get() {
            val middle = frame.center + pan
            return Offset(round(middle.x - source.width * zoom / 2), round(middle.y - source.height * zoom / 2))
        }

    fun resize(
        viewport: Size,
        image: Size,
    ) {
        frame = viewport
        source = image
        pan = bounded(pan)
    }

    fun reset(actualSize: Boolean) {
        manualZoom = if (actualSize) 1f else null
        pan = Offset.Zero
    }

    fun move(delta: Offset) {
        pan = bounded(pan + delta)
    }

    /** Keep the image point beneath the mouse stationary until an edge meets the viewport. */
    fun zoomBy(
        factor: Float,
        anchor: Offset = frame.center,
    ) {
        val old = zoom
        val relative = anchor - frame.center
        manualZoom = (old * factor).coerceIn(min(0.01f, fit), 64f)
        pan = bounded(relative - (relative - pan) * (zoom / old))
    }

    private fun bounded(offset: Offset): Offset {
        val x = max(0f, (source.width * zoom - frame.width) / 2)
        val y = max(0f, (source.height * zoom - frame.height) / 2)
        return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
    }
}

/** Comparison panes share explicit magnification and grid while retaining independent dimensions. */
internal class ImageControls {
    val zoom = mutableStateOf<Float?>(null)
    val grid = mutableStateOf(true)
}
