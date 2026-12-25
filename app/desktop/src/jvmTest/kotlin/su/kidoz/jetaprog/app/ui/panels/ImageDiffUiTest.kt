package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.image.ImageComparison
import su.kidoz.jetaprog.app.image.ImageSide
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ImageDiffUiTest {
    @Test
    fun compareDifferentSizesAndZoomInBothLayouts() {
        val root = Files.createTempDirectory("diff-ui").toFile()
        try {
            val sides =
                listOf("Before", "After").mapIndexed { index, name ->
                    val bitmap = BufferedImage(120 + index * 40, 80, BufferedImage.TYPE_INT_ARGB)
                    val g = bitmap.createGraphics()
                    g.color = java.awt.Color.BLUE
                    g.fillOval(10, 10, 72 + index * 32, 60)
                    g.dispose()
                    ImageIO.write(bitmap, "png", root.resolve("$name.png"))
                    ImageSide(name, "$name.png", null)
                }
            val comparison = ImageComparison(root.path, sides)
            for (dark in listOf(true, false)) {
                runComposeUiTest {
                    setContent {
                        JetaProgTheme(darkTheme = dark) {
                            Box(Modifier.size(if (dark) 760.dp else 400.dp, 460.dp)) {
                                ImageDiff(comparison, 1, false)
                            }
                        }
                    }
                    waitUntil(timeoutMillis = 5000) {
                        onAllNodes(hasText("Before · 120", substring = true)).fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithText("After · 160", substring = true).assertIsDisplayed()
                    onNodeWithText("1:1").performClick()
                    onAllNodes(isRoot())[0].saveUiArtifacts("image-diff-$dark")
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
