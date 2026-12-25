package su.kidoz.jetaprog.app.image

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import java.nio.file.Files
import java.nio.file.Path

internal const val MAX_BYTES = 32 * 1024 * 1024
internal const val MAX_PIXELS = 32_000_000L
private const val MAX_SIDE = 32_768

private val formats =
    setOf(
        EncodedImageFormat.JPEG,
        EncodedImageFormat.PNG,
        EncodedImageFormat.ICO,
        EncodedImageFormat.GIF,
        EncodedImageFormat.WEBP,
        EncodedImageFormat.BMP,
    )

/** Only local files are routed by extension. The decoder verifies the actual format. */
internal fun isImageFile(name: String): Boolean {
    val extension = name.substringAfterLast('.', "")
    return extension.equals("jpg", ignoreCase = true) || formats.any { it.name.equals(extension, ignoreCase = true) }
}

/** A single decoded frame. The visible viewer owns the native pixels. */
internal class ImagePreview(
    val bitmap: ImageBitmap,
    val format: String,
    val bytes: Int,
    val origin: EncodedOrigin,
) : AutoCloseable {
    private val rotated = origin in EncodedOrigin.LEFT_TOP..EncodedOrigin.LEFT_BOTTOM
    val width = if (rotated) bitmap.height else bitmap.width
    val height = if (rotated) bitmap.width else bitmap.height

    override fun close() = bitmap.asSkiaBitmap().close()
}

internal class ImagePreviewException(
    message: String,
) : Exception(message)

// Serialize native allocations even if the user switches tabs faster than a decode can finish.
private val decoder = Dispatchers.IO.limitedParallelism(1)

internal suspend fun loadImagePreview(path: Path): ImagePreview {
    var result: ImagePreview? = null
    try {
        withContext(decoder) {
            val target = path.toRealPath()
            val bytes = readImageBytes(target)
            if (bytes.isEmpty()) throw ImagePreviewException("This file is empty.")
            if (path.toRealPath() != target) throw ImagePreviewException("File link changed while reading.")
            result = decodeImage(bytes)
        }
        return checkNotNull(result).also { result = null }
    } finally {
        // Cancellation on the way back to the UI must also release an already decoded bitmap.
        result?.close()
    }
}

private fun readImageBytes(target: Path): ByteArray {
    if (!Files.isRegularFile(target)) throw ImagePreviewException("Choose a regular image file.")
    val size = Files.size(target)
    val bytes = if (size > MAX_BYTES) null else Files.newInputStream(target).use { it.readNBytes(size.toInt() + 1) }
    if (bytes == null || bytes.size > MAX_BYTES) throw ImagePreviewException("Image exceeds the 32 MiB file limit.")
    return bytes
}

internal fun decodeImage(
    bytes: ByteArray,
    pngPixelLimit: Long? = null,
    pixelBudget: Long = MAX_PIXELS,
): ImagePreview =
    Data.makeFromBytes(bytes).use { data ->
        Codec.makeFromData(data).use { codec ->
            val format = codec.encodedImageFormat
            if (format !in formats) throw ImagePreviewException("Unsupported image format.")
            val width = codec.width
            val height = codec.height
            if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || width.toLong() * height > MAX_PIXELS) {
                throw ImagePreviewException("Image exceeds 32 megapixels or 32,768 pixels per side.")
            }
            if (width.toLong() * height > pixelBudget) {
                throw ImagePreviewException("Combined image size exceeds 32 megapixels.")
            }
            if (pngPixelLimit != null &&
                (format != EncodedImageFormat.PNG || width.toLong() * height > pngPixelLimit)
            ) {
                throw ImagePreviewException("Invalid terminal PNG.")
            }
            val bitmap = Bitmap()
            try {
                if (!bitmap.allocN32Pixels(width, height)) throw ImagePreviewException("Insufficient image memory.")
                // readPixels reports incomplete input and selects the first frame for animated files.
                codec.readPixels(bitmap)
                bitmap.setImmutable()
                ImagePreview(bitmap.asComposeImageBitmap(), format.name, bytes.size, codec.encodedOrigin)
            } catch (failure: Exception) {
                bitmap.close()
                throw failure
            }
        }
    }
