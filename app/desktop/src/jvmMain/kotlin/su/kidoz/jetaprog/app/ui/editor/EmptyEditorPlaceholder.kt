package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.CommandActions
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.ToolWindowActions
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private data class StartAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
)

private val startActions =
    listOf(
        StartAction(NavigationActions.GOTO_FILE, "Go to File", Icons.Default.FolderOpen),
        StartAction(NavigationActions.RECENT_FILES, "Recent Files", Icons.Default.History),
        StartAction(ToolWindowActions.FIND_IN_FILES, "Find in Files", Icons.Default.Search),
        StartAction(CommandActions.COMMAND_PALETTE, "Command Palette", Icons.Default.Bolt),
    )

/** Entry points that remain usable with every tab and tool window closed. */
@Composable
public fun EmptyEditorPlaceholder(
    modifier: Modifier = Modifier,
    shortcuts: Map<String, KeyboardShortcut> = DefaultKeymap.shortcuts,
    onAction: ((String) -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    Box(
        modifier = modifier.fillMaxSize().background(colors.editorBackground),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = Dimensions.emptyEditorWidth.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Text(
                "No file open",
                color = colors.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            )
            if (onAction == null) return@Column
            startActions.forEach { action ->
                PopupListRow(
                    selected = false,
                    onClick = { onAction(action.id) },
                    height = Dimensions.tabHeight.dp,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Icon(action.icon, null, Modifier.size(Dimensions.iconMd.dp), tint = colors.textSecondary)
                    Text(
                        action.label,
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    shortcuts[action.id]?.let {
                        Text(it.toDisplayString(DefaultKeymap.isMac), color = colors.textSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
