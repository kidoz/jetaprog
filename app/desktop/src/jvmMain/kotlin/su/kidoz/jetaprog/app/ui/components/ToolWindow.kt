package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupPositionProvider
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * IntelliJ-style tool window container.
 */
@Composable
public fun ToolWindow(
    title: String,
    isVisible: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actions: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    if (!isVisible) return

    Column(
        modifier = modifier.background(LocalIntelliJColors.current.toolWindowBackground),
    ) {
        ToolWindowHeaderContent(title, modifier = Modifier, icon = icon) {
            actions()
            ToolWindowButton(Icons.Default.Remove, onClose, "Hide")
        }

        // Border
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.dividerThickness.dp)
                    .background(LocalIntelliJColors.current.toolWindowBorder),
        )

        // Content
        Box(modifier = Modifier.background(LocalIntelliJColors.current.toolWindowBackground)) {
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolWindowTooltip(
    text: String,
    beside: Boolean = false,
    enabled: Boolean = true,
    positionProvider: PopupPositionProvider? = null,
    tooltipModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val tooltip = rememberTooltipState()
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, enabled) {
        if (!enabled) {
            tooltip.dismiss()
        } else if (focused) {
            tooltip.show()
        }
    }
    val side = if (beside) TooltipAnchorPosition.End else TooltipAnchorPosition.Above
    TooltipBox(
        positionProvider = positionProvider ?: TooltipDefaults.rememberTooltipPositionProvider(side),
        modifier = Modifier.onFocusChanged { focused = it.hasFocus }.focusGroup(),
        focusable = false,
        enableUserInput = enabled,
        tooltip = {
            PlainTooltip(
                modifier = tooltipModifier,
                shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                containerColor = colors.popupBackground,
                contentColor = colors.textPrimary,
            ) {
                Text(text = text, style = MaterialTheme.typography.labelMedium)
            }
        },
        state = tooltip,
        content = content,
    )
}

/** Consistent title and trailing actions for docked panels. */
@Composable
public fun ToolWindowHeader(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    ToolWindowHeaderContent(title, modifier, icon = null, actions = actions)
}

@Composable
private fun ToolWindowHeaderContent(
    title: String,
    modifier: Modifier,
    icon: ImageVector?,
    actions: @Composable () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(colors.toolWindowHeader)
                .padding(start = Spacing.md.dp, end = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
    ) {
        icon?.let { Icon(it, null, Modifier.size(Dimensions.iconMd.dp), tint = colors.iconDefault) }
        Text(
            text = title,
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

/**
 * Compact, keyboard-focusable action with a descriptive tooltip.
 * [tooltipText] can include a shortcut while keeping the accessible name stable.
 * Set [showTooltip] to false while an attached menu is open.
 */
@Composable
public fun ToolWindowButton(
    icon: ImageVector,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalIntelliJColors.current.iconDefault,
    showTooltip: Boolean = true,
    tooltipText: String = contentDescription,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val colors = LocalIntelliJColors.current
    ToolWindowTooltip(tooltipText, enabled = showTooltip) {
        Box(
            modifier =
                modifier
                    .size(Dimensions.compactActionSize.dp)
                    .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                    .background(if (isHovered && enabled) colors.buttonBackgroundHover else Color.Transparent)
                    .hoverable(interactionSource)
                    .focusOutline()
                    .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else colors.textDisabled,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
        }
    }
}

/**
 * Tree node for file explorer.
 */
@Composable
public fun TreeNode(
    text: String,
    isExpanded: Boolean = false,
    isSelected: Boolean = false,
    hasChildren: Boolean = false,
    icon: @Composable (() -> Unit)? = null,
    indent: Int = 0,
    onClick: () -> Unit = {},
    onExpand: () -> Unit = {},
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val backgroundColor =
        when {
            isSelected -> LocalIntelliJColors.current.treeSelectionBackground
            isHovered -> LocalIntelliJColors.current.treeSelectionBackground.copy(alpha = 0.5f)
            else -> Color.Transparent
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(22.dp)
                .background(backgroundColor)
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(start = (16 + indent * 16).dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Expand/Collapse icon
        if (hasChildren) {
            Icon(
                imageVector =
                    if (isExpanded) {
                        Icons.Default.ExpandMore
                    } else {
                        Icons.Default.ChevronRight
                    },
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                tint = LocalIntelliJColors.current.textSecondary,
                modifier =
                    Modifier
                        .size(16.dp)
                        .clickable(onClick = onExpand),
            )
        } else {
            Box(modifier = Modifier.size(16.dp))
        }

        // Icon
        icon?.let {
            Box(modifier = Modifier.padding(horizontal = 4.dp)) {
                it()
            }
        }

        // Text
        Text(
            text = text,
            color = LocalIntelliJColors.current.treeForeground,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

/**
 * Horizontal splitter/divider.
 */
@Composable
public fun HorizontalSplitter(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(thickness)
                .background(LocalIntelliJColors.current.divider),
    )
}

/**
 * Vertical splitter/divider.
 */
@Composable
public fun VerticalSplitter(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
) {
    Box(
        modifier =
            modifier
                .width(thickness)
                .background(LocalIntelliJColors.current.divider),
    )
}

/** Keep the filename suffix visible and let the enclosing row own clicks and selection. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ToolWindowPath(
    path: String,
    parent: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val style = TextStyle(fontFamily = JetaProgFonts.uiFont, fontSize = fontSize)
    val measurer = rememberTextMeasurer()
    val name = path.trimEnd('/').substringAfterLast('/')
    TooltipArea(
        modifier = modifier,
        tooltip = {
            Text(
                path,
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                fontSize = 12.sp,
                modifier = Modifier.popupChrome().padding(Spacing.sm.dp),
            )
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().semantics { contentDescription = path }) {
            val width = constraints.maxWidth
            val label =
                remember(name, style, measurer, width) {
                    val measured = measurer.measure(name, style).size.width
                    if (measured <= width) {
                        name
                    } else {
                        val capacity = (name.length.toLong() * width / measured).toInt()
                        val side = ((capacity - 1) / 2).coerceAtLeast(0)
                        name.take(side) + "…" + name.takeLast(side)
                    }
                }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                Text(label, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (parent.isNotEmpty()) {
                    Text(
                        parent,
                        color = colors.textMuted,
                        fontFamily = JetaProgFonts.codeFont,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
