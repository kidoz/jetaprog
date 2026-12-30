package su.kidoz.jetaprog.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/** Guard actual foreground and background pairs used by small desktop controls in both themes. */
class PaletteContrastTest {
    private val palettes = listOf(IntelliJColors, IntelliJLightColors)

    @Test
    fun labelsAndStatusTextRemainReadableOnRowsAndPanels() {
        for (palette in palettes) {
            with(palette) {
                val surfaces = listOf(background, surface, surfaceElevated, surfaceContainer, surfaceHover)
                val labels =
                    listOf(textPrimary, textSecondary, textMuted, textLink, accent, error, success, warning, info)
                for (fill in surfaces) {
                    for (label in labels) checkContrast(label, fill)
                }
                checkContrast(error, errorMuted)
                checkContrast(success, successMuted)
                checkContrast(warning, warningMuted)
                checkContrast(info, infoMuted)
                checkContrast(treeForegroundIgnored, treeBackground)
                checkContrast(treeForegroundIgnored, treeHoverBackground)
                for (fill in listOf(treeBackground, treeHoverBackground, tabBackgroundSelected, tabBackgroundHover)) {
                    checkContrast(vcsUntracked, fill)
                }
                checkContrast(treeForeground, treeSelectionBackground)
                checkContrast(background, warning)
            }
        }
    }

    @Test
    fun debuggerValuesRemainReadableOnThePanelAndPausedLine() {
        for (palette in palettes) {
            with(palette) {
                for (value in listOf(debugVarName, debugVarNumber, debugVarString, debugVarType)) {
                    checkContrast(value, toolWindowBackground)
                }
                checkContrast(debugPausedText, toolWindowHeader)
                checkContrast(debugRunningText, toolWindowHeader)
                for (line in listOf(editorBackground, editorCurrentLine)) {
                    checkContrast(inlineValueText, line)
                    checkContrast(inlineValueText, executionLineBackground.compositeOver(line))
                }
            }
        }
    }

    @Test
    fun buttonLabelsRemainReadableAtRestOnHoverAndDuringPress() {
        for (palette in palettes) {
            with(palette) {
                checkContrast(buttonPrimaryForeground, accent)
                checkContrast(buttonPrimaryForeground, buttonPrimaryBackground)
                checkContrast(buttonPrimaryForeground, buttonPrimaryBackgroundHover)
                checkContrast(buttonPrimaryForeground, accentPressed)
                checkContrast(buttonForeground, buttonBackground)
                checkContrast(buttonForeground, buttonBackgroundHover)
                checkContrast(buttonForeground, buttonBackgroundPressed)
                checkContrast(buttonDangerForeground, buttonDangerBackground)
                checkContrast(buttonDangerForeground, buttonDangerBackgroundHover)
                checkContrast(buttonDangerForeground, buttonDangerBackgroundPressed)
                checkContrast(textDisabled, buttonBackground, 3f)
                checkContrast(textDisabled, backgroundLighter, 3f)
            }
        }
    }

    @Test
    fun inputEdgesAndPlaceholdersRemainDistinct() {
        for (palette in palettes) {
            with(palette) {
                checkContrast(inputPlaceholder, inputBackground)
                checkContrast(inputPlaceholder, inputBackgroundHover)
                checkContrast(inputBorder, inputBackground, 3f)
                checkContrast(inputBorderHover, inputBackgroundHover, 3f)
                checkContrast(inputBorderFocused, inputBackground, 3f)
                checkContrast(error, inputBackground, 3f)
            }
        }
    }

    private fun checkContrast(
        foreground: Color,
        background: Color,
        minimum: Float = 4.5f,
    ) {
        val x = foreground.luminance() + 0.05f
        val y = background.luminance() + 0.05f
        val ratio = maxOf(x, y) / minOf(x, y)
        assertTrue(
            foreground.alpha == 1f && background.alpha == 1f && ratio >= minimum,
            "Expected opaque colors with contrast ≥ $minimum, got $ratio for $foreground on $background",
        )
    }
}
