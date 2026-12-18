package su.kidoz.jetaprog.app.ui.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class IdeTypographyUiTest {
    @Test
    fun editorFamiliesKeepAFixedGridAndDoNotChangeInterfaceText() =
        runComposeUiTest {
            val face = mutableStateOf(AppearanceSettings.DEFAULT_FONT_FAMILY)
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalAppearance provides AppearanceSettings(fontFamily = face.value)) {
                        val style = editorTextStyle()
                        assertEquals(JetaProgFonts.uiFont, MaterialTheme.typography.bodyLarge.fontFamily)
                        assertEquals(13.sp, MaterialTheme.typography.bodyLarge.fontSize)
                        assertEquals(14.sp, style.fontSize)
                        assertEquals(21.sp, style.lineHeight)
                        Column {
                            Text("iiiiiiiiii")
                            Text("WWWWWWWWWW")
                            Text("iiiiiiiiiiii", style = style)
                            Text("WWWWWWWWWWWW", style = style)
                        }
                    }
                }
            }

            fun width(text: String) = onNodeWithText(text).fetchSemanticsNode().boundsInRoot.width
            val label = width("iiiiiiiiii")
            assertTrue(label < width("WWWWWWWWWW"))
            val baseline = width("iiiiiiiiiiii")
            for (name in listOf("JetBrains Mono", "Iosevka", "Fira Code", "Missing family")) {
                if (name != "Missing family") assertTrue(name in editorFontNames)
                face.value = name
                waitForIdle()
                assertEquals(label, width("iiiiiiiiii"))
                val cells = width("iiiiiiiiiiii")
                assertEquals(cells, width("WWWWWWWWWWWW"), name)
                when (name) {
                    "Iosevka" -> assertTrue(cells < baseline)
                    "Missing family" -> assertEquals(baseline, cells)
                }
            }
        }

    @Test
    fun ligatureSwitchChangesOperatorGlyphsWithoutChangingTextOrAdvance() =
        runComposeUiTest {
            val enabled = mutableStateOf(false)
            val sample = "!= === -> =>"
            setContent {
                JetaProgTheme {
                    Text(
                        sample,
                        style = editorTextStyle(AppearanceSettings(fontSize = 20, fontLigatures = enabled.value)),
                    )
                }
            }

            fun pixels(): IntArray {
                val image = onNodeWithText(sample).captureToImage()
                return IntArray(image.width * image.height).also { image.readPixels(it) }
            }
            val plain = pixels()
            enabled.value = true
            waitForIdle()
            val joined = pixels()
            assertEquals(plain.size, joined.size)
            assertFalse(plain.contentEquals(joined))
        }
}
