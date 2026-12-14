package su.kidoz.jetaprog.app.agent

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.Image
import org.jetbrains.skia.SamplingMode
import su.kidoz.jetaprog.app.ui.agent.ComposerImageAttachment
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Graphics2D
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilenameFilter
import java.util.Base64
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/** Maximum raw byte size accepted for a single attached image (5 MiB). */
internal const val MAX_IMAGE_ATTACHMENT_BYTES: Int = 5 * 1024 * 1024

/** Maximum number of images attached to a single outgoing prompt. */
internal const val MAX_IMAGE_ATTACHMENTS_PER_MESSAGE: Int = 4

/** Supported image file extensions for the composer file picker. */
internal val SUPPORTED_IMAGE_EXTENSIONS: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif")

/** Allowed MIME types sent via ACP `ContentBlock.Image`. */
internal val SUPPORTED_IMAGE_MIME_TYPES: Set<String> =
    setOf("image/png", "image/jpeg", "image/webp", "image/gif")

/** Normalizes common image MIME aliases (such as `image/jpg`) and validates support. */
internal fun normalizeImageMimeType(rawMimeType: String): String? {
    val normalized =
        when (val lower = rawMimeType.trim().lowercase(Locale.US)) {
            "image/jpg" -> "image/jpeg"
            else -> lower
        }
    return normalized.takeIf { it in SUPPORTED_IMAGE_MIME_TYPES }
}

/** Maps a supported image file name to its MIME type, or null if unsupported. */
internal fun mimeTypeForImageFile(fileName: String): String? =
    when (fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> null
    }

/** Validates MIME type and byte cap, returning an encoded [ComposerImageAttachment]. */
internal fun encodeImageAttachment(
    id: String,
    label: String,
    mimeType: String,
    bytes: ByteArray,
): Result<ComposerImageAttachment> {
    val normalizedMime =
        normalizeImageMimeType(mimeType)
            ?: return Result.failure(IllegalArgumentException("Unsupported image type: $mimeType"))
    if (bytes.isEmpty()) {
        return Result.failure(IllegalArgumentException("Image file is empty."))
    }
    if (bytes.size > MAX_IMAGE_ATTACHMENT_BYTES) {
        val limitLabel = formatImageByteSize(MAX_IMAGE_ATTACHMENT_BYTES)
        return Result.failure(IllegalArgumentException("Image exceeds the $limitLabel limit."))
    }
    val cleanLabel = label.trim().ifEmpty { "Image" }
    val encoded = Base64.getEncoder().encodeToString(bytes)
    return Result.success(
        ComposerImageAttachment(
            id = id,
            label = cleanLabel,
            mimeType = normalizedMime,
            base64Data = encoded,
            byteSize = bytes.size,
        ),
    )
}

/** Reads and validates a local image file without loading oversized files into memory. */
internal fun readImageAttachmentFile(
    file: File,
    id: String = "img",
): Result<ComposerImageAttachment> {
    if (!file.isFile) {
        return Result.failure(IllegalArgumentException("Image file could not be read: ${file.name}"))
    }
    val mimeType =
        mimeTypeForImageFile(file.name)
            ?: return Result.failure(
                IllegalArgumentException("Unsupported image format. Use PNG, JPEG, WebP, or GIF."),
            )
    val size = file.length()
    if (size <= 0L) {
        return Result.failure(IllegalArgumentException("${file.name} is empty."))
    }
    if (size > MAX_IMAGE_ATTACHMENT_BYTES) {
        val limitLabel = formatImageByteSize(MAX_IMAGE_ATTACHMENT_BYTES)
        return Result.failure(IllegalArgumentException("${file.name} exceeds the $limitLabel limit."))
    }
    return runCatching { file.readBytes() }.fold(
        onSuccess = { bytes -> encodeImageAttachment(id, file.name, mimeType, bytes) },
        onFailure = { error -> Result.failure(IllegalArgumentException(error.message ?: "Could not read image.")) },
    )
}

/** Checks whether the system clipboard currently exposes an image flavor. */
internal fun clipboardHasImage(): Boolean =
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)
    }.getOrDefault(false)

/**
 * Reads an image from the system clipboard as PNG bytes.
 *
 * Returns `Result.success(null)` when the clipboard holds non-image data.
 */
internal fun readClipboardImageAttachment(id: String = "clipboard"): Result<ComposerImageAttachment?> =
    runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (!clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) return Result.success(null)
        val awtImage = clipboard.getData(DataFlavor.imageFlavor) as? java.awt.Image ?: return Result.success(null)
        val buffered = toBufferedImage(awtImage) ?: return Result.success(null)
        val bytes =
            ByteArrayOutputStream().use { out ->
                check(ImageIO.write(buffered, "png", out)) { "Could not encode clipboard image as PNG." }
                out.toByteArray()
            }
        encodeImageAttachment(id, "Clipboard image.png", "image/png", bytes).getOrThrow()
    }

/** Opens a native OS file picker filtered to supported image extensions, or returns null when cancelled. */
internal fun pickImageAttachmentFile(initialDirectory: String? = null): File? =
    runCatching {
        val dialog = FileDialog(null as Frame?, "Attach image", FileDialog.LOAD)
        initialDirectory?.takeIf { it.isNotBlank() }?.let { dialog.directory = it }
        dialog.filenameFilter = FilenameFilter { _, name -> mimeTypeForImageFile(name) != null }
        dialog.isVisible = true
        val dir = dialog.directory
        val file = dialog.file
        dialog.dispose()
        if (dir != null && file != null) File(dir, file) else null
    }.getOrNull()

// Enough for the inspector at high pixel density. The original attachment is sent unchanged.
private const val THUMBNAIL_MAX_PIXELS = 128

/** Decodes a Base64 image attachment into a Compose [ImageBitmap] thumbnail, or null if invalid. */
internal fun decodeImageThumbnail(base64Data: String): ImageBitmap? =
    runCatching {
        val bytes = Base64.getDecoder().decode(base64Data)
        Image.makeFromEncoded(bytes).use { source ->
            val scale = minOf(1.0, THUMBNAIL_MAX_PIXELS.toDouble() / maxOf(source.width, source.height))
            val thumbnail =
                ImageBitmap(
                    width = (source.width * scale).roundToInt().coerceAtLeast(1),
                    height = (source.height * scale).roundToInt().coerceAtLeast(1),
                )
            // Compose owns the small destination. Release the temporary view and encoded source
            // immediately and do not keep a full-size decoded image in Skia's cache.
            checkNotNull(thumbnail.asSkiaBitmap().peekPixels()).use { pixels ->
                check(source.scalePixels(pixels, SamplingMode.LINEAR, cache = false))
            }
            thumbnail
        }
    }.getOrNull()

/** Formats a raw byte count for compact chip labels (`840 B`, `42 KB`, `1.4 MB`). */
internal fun formatImageByteSize(bytes: Int): String =
    when {
        bytes < BYTES_PER_KB -> "$bytes B"
        bytes < BYTES_PER_MB -> "${bytes / BYTES_PER_KB} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / BYTES_PER_MB.toDouble())
    }

private fun toBufferedImage(image: java.awt.Image): BufferedImage? {
    if (image is BufferedImage) return image
    val width = image.getWidth(null)
    val height = image.getHeight(null)
    if (width <= 0 || height <= 0) return null
    val copy = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics: Graphics2D = copy.createGraphics()
    try {
        graphics.drawImage(image, 0, 0, null)
    } finally {
        graphics.dispose()
    }
    return copy
}

private const val BYTES_PER_KB: Int = 1024
private const val BYTES_PER_MB: Int = 1024 * 1024
