package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Checkbox with a single focus and toggle target spanning the control and label. */
@Composable
public fun IntelliJCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    accessibleLabel: String? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)

    val colors = LocalIntelliJColors.current
    val backgroundColor =
        when {
            !enabled && checked -> colors.textDisabled
            !enabled -> colors.backgroundLighter
            checked && isHovered -> colors.accentHover
            checked -> colors.accent
            isHovered -> colors.inputBackgroundHover
            else -> colors.inputBackground
        }
    val borderColor =
        when {
            checked -> backgroundColor
            !enabled -> colors.border
            isHovered -> colors.inputBorderHover
            else -> colors.inputBorder
        }

    Row(
        modifier =
            modifier
                .focusOutline()
                .hoverable(interactionSource, enabled = enabled)
                .semantics { accessibleLabel?.let { contentDescription = it } }
                .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
                .padding(vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Checkbox box
        Box(
            modifier =
                Modifier
                    .size(Dimensions.iconLg.dp)
                    .clip(shape)
                    .background(backgroundColor)
                    .border(
                        width = Dimensions.dividerThickness.dp,
                        color = borderColor,
                        shape = shape,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = colors.buttonPrimaryForeground,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
        }

        // Label
        label?.let {
            Text(
                text = it,
                color = if (enabled) colors.textPrimary else colors.textDisabled,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = Spacing.sm.dp),
            )
        }
    }
}
