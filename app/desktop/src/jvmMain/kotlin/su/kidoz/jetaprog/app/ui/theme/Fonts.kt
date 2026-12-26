package su.kidoz.jetaprog.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import java.awt.GraphicsEnvironment

/** Bundled fonts keep the interface and code grids independent of the host font list. */
public object JetaProgFonts {
    public val uiFont: FontFamily by lazy {
        FontFamily(
            Font("fonts/Inter-Regular.ttf"),
            Font("fonts/Inter-Medium.ttf", weight = FontWeight.Medium),
            Font("fonts/Inter-SemiBold.ttf", weight = FontWeight.SemiBold),
            Font("fonts/Inter-Bold.ttf", weight = FontWeight.Bold),
            Font("fonts/Inter-Italic.ttf", style = FontStyle.Italic),
            Font("fonts/Inter-BoldItalic.ttf", weight = FontWeight.Bold, style = FontStyle.Italic),
        )
    }

    /**
     * JetBrains Mono font family for code editing.
     */
    public val jetBrainsMono: FontFamily by lazy {
        FontFamily(
            Font(
                resource = "fonts/JetBrainsMono-Light.ttf",
                weight = FontWeight.Light,
                style = FontStyle.Normal,
            ),
            Font(
                resource = "fonts/JetBrainsMono-Regular.ttf",
                weight = FontWeight.Normal,
                style = FontStyle.Normal,
            ),
            Font(
                resource = "fonts/JetBrainsMono-Medium.ttf",
                weight = FontWeight.Medium,
                style = FontStyle.Normal,
            ),
            Font(
                resource = "fonts/JetBrainsMono-Bold.ttf",
                weight = FontWeight.Bold,
                style = FontStyle.Normal,
            ),
            Font(
                resource = "fonts/JetBrainsMono-Italic.ttf",
                weight = FontWeight.Normal,
                style = FontStyle.Italic,
            ),
            Font(
                resource = "fonts/JetBrainsMono-BoldItalic.ttf",
                weight = FontWeight.Bold,
                style = FontStyle.Italic,
            ),
        )
    }

    /**
     * Default code font - JetBrains Mono.
     */
    public val codeFont: FontFamily
        get() = jetBrainsMono

    // Resolve only the requested family, especially the larger Iosevka resource.
    internal val editorFamilies: Map<String, Lazy<FontFamily>> =
        mapOf(
            AppearanceSettings.DEFAULT_FONT_FAMILY to lazy { codeFont },
            "Iosevka" to lazy { FontFamily(Font("fonts/Iosevka-Regular.ttf")) },
            "Fira Code" to
                lazy {
                    FontFamily(
                        Font("fonts/FiraCode-Regular.ttf"),
                        Font("fonts/FiraCode-Bold.ttf", weight = FontWeight.Bold),
                    )
                },
        )
}

/**
 * Provides the code font family for composables.
 */
@Composable
public fun codeFont(): FontFamily = JetaProgFonts.codeFont

internal val LocalAppearance = compositionLocalOf { AppearanceSettings.DEFAULT }

// Skiko parses bare four-character tags. Quoted CSS tags are silently ignored.
internal val AppearanceSettings.ligatureFeatures: String
    get() = if (fontLigatures) "liga 1, calt 1" else "liga 0, calt 0"

internal val editorFontNames by lazy {
    val installed = GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
    JetaProgFonts.editorFamilies.keys.toList() +
        listOf("Source Code Pro", "Consolas", "Monaco", "Menlo", "Ubuntu Mono", "Roboto Mono")
            .filter { it in installed }
}

/** Snap the common glyph and overlay grid once, including at fractional display scales. */
@Composable
@OptIn(ExperimentalTextApi::class)
internal fun editorTextStyle(settings: AppearanceSettings = LocalAppearance.current): TextStyle {
    val density = LocalDensity.current
    return remember(settings, density) {
        val size = settings.fontSize.coerceIn(8, 72)
        val height = (size * settings.lineHeight.coerceIn(1f, 3f)).sp
        val name = settings.fontFamily
        val family =
            JetaProgFonts.editorFamilies[name]?.value
                ?: if (name in editorFontNames) FontFamily(name) else JetaProgFonts.codeFont
        TextStyle(
            fontFamily = family,
            fontFeatureSettings = settings.ligatureFeatures,
            fontSize = size.sp,
            lineHeight = with(density) { height.roundToPx().toSp() },
            // Gutter, text, caret and overlays use the same untrimmed first and last row.
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
    }
}
