package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

internal enum class BreakpointMark(
    val label: String,
) {
    PREVIEW("Set"),
    ENABLED("Enabled"),
    VERIFIED("Verified"),
    UNVERIFIED("Unverified"),
    DISABLED("Disabled"),
    MUTED("Muted"),
}

internal fun BreakpointView.mark(
    live: Boolean,
    muted: Boolean,
): BreakpointMark =
    when {
        !enabled -> BreakpointMark.DISABLED
        muted -> BreakpointMark.MUTED
        !live -> BreakpointMark.ENABLED
        verified -> BreakpointMark.VERIFIED
        else -> BreakpointMark.UNVERIFIED
    }

internal fun BreakpointView.description(mark: BreakpointMark): String =
    buildString {
        append(mark.label)
        condition?.let { append(" if $it") }
        if (mark == BreakpointMark.UNVERIFIED) message?.let { append(" · $it") }
    }

/** Shared gutter and debugger symbol. Shape carries state even without color. */
@Composable
internal fun BreakpointMarker(
    mark: BreakpointMark,
    conditional: Boolean,
) {
    val colors = LocalIntelliJColors.current
    Canvas(Modifier.size(Dimensions.iconLg.dp)) {
        val radius = Dimensions.breakpointDiameter.dp.toPx() / 2
        val width = Dimensions.activeRule.dp.toPx()
        val red = colors.breakpointRed
        val gray = colors.textMuted
        val ring = Stroke(width)
        when (mark) {
            BreakpointMark.ENABLED, BreakpointMark.VERIFIED -> {
                drawCircle(red, radius)
            }

            BreakpointMark.DISABLED, BreakpointMark.MUTED -> {
                drawCircle(gray, radius - width / 2, style = ring)
                if (mark == BreakpointMark.MUTED) {
                    val diagonal = Offset(radius, -radius)
                    drawLine(gray, center - diagonal, center + diagonal, width)
                }
            }

            BreakpointMark.UNVERIFIED -> {
                drawCircle(red, radius - width / 2, style = ring)
                drawCircle(red, width / 2)
            }

            BreakpointMark.PREVIEW -> {
                val dash = PathEffect.dashPathEffect(floatArrayOf(width, width))
                drawCircle(red, radius - width / 2, style = Stroke(width, pathEffect = dash))
            }
        }
        if (conditional) {
            val top = center + Offset(radius + width, -radius)
            drawLine(colors.textPrimary, top, top + Offset(0f, radius), width)
        }
    }
}
