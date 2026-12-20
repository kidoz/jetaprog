package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.terminal.codexUpload
import su.kidoz.jetaprog.app.terminal.kittyCommand
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TerminalImagesUiTest {
    @Test
    fun previewsPaintInBothThemesAndDisappearWhenRemoved() =
        runComposeUiTest {
            val terminal = TerminalEmulator()
            val image = BufferedImage(24, 12, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until image.height) {
                for (x in 0 until image.width) image.setRGB(x, y, java.awt.Color.MAGENTA.rgb)
            }
            val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
            val command = codexUpload(png, columns = 16, rows = 5)
            val frame = mutableStateOf(terminal.accept("Preview\u001b[2;5H$command\u001b[8;1Hdone"))
            val dark = mutableStateOf(true)
            val filter = mutableStateOf("")
            setContent {
                val snapshot = frame.value
                val tab =
                    TerminalTab(
                        1,
                        "Shell",
                        ".",
                        snapshot.lines,
                        snapshot.styledLines,
                        isCursorVisible = false,
                        images = snapshot.images,
                    )
                JetaProgTheme(darkTheme = dark.value) {
                    TerminalPanel(TerminalState(listOf(tab), 0, searchQuery = filter.value), {}, embedded = true)
                }
            }

            fun previewSize(): Pair<Int, Int> {
                val pixels = onRoot().captureToImage().toPixelMap()
                var width = 0
                var height = 0
                for (y in 0 until pixels.height) {
                    var count = 0
                    for (x in 0 until pixels.width) {
                        val pixel = pixels[x, y]
                        if (pixel.red > 0.95f && pixel.blue > 0.95f && pixel.green < 0.05f) count++
                    }
                    width = maxOf(width, count)
                    if (count > 0) height++
                }
                return width to height
            }

            waitUntil(timeoutMillis = 5000) { previewSize().first > 50 }
            val (width, height) = previewSize()
            assertTrue(kotlin.math.abs(width - height * 2) <= 1)
            onRoot().saveUiArtifacts("terminal-image-dark")
            runOnIdle { dark.value = false }
            assertEquals(width to height, previewSize())
            onRoot().saveUiArtifacts("terminal-image-light")
            runOnIdle { filter.value = "done" }
            assertEquals(0 to 0, previewSize())
            runOnIdle { filter.value = "" }
            waitUntil(timeoutMillis = 5000) { previewSize().first == width }
            runOnIdle { frame.value = terminal.accept(kittyCommand("a=d,d=I,i=49408,q=2")) }
            assertEquals(0 to 0, previewSize())
        }
}
