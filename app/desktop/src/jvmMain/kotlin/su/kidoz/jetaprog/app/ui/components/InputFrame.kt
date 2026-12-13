package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

/** Shared field outline. Focus changes the stroke width even when validation owns the color. */
@Composable
internal fun Modifier.inputFrame(
    enabled: Boolean,
    invalid: Boolean = false,
    expanded: Boolean = false,
): Modifier {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val active = enabled && (focused || expanded)
    val backgroundColor =
        when {
            !enabled -> colors.backgroundLighter
            hovered && !active -> colors.inputBackgroundHover
            else -> colors.inputBackground
        }
    val borderColor =
        when {
            invalid -> colors.error
            !enabled -> colors.border
            active -> colors.inputBorderFocused
            hovered -> colors.inputBorderHover
            else -> colors.inputBorder
        }
    val stroke = if (active) Dimensions.activeRule else Dimensions.dividerThickness
    return fillMaxWidth()
        .heightIn(min = Dimensions.inputHeight.dp)
        .background(backgroundColor, shape)
        .border(stroke.dp, borderColor, shape)
        .hoverable(interactions, enabled = enabled)
        .onFocusChanged { focused = it.isFocused }
}
