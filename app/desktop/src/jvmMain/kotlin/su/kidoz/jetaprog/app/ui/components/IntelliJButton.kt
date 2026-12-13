package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * Button style variants.
 */
public enum class ButtonStyle {
    /** Primary action button with accent color. */
    PRIMARY,

    /** Secondary action button with subtle background. */
    SECONDARY,

    /** Danger action button for destructive actions. */
    DANGER,
}

/** Desktop action with a visible edge for secondary actions and a neutral disabled state. */
@Composable
public fun IntelliJButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.SECONDARY,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val (backgroundColor, textColor) = resolveButtonColors(style, enabled, isHovered, isPressed)
    val colors = LocalIntelliJColors.current
    val secondary = style == ButtonStyle.SECONDARY
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)

    Box(
        modifier =
            modifier
                .heightIn(min = Dimensions.buttonHeight.dp)
                .clip(shape)
                .background(backgroundColor)
                .focusOutline(if (secondary) colors.inputBorderFocused else textColor, shape)
                .then(
                    when {
                        !enabled -> Modifier.border(Dimensions.dividerThickness.dp, colors.border, shape)
                        secondary -> Modifier.border(Dimensions.dividerThickness.dp, colors.inputBorder, shape)
                        else -> Modifier
                    },
                ).clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                ).padding(horizontal = Spacing.lg.dp, vertical = Spacing.sm.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = textColor,
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
            }
            Text(
                text = text,
                color = textColor,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Resolves button colors based on style and interaction state.
 */
@Composable
private fun resolveButtonColors(
    style: ButtonStyle,
    enabled: Boolean,
    isHovered: Boolean,
    isPressed: Boolean,
): Pair<Color, Color> {
    val colors = LocalIntelliJColors.current
    if (!enabled) return colors.buttonBackground to colors.textDisabled
    return when (style) {
        ButtonStyle.PRIMARY -> {
            val fill =
                when {
                    isPressed -> colors.accentPressed
                    isHovered -> colors.buttonPrimaryBackgroundHover
                    else -> colors.buttonPrimaryBackground
                }
            fill to colors.buttonPrimaryForeground
        }

        ButtonStyle.SECONDARY -> {
            val fill =
                when {
                    isPressed -> colors.buttonBackgroundPressed
                    isHovered -> colors.buttonBackgroundHover
                    else -> colors.buttonBackground
                }
            fill to colors.buttonForeground
        }

        ButtonStyle.DANGER -> {
            val fill =
                when {
                    isPressed -> colors.buttonDangerBackgroundPressed
                    isHovered -> colors.buttonDangerBackgroundHover
                    else -> colors.buttonDangerBackground
                }
            fill to colors.buttonDangerForeground
        }
    }
}
