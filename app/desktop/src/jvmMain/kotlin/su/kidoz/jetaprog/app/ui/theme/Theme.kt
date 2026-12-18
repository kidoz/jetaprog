package su.kidoz.jetaprog.app.ui.theme

import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuRepresentation
import su.kidoz.jetaprog.app.ui.dialogs.ModalFocusHost

// Material slots are derived from the design tokens so any Material component that
// falls back to the colorScheme (menus, dialogs, tonal surfaces) stays on-palette
// instead of picking up the purple-tinted M3 baseline.
private val DarkColorScheme =
    darkColorScheme(
        primary = IntelliJColors.accent,
        onPrimary = IntelliJColors.buttonPrimaryForeground,
        primaryContainer = IntelliJColors.accentSubtle,
        onPrimaryContainer = IntelliJColors.textPrimary,
        secondary = IntelliJColors.accentMuted,
        onSecondary = IntelliJColors.textPrimary,
        tertiary = IntelliJColors.brandGradientEnd,
        onTertiary = IntelliJColors.buttonPrimaryForeground,
        background = IntelliJColors.background,
        onBackground = IntelliJColors.textPrimary,
        surface = IntelliJColors.surface,
        onSurface = IntelliJColors.textPrimary,
        surfaceVariant = IntelliJColors.surfaceElevated,
        onSurfaceVariant = IntelliJColors.textSecondary,
        surfaceContainerLowest = IntelliJColors.backgroundDarker,
        surfaceContainerLow = IntelliJColors.surface,
        surfaceContainer = IntelliJColors.surfaceElevated,
        surfaceContainerHigh = IntelliJColors.surfaceContainer,
        surfaceContainerHighest = IntelliJColors.surfaceHover,
        surfaceTint = Color.Transparent,
        outline = IntelliJColors.border,
        outlineVariant = IntelliJColors.divider,
        error = IntelliJColors.error,
        onError = IntelliJColors.textInverse,
        errorContainer = IntelliJColors.errorMuted,
        onErrorContainer = IntelliJColors.error,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = IntelliJLightColors.accent,
        onPrimary = IntelliJLightColors.buttonPrimaryForeground,
        primaryContainer = IntelliJLightColors.accentSubtle,
        onPrimaryContainer = IntelliJLightColors.textPrimary,
        secondary = IntelliJLightColors.accentMuted,
        onSecondary = IntelliJLightColors.textPrimary,
        tertiary = IntelliJLightColors.brandGradientEnd,
        onTertiary = IntelliJLightColors.buttonPrimaryForeground,
        background = IntelliJLightColors.background,
        onBackground = IntelliJLightColors.textPrimary,
        surface = IntelliJLightColors.surface,
        onSurface = IntelliJLightColors.textPrimary,
        surfaceVariant = IntelliJLightColors.surfaceElevated,
        onSurfaceVariant = IntelliJLightColors.textSecondary,
        surfaceContainerLowest = IntelliJLightColors.backgroundDarker,
        surfaceContainerLow = IntelliJLightColors.surface,
        surfaceContainer = IntelliJLightColors.surfaceElevated,
        surfaceContainerHigh = IntelliJLightColors.surfaceContainer,
        surfaceContainerHighest = IntelliJLightColors.surfaceHover,
        surfaceTint = Color.Transparent,
        outline = IntelliJLightColors.border,
        outlineVariant = IntelliJLightColors.divider,
        error = IntelliJLightColors.error,
        onError = IntelliJLightColors.buttonDangerForeground,
        errorContainer = IntelliJLightColors.errorMuted,
        onErrorContainer = IntelliJLightColors.error,
    )

// Set the family on every Material role. Text without a style inherits bodyLarge.
@Suppress("MagicNumber")
private val JetaProgTypography: Typography by lazy {
    val ui = JetaProgFonts.uiFont
    val base = Typography()
    val body = base.bodyLarge.copy(fontFamily = ui, fontSize = 13.sp, lineHeight = 20.sp, letterSpacing = 0.sp)
    val secondary = body.copy(fontSize = 12.sp, lineHeight = 18.sp)
    val label = body.copy(fontWeight = FontWeight.Medium, lineHeight = 18.sp)
    Typography(
        displayLarge = base.displayLarge.copy(fontFamily = ui),
        displayMedium = base.displayMedium.copy(fontFamily = ui),
        displaySmall = base.displaySmall.copy(fontFamily = ui),
        headlineLarge = base.headlineLarge.copy(fontFamily = ui),
        headlineMedium = base.headlineMedium.copy(fontFamily = ui),
        headlineSmall = base.headlineSmall.copy(fontFamily = ui),
        titleLarge = body.copy(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = body.copy(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = body.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = body,
        bodyMedium = secondary,
        bodySmall = secondary.copy(lineHeight = 16.sp),
        labelLarge = label,
        labelMedium = label.copy(fontSize = 12.sp, lineHeight = 16.sp),
        labelSmall = label.copy(fontSize = 11.sp, lineHeight = 14.sp),
    )
}

// Thin flat scrollbars on the active palette; the Compose Desktop default is a
// black-alpha thumb that is nearly invisible on the dark surfaces.
@Composable
private fun jetaProgScrollbarStyle(palette: IntelliJPalette): ScrollbarStyle =
    ScrollbarStyle(
        minimalHeight = 16.dp,
        thickness = 8.dp,
        shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
        hoverDurationMillis = 120,
        unhoverColor = palette.scrollbarThumb,
        hoverColor = palette.scrollbarThumbHover,
    )

/**
 * JetaProg IDE theme.
 *
 * Supplies a Material color scheme derived from the design tokens, publishes
 * the active [IntelliJPalette] through [LocalIntelliJColors] so custom
 * composables render on-palette, uses Inter for the interface,
 * styles desktop scrollbars from the scrollbar tokens, and draws every context
 * menu, the text fields' included, on the popup chrome.
 */
@Composable
public fun JetaProgTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    uiScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val palette = if (darkTheme) IntelliJColors else IntelliJLightColors

    val display = LocalDensity.current
    val scaled = Density(display.density * uiScale.coerceIn(0.75f, 2f), display.fontScale)
    CompositionLocalProvider(
        LocalDensity provides scaled,
        LocalIntelliJColors provides palette,
        LocalScrollbarStyle provides jetaProgScrollbarStyle(palette),
        LocalContextMenuRepresentation provides IdeContextMenuRepresentation,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = JetaProgTypography,
            content = { ModalFocusHost(content) },
        )
    }
}
