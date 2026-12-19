package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

internal enum class BreakpointMark(
    val label: String,
) {
    PREVIEW("Set"),
    ENABLED("Enabled"),
    WAITING("Waiting"),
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
        dependsOn != null && (!live || !activated) -> BreakpointMark.WAITING
        !live -> BreakpointMark.ENABLED
        verified -> BreakpointMark.VERIFIED
        else -> BreakpointMark.UNVERIFIED
    }

internal fun String.hitCountError(): String? {
    val input = trim()
    if (input.isEmpty() || (input.all { it in '0'..'9' } && (input.toIntOrNull() ?: 0) > 0)) return null
    return "Enter a whole number from 1 to 2,147,483,647"
}

internal fun BreakpointView.dependencyLabel(markers: List<BreakpointView>): String? =
    dependsOn?.let {
        val trigger = trigger(markers) ?: return "Missing trigger"
        "After " + trigger.where + if (trigger.enabled) "" else " (disabled)"
    }

internal fun BreakpointView.description(
    mark: BreakpointMark,
    markers: List<BreakpointView>,
    showDependency: Boolean = true,
): String =
    buildString {
        append(mark.label)
        if (showDependency) dependencyLabel(markers)?.let { append(" · $it") }
        logMessage?.let { append(" logpoint · $it") }
        if (temporary) append(" temporary breakpoint")
        condition?.let { append(" if $it") }
        hitCount?.let { append(" · Hit count $it") }
        if (temporary) append(if (hitCount == null) " · Removed on first hit" else " · Removed after pause")
        if (mark == BreakpointMark.UNVERIFIED) message?.let { append(" · $it") }
    }

/** Shared gutter and debugger symbol. Shape carries state even without color. */
@Composable
internal fun BreakpointMarker(
    mark: BreakpointMark,
    conditional: Boolean,
    logpoint: Boolean = false,
    temporary: Boolean = false,
    counted: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    Canvas(Modifier.size(Dimensions.iconLg.dp)) {
        val radius = Dimensions.breakpointDiameter.dp.toPx() / 2
        val width = Dimensions.activeRule.dp.toPx()
        val red = colors.breakpointRed
        val gray = colors.textMuted
        val ring = Stroke(width)
        if (logpoint) {
            val inactive = mark == BreakpointMark.MUTED || mark == BreakpointMark.DISABLED
            val color = if (inactive) gray else colors.logpointOrange
            val outline = inactive || mark == BreakpointMark.UNVERIFIED
            val diamond =
                Path().apply {
                    moveTo(center.x, center.y - radius)
                    lineTo(center.x + radius, center.y)
                    lineTo(center.x, center.y + radius)
                    lineTo(center.x - radius, center.y)
                    close()
                }
            drawPath(diamond, color, style = if (outline) ring else Fill)
            if (mark == BreakpointMark.UNVERIFIED) drawCircle(color, width / 2)
            if (mark == BreakpointMark.MUTED) {
                val diagonal = Offset(radius, -radius)
                drawLine(gray, center - diagonal, center + diagonal, width)
            }
            return@Canvas
        }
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

            BreakpointMark.WAITING -> {
                drawCircle(red, radius - width / 2, style = ring)
                val half = radius / 3
                for (direction in -1..1 step 2) {
                    val bar = center + Offset(direction * half, 0f)
                    drawLine(red, bar - Offset(0f, half), bar + Offset(0f, half), width / 2)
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
        if (counted) {
            val badge = center - Offset(radius, radius)
            val extent = radius - width / 2
            drawCircle(colors.editorBackground, radius, badge)
            for (direction in -1..1 step 2) {
                val gap = direction * extent * 0.4f
                val x = Offset(extent, 0f)
                val y = Offset(0f, extent)
                val horizontal = badge + Offset(0f, gap)
                val vertical = badge + Offset(gap, 0f)
                drawLine(colors.textPrimary, horizontal - x, horizontal + x, width / 2)
                drawLine(colors.textPrimary, vertical - y, vertical + y, width / 2)
            }
        }
        if (temporary) {
            val badge = center + Offset(radius, radius)
            val face = radius - width / 2
            val hand = face * 0.7f
            drawCircle(colors.editorBackground, face + width / 2, badge)
            drawCircle(colors.textPrimary, face, badge)
            drawLine(colors.editorBackground, badge, badge - Offset(0f, hand), width / 2)
            drawLine(colors.editorBackground, badge, badge + Offset(hand, 0f), width / 2)
        }
        if (conditional) {
            val top = center + Offset(radius + width, -radius)
            drawLine(colors.textPrimary, top, top + Offset(0f, radius), width)
        }
    }
}
