package su.kidoz.jetaprog.app.image

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import com.github.weisj.jsvg.SVGDocument
import com.github.weisj.jsvg.parser.DocumentLimits
import com.github.weisj.jsvg.parser.LoaderContext
import com.github.weisj.jsvg.parser.SVGLoader
import com.github.weisj.jsvg.parser.XMLInput
import com.github.weisj.jsvg.parser.resources.ResourcePolicy
import com.github.weisj.jsvg.view.ViewBox
import kotlinx.coroutines.Dispatchers
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val MAX_SOURCE_BYTES = 2 * 1024 * 1024
private const val MAX_SIDE = 32_768
private const val MAX_RENDER_PIXELS = 8_388_608L

// One Java2D surface and its Compose copy can coexist during conversion.
internal val svgRenderer = Dispatchers.Default.limitedParallelism(1)

/** A visible region in device pixels. [origin] locates the document relative to the cropped bitmap. */
internal data class SvgRegion(
    val size: IntSize,
    val origin: Offset,
    val zoom: Float,
)

/** Only the visible editor owns the parsed document. All rendering runs on [svgRenderer]. */
internal class SvgPreview(
    private val document: SVGDocument,
    val size: Size,
) {
    fun region(
        viewport: Size,
        position: Offset,
        zoom: Float,
    ): SvgRegion {
        val width = minOf(viewport.width, position.x + size.width * zoom) - maxOf(position.x, 0f)
        val height = minOf(viewport.height, position.y + size.height * zoom) - maxOf(position.y, 0f)
        return SvgRegion(
            IntSize(ceil(width).roundToInt().coerceAtLeast(1), ceil(height).roundToInt().coerceAtLeast(1)),
            Offset(minOf(position.x, 0f), minOf(position.y, 0f)),
            zoom,
        )
    }

    fun render(region: SvgRegion): ImageBitmap {
        val (width, height) = region.size
        if (width > MAX_SIDE || height > MAX_SIDE || width.toLong() * height > MAX_RENDER_PIXELS) {
            throw ImagePreviewException("SVG preview is too large. Zoom out or choose Fit.")
        }
        val bitmap = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE)
        val graphics = bitmap.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.clipRect(0, 0, width, height)
            graphics.translate(region.origin.x.toDouble(), region.origin.y.toDouble())
            graphics.scale(region.zoom.toDouble(), region.zoom.toDouble())
            document.render(null, graphics, ViewBox(size.width, size.height))
        } finally {
            graphics.dispose()
        }
        return bitmap.toComposeImageBitmap()
    }
}

/** Parse the live buffer as characters, independent of any encoding declaration or file location. */
internal fun parseSvgPreview(
    content: String,
    viewport: Size,
): SvgPreview {
    val input = svgInput(content)
    var absoluteWidth = false
    var absoluteHeight = false
    var hasViewBox = false
    val context =
        LoaderContext
            .builder()
            .externalResourcePolicy(ResourcePolicy.DENY_ALL)
            .resourceLoader { _, _ -> null }
            .documentLimits(DocumentLimits.DEFAULT)
            .preProcessor { root ->
                absoluteWidth = root.attribute("width")?.trim()?.endsWith('%') == false
                absoluteHeight = root.attribute("height")?.trim()?.endsWith('%') == false
                hasViewBox = root.attribute("viewBox") != null
            }.build()
    val document =
        SVGLoader().load(input, null, context)
            ?: throw ImagePreviewException("Cannot preview this SVG. Check the XML and drawing complexity.")
    val intrinsic = document.size()
    val box = document.viewBox()
    val ratio = box.width / box.height
    val size =
        when {
            absoluteWidth && absoluteHeight -> {
                Size(intrinsic.width, intrinsic.height)
            }

            !hasViewBox -> {
                Size(
                    if (absoluteWidth) intrinsic.width else viewport.width,
                    if (absoluteHeight) intrinsic.height else viewport.height,
                )
            }

            absoluteWidth -> {
                Size(intrinsic.width, intrinsic.width / ratio)
            }

            absoluteHeight -> {
                Size(intrinsic.height * ratio, intrinsic.height)
            }

            else -> {
                Size(box.width, box.height)
            }
        }
    if (size.width !in 0f..MAX_SIDE.toFloat() || size.height !in 0f..MAX_SIDE.toFloat() || size.isEmpty()) {
        throw ImagePreviewException("SVG dimensions must be positive and at most 32,768 pixels per side.")
    }
    return SvgPreview(document, size)
}

private fun svgInput(content: String): XMLInput {
    if (content.length > MAX_SOURCE_BYTES || content.encodeToByteArray().size > MAX_SOURCE_BYTES) {
        throw ImagePreviewException("SVG source exceeds the 2 MiB preview limit.")
    }
    val factory =
        XMLInputFactory.newDefaultFactory().apply {
            setProperty(XMLInputFactory.SUPPORT_DTD, false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setProperty("jdk.xml.maxElementDepth", DocumentLimits.DEFAULT.maxNestingDepth())
        }
    return XMLInput { factory.createXMLEventReader(StringReader(content.removePrefix("\uFEFF"))) }
}
