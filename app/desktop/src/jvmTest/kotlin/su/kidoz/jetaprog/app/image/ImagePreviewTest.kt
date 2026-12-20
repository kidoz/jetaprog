package su.kidoz.jetaprog.app.image

import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.Image
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.HexFormat
import java.util.zip.CRC32
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImagePreviewTest {
    private fun sample(format: String): ByteArray =
        ByteArrayOutputStream().use { output ->
            val type = if (format == "PNG") BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB
            val image = BufferedImage(48, 24, type)
            image.setRGB(1, 1, 0x80ff0000.toInt())
            check(ImageIO.write(image, format, output))
            output.toByteArray()
        }

    @Test
    fun readsPixelsForEverySupportedFormat() =
        runBlocking {
            val file = Files.createTempFile("preview", ".jpg")
            try {
                val png = sample("PNG")
                val webp =
                    Image.makeFromEncoded(png).use { image ->
                        checkNotNull(image.encodeToData(EncodedImageFormat.WEBP)).use { it.bytes }
                    }
                val icon =
                    ByteBuffer
                        .allocate(22 + png.size)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .putShort(0)
                        .putShort(1)
                        .putShort(1)
                        .put(48)
                        .put(24)
                        .putShort(0)
                        .putShort(1)
                        .putShort(32)
                        .putInt(png.size)
                        .putInt(22)
                        .put(png)
                        .array()
                for (format in listOf("BMP", "GIF", "JPEG", "PNG", "WEBP", "ICO")) {
                    assertTrue(isImageFile("photo.$format"))
                    val bytes =
                        when (format) {
                            "WEBP" -> webp
                            "ICO" -> icon
                            "PNG" -> png
                            else -> sample(format)
                        }
                    Files.write(file, bytes)
                    loadImagePreview(file).use { image ->
                        assertEquals(format, image.format)
                        assertEquals(48, image.width)
                        assertEquals(24, image.height)
                        assertEquals(bytes.size, image.bytes)
                        if (format == "PNG" || format == "ICO") {
                            assertEquals(0x80ff0000.toInt(), image.bitmap.asSkiaBitmap().getColor(1, 1))
                        }
                    }
                }
                assertTrue(isImageFile("cat.JPG"))
                assertFalse(isImageFile("image.png.txt"))
                assertFalse(isImageFile("drawing.svg"))
            } finally {
                Files.delete(file)
            }
        }

    @Test
    fun jpegOrientationSwapsDisplayedDimensions() =
        runBlocking {
            val file = Files.createTempFile("oriented", ".jpg")
            try {
                val jpeg = sample("JPEG")
                // APP1 with a little-endian TIFF orientation tag set to 6 (90 degrees clockwise).
                val exif =
                    HexFormat.of().parseHex(
                        "ffe1002245786966000049492a0008000000010012010300010000000600000000000000",
                    )
                Files.write(file, jpeg.copyOf(2) + exif + jpeg.copyOfRange(2, jpeg.size))
                loadImagePreview(file).use { image ->
                    assertEquals(EncodedOrigin.RIGHT_TOP, image.origin)
                    assertEquals(24, image.width)
                    assertEquals(48, image.height)
                }
            } finally {
                Files.delete(file)
            }
        }

    @Test
    fun refusesIncompleteInputAndOversizedImages() =
        runBlocking {
            val file = Files.createTempFile("bad-image", ".png")
            try {
                val png = sample("PNG")
                Files.write(file, png.copyOf(50))
                assertFailsWith<IllegalArgumentException> { loadImagePreview(file) }

                // Alter just the header so the decoder must reject the area before allocating pixels.
                val header = ByteBuffer.wrap(png)
                header.putInt(16, 10_000)
                header.putInt(20, 10_000)
                header.putInt(29, CRC32().apply { update(png, 12, 17) }.value.toInt())
                Files.write(file, png)
                val dimensions = assertFailsWith<ImagePreviewException> { loadImagePreview(file) }
                assertTrue(dimensions.message.orEmpty().contains("megapixels"))

                RandomAccessFile(file.toFile(), "rw").use { it.setLength(32 * 1024 * 1024L + 1) }
                val length = assertFailsWith<ImagePreviewException> { loadImagePreview(file) }
                assertTrue(length.message.orEmpty().contains("MiB"))
            } finally {
                Files.delete(file)
            }
        }
}
