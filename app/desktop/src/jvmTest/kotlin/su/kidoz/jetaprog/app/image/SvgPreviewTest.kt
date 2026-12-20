package su.kidoz.jetaprog.app.image

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.unit.IntSize
import java.awt.Color
import java.nio.file.Files
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SvgPreviewTest {
    private val viewport = Size(200f, 100f)

    @Test
    fun rendersCssLocalReferencesTransparencyAndText() {
        val content =
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="100%" height="100%" viewBox="0 0 20 10">
              <style>.paint { fill: red }</style>
              <defs><rect id="tile" width="10" height="10" class="paint"/></defs>
              <use href="#tile" opacity="0.5"/>
              <text x="11" y="8" font-size="7">Hi</text>
            </svg>
            """.trimIndent()
        val svg = parseSvgPreview(content, viewport)
        assertEquals(Size(20f, 10f), svg.size)
        val region = svg.region(viewport, Offset.Zero, 10f)
        svg.render(region).asSkiaBitmap().use { pixels ->
            assertEquals(Color(255, 0, 0, 128).rgb, pixels.getColor(50, 50))
            assertEquals(0, pixels.getColor(199, 99))
            assertTrue((100 until 200).any { x -> (0 until 100).any { y -> pixels.getColor(x, y) != 0 } })
        }
    }

    @Test
    fun zoomRendersOnlyTheVisibleCrop() {
        val svg =
            parseSvgPreview(
                """<svg width="200" height="100"><rect x="100" width="100" height="100" fill="blue"/></svg>""",
                viewport,
            )
        val region = svg.region(viewport, Offset(-6300f, -3000f), 64f)
        assertEquals(IntSize(200, 100), region.size)
        svg.render(region).asSkiaBitmap().use { pixels ->
            assertEquals(0, pixels.getColor(99, 50))
            assertEquals(Color.BLUE.rgb, pixels.getColor(100, 50))
        }
        assertFailsWith<ImagePreviewException> { svg.render(region.copy(size = IntSize(5000, 5000))) }
    }

    @Test
    fun handlesMissingSizesAndRejectsBadOrExcessiveInput() {
        assertEquals(viewport, parseSvgPreview("<svg/>", viewport).size)
        assertEquals(Size(80f, 40f), parseSvgPreview("<svg width='80' viewBox='0 0 2 1'/>", viewport).size)
        val invalid =
            listOf(
                "<svg>",
                "<note/>",
                "<svg width='32769' height='1'/>",
                "<svg>" + "<g>".repeat(40) + "</g>".repeat(40) + "</svg>",
                "<svg>" + " ".repeat(2 * 1024 * 1024) + "</svg>",
            )
        for (text in invalid) {
            assertFailsWith<ImagePreviewException> { parseSvgPreview(text, viewport) }
        }
    }

    @Test
    fun ignoresEmbeddedAndExternalImagesWhilePaintingLocalShapes() {
        val png = checkNotNull(javaClass.getResourceAsStream("/icon.png")).use { it.readBytes() }
        val file = Files.createTempFile("svg-resource", ".png")
        try {
            Files.write(file, png)
            val data = Base64.getEncoder().encodeToString(png)
            val content =
                """
                <svg width="200" height="100">
                  <rect width="200" height="100" fill="red"/>
                  <image width="100" height="100" href="${file.toUri()}"/>
                  <image x="100" width="100" height="100" href="data:image/png;base64,$data"/>
                </svg>
                """.trimIndent()
            val svg = parseSvgPreview(content, viewport)
            svg.render(svg.region(viewport, Offset.Zero, 1f)).asSkiaBitmap().use { pixels ->
                assertEquals(Color.RED.rgb, pixels.getColor(50, 50))
                assertEquals(Color.RED.rgb, pixels.getColor(150, 50))
            }
        } finally {
            Files.delete(file)
        }
    }
}
