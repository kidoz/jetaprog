package su.kidoz.jetaprog.app.ui.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The minimap maps a document onto a fixed-height strip: a row per line from the top while they
 * fit, the whole document squeezed in otherwise, and the viewport slider following the scroll.
 */
class MinimapLayoutTest {
    private val lineHeight = 21f
    private val minSlider = 16f

    @Test
    fun `short document keeps a row per line from the top`() {
        val layout = MinimapLayout.of(30, 400f, 0f, 800f, lineHeight, minSlider)

        assertEquals(200, MinimapLayout.rowCount(400f))
        assertEquals(MinimapLayout.LINE_PITCH, layout.linePitch)
        assertEquals((0 until 30).toList(), (0 until 30).map(layout::lineAt))
        // The slider is as tall as the viewport is in minimap lines.
        assertEquals(800f / lineHeight * 2f, layout.sliderHeight, absoluteTolerance = 0.001f)
        assertEquals(0f, layout.sliderTop)
    }

    @Test
    fun `long document is squeezed whole into the minimap`() {
        val layout = MinimapLayout.of(3_000, 600f, 2_000f, 400f, lineHeight, minSlider)

        assertEquals(0.2f, layout.linePitch, absoluteTolerance = 0.0001f)
        assertEquals(0, layout.lineAt(0))
        assertEquals(1_500, layout.lineAt(150))
        assertEquals(2_990, layout.lineAt(299))
        // 400px of viewport is under two minimap pixels: the slider keeps its minimum height.
        assertEquals(minSlider, layout.sliderHeight)
        assertEquals(2_000f / lineHeight * 0.2f, layout.sliderTop, absoluteTolerance = 0.001f)
    }

    @Test
    fun `slider stays inside the minimap at the end of a long document`() {
        val scrollOffset = 100_000 * lineHeight - 900f
        val layout = MinimapLayout.of(100_000, 600f, scrollOffset, 900f, lineHeight, minSlider)

        assertEquals(600f - minSlider, layout.sliderTop, absoluteTolerance = 0.001f)
        assertEquals(minSlider, layout.sliderHeight)
    }

    @Test
    fun `a click centres the viewport on the spot it lands on`() {
        val layout = MinimapLayout.of(300, 300f, 0f, 300f, lineHeight, minSlider)

        // 300 lines in 300px is one pixel per line.
        assertEquals(200 * lineHeight - 150f, layout.scrollOffsetCenteredOn(200f), absoluteTolerance = 0.001f)

        val unsqueezed = MinimapLayout.of(30, 400f, 0f, 300f, lineHeight, minSlider)
        assertEquals(50 * lineHeight - 150f, unsqueezed.scrollOffsetCenteredOn(100f), absoluteTolerance = 0.001f)
    }

    @Test
    fun `slider and scroll offset map onto each other`() {
        val layout = MinimapLayout.of(300, 300f, 0f, 300f, lineHeight, minSlider)

        assertEquals(90 * lineHeight, layout.scrollOffsetForSliderTop(90f), absoluteTolerance = 0.001f)
        assertEquals(90f, layout.sliderTopFor(90 * lineHeight), absoluteTolerance = 0.001f)
    }

    @Test
    fun `degenerate sizes still lay out`() {
        val empty = MinimapLayout.of(0, 400f, 0f, 0f, lineHeight, minSlider)
        assertEquals(1, empty.lines)
        assertEquals(MinimapLayout.LINE_PITCH, empty.linePitch)

        val clipped = MinimapLayout.of(30, 0f, 0f, 800f, lineHeight, minSlider)
        assertEquals(0, MinimapLayout.rowCount(0f))
        assertEquals(5, clipped.lineAt(5))
        assertEquals(0f, clipped.sliderHeight)
        assertEquals(0f, clipped.sliderTop)
        assertFalse(clipped.sliderHeight.isNaN())
        assertTrue(clipped.height >= 0f)
    }
}
