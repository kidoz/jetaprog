package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Narrowest a badge gets, so that a single digit sits in a round pill. */
private val BADGE_MIN_WIDTH = 16.dp

/** Keep the same button positions as the full-width panel opens and closes. */
private val ACTIVITY_SLOT = 40.dp

/** Corner radius that rounds the badge into a pill. */
private const val BADGE_CORNER_PERCENT = 50

/**
 * Activity bar item representing a tool window.
 *
 * @property icon The stripe icon.
 * @property label The accessible name shown for the stripe button.
 */
public enum class ActivityBarItem(
    public val icon: ImageVector,
    public val label: String,
) {
    PROJECT(Icons.Default.Folder, "Project"),
    VCS(Icons.Default.AccountTree, "Version Control"),
    SOLUTION(Icons.Default.Layers, "Solution Explorer"),
    TEST_EXPLORER(Icons.Default.Science, "Test Explorer"),
    SEARCH(Icons.Default.Search, "Search"),
    BUILD(Icons.Default.Build, "Build"),
    DEBUG(Icons.Default.BugReport, "Debug tools"),
    TERMINAL(Icons.Default.Terminal, "Terminal"),
    DATABASE(Icons.Default.Storage, "Database"),
    AGENT(Icons.Default.AutoAwesome, "AI Agent"),
    SETTINGS(Icons.Default.Settings, "Settings"),
}

/**
 * A count drawn at the top end of an activity bar item, for what is new in its tool window.
 *
 * @property count How many things are new. Nothing is drawn while it is not positive.
 * @property warning True when one of them waits for the user, which draws the badge in the warning color.
 */
@Immutable
public data class ActivityBadge(
    public val count: Int,
    public val warning: Boolean = false,
)

/**
 * Modern flat-styled activity bar (left icon sidebar).
 *
 * Features:
 * - 48dp width for more breathing room
 * - Larger icons (24dp) for better visibility
 * - Rounded pill indicator for selected item
 * - More vertical padding between icons
 * - A badge on an item whose tool window holds something new
 *
 * @param selectedItem The item whose tool window is showing, or null when none is.
 * @param onItemClick Receives the item of the button that was clicked.
 * @param modifier Layout modifiers for the bar.
 * @param badges The badge of each item whose tool window holds something new.
 * @param showSolution Expose Solution Explorer and Test Explorer for .NET workspaces.
 * @param shortcuts Current platform key labels for actions that have a binding.
 */
@Composable
public fun ActivityBar(
    selectedItem: ActivityBarItem?,
    onItemClick: (ActivityBarItem) -> Unit,
    modifier: Modifier = Modifier,
    badges: Map<ActivityBarItem, ActivityBadge> = emptyMap(),
    activeOutput: ActivityBarItem? = null,
    shortcuts: Map<ActivityBarItem, String> = emptyMap(),
    showSolution: Boolean = false,
) {
    BoxWithConstraints(modifier.width(Dimensions.activityBarWidth.dp).fillMaxHeight()) {
        val colors = LocalIntelliJColors.current
        val outputs = listOf(ActivityBarItem.BUILD, ActivityBarItem.TERMINAL)
        val items =
            ActivityBarItem.entries.filterNot {
                val dotNetItem = it == ActivityBarItem.SOLUTION || it == ActivityBarItem.TEST_EXPLORER
                it in outputs || it == ActivityBarItem.SETTINGS || (dotNetItem && !showSolution)
            } +
                outputs + ActivityBarItem.SETTINGS
        val slots = ((maxHeight - Spacing.sm.dp - Spacing.md.dp - 1.dp) / ACTIVITY_SLOT).toInt().coerceAtLeast(1)
        val priority =
            items.filter { (badges[it]?.count ?: 0) > 0 } + ActivityBarItem.SETTINGS + listOfNotNull(selectedItem)
        val visible =
            if (slots >= items.size) {
                items
            } else {
                val keep = (priority + items).distinct().take(slots - 1)
                items.filter { it in keep }
            }
        Column(
            modifier = Modifier.fillMaxSize().background(LocalIntelliJColors.current.activityBarBackground),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(Spacing.sm.dp))
            visible.forEach { item ->
                if (item == ActivityBarItem.SETTINGS) Spacer(Modifier.weight(1f))
                if (item == visible.firstOrNull { it in outputs }) {
                    Spacer(Modifier.width(24.dp).height(1.dp).background(colors.border))
                }
                val hint = shortcuts[item]?.let { "${item.label}  $it" } ?: item.label
                ToolWindowTooltip(hint, beside = true) {
                    ActivityBarButton(
                        item,
                        selectedItem == item || activeOutput == item,
                        { onItemClick(item) },
                        badges[item],
                    )
                }
            }
            if (visible.size < items.size) {
                val hidden = items.filterNot { it in visible }
                val pending = hidden.mapNotNull { badges[it] }.filter { it.count > 0 }
                var expanded by remember { mutableStateOf(false) }
                Box {
                    Icon(
                        Icons.Default.MoreHoriz,
                        contentDescription = "More tool windows",
                        tint = LocalIntelliJColors.current.activityBarForegroundActive,
                        modifier =
                            Modifier
                                .size(ACTIVITY_SLOT)
                                .focusOutline()
                                .clickable(role = Role.Button) { expanded = true }
                                .padding(Spacing.md.dp),
                    )
                    if (pending.isNotEmpty()) {
                        ActivityBadgeMark(pending.sumOf { it.count }, pending.any { it.warning })
                    }
                    PopupChromeMenu(expanded, { expanded = false }) {
                        hidden.forEach { item ->
                            PopupListRow(selected = item == selectedItem || item == activeOutput, onClick = {
                                expanded = false
                                onItemClick(item)
                            }) {
                                Text(
                                    item.label,
                                    modifier = Modifier.weight(1f),
                                    color = LocalIntelliJColors.current.textPrimary,
                                )
                                shortcuts[item]?.let {
                                    Text(
                                        it,
                                        color = colors.textSecondary,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(end = Spacing.sm.dp),
                                    )
                                }
                                badges[item]?.takeIf { it.count > 0 }?.let {
                                    Text(
                                        it.count.toString(),
                                        color = if (it.warning) colors.warning else colors.accent,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.md.dp))
        }
    }
}

@Composable
private fun ActivityBarButton(
    item: ActivityBarItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    badge: ActivityBadge? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val backgroundColor =
        when {
            isSelected -> LocalIntelliJColors.current.accentSubtle
            isHovered -> LocalIntelliJColors.current.activityBarHover
            else -> Color.Transparent
        }

    val iconColor =
        when {
            isSelected -> LocalIntelliJColors.current.activityBarForegroundActive
            isHovered -> LocalIntelliJColors.current.activityBarForegroundActive
            else -> LocalIntelliJColors.current.activityBarForeground
        }

    Box(
        modifier =
            Modifier
                .size(ACTIVITY_SLOT)
                .padding(vertical = Spacing.xxs.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .background(backgroundColor)
                .focusOutline()
                .hoverable(interactionSource)
                // Published for assistive technology and UI tests.
                .semantics {
                    selected = isSelected
                    badge?.count?.takeIf { it > 0 }?.let { stateDescription = it.toString() }
                }.clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // Selection indicator (rounded pill on the left)
        if (isSelected) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(3.dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp))
                        .background(LocalIntelliJColors.current.activityBarIndicator),
            )
        }

        Icon(
            imageVector = item.icon,
            contentDescription = item.label,
            tint = iconColor,
            modifier = Modifier.size(24.dp),
        )

        if (badge != null && badge.count > 0) {
            ActivityBadgeMark(count = badge.count, warning = badge.warning)
        }
    }
}

/** A badge on a bar item: a pill in the warning or the accent color, with the count in the bar's own text color. */
@Composable
private fun BoxScope.ActivityBadgeMark(
    count: Int,
    warning: Boolean,
) {
    val colors = LocalIntelliJColors.current
    Box(
        modifier =
            Modifier
                .align(Alignment.TopEnd)
                .widthIn(min = BADGE_MIN_WIDTH)
                .clip(RoundedCornerShape(BADGE_CORNER_PERCENT))
                .background(if (warning) colors.warning else colors.accent)
                .padding(horizontal = Spacing.xs.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = count.toString(),
            color = colors.background,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
