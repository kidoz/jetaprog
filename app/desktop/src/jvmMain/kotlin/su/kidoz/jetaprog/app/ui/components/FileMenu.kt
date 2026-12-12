package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.FileActions
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * File menu dropdown with standard file operations.
 */
@Composable
public fun FileMenu(
    onNewProject: () -> Unit,
    onOpenProject: () -> Unit,
    onOpenFile: () -> Unit,
    onSave: () -> Unit,
    onSaveAs: () -> Unit,
    onCloseProject: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    shortcut: (String) -> String? = { DefaultKeymap.getShortcut(it)?.toDisplayString(DefaultKeymap.isMac) },
) {
    var expanded by remember { mutableStateOf(false) }
    var triggerHeightPx by remember { mutableStateOf(0) }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(modifier = modifier) {
        // Menu trigger button
        Box(
            modifier =
                Modifier
                    .onSizeChanged { triggerHeightPx = it.height }
                    .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                    .background(
                        if (isHovered ||
                            expanded
                        ) {
                            LocalIntelliJColors.current.buttonBackgroundHover
                        } else {
                            Color.Transparent
                        },
                    ).focusOutline()
                    .hoverable(interactionSource)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        ) {
            Text(
                text = "File",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 12.sp,
            )
        }

        // Dropdown menu, anchored below the trigger so it never covers the menu bar.
        if (expanded) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, triggerHeightPx),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                Column(
                    modifier =
                        Modifier
                            .width(Dimensions.menuWidth.dp)
                            .popupChrome(Dimensions.cornerRadius.dp)
                            .padding(vertical = Spacing.xs.dp),
                ) {
                    // No shortcut: Ctrl+Shift+N is Go to File.
                    FileMenuItem(
                        text = "New Project...",
                        onClick = {
                            expanded = false
                            onNewProject()
                        },
                    )
                    FileMenuItem(
                        text = "Open Project...",
                        shortcut = shortcut(FileActions.OPEN_PROJECT),
                        onClick = {
                            expanded = false
                            onOpenProject()
                        },
                    )
                    MenuDivider()
                    FileMenuItem(
                        text = "Open File...",
                        shortcut = shortcut(FileActions.OPEN_FILE),
                        onClick = {
                            expanded = false
                            onOpenFile()
                        },
                    )
                    MenuDivider()
                    FileMenuItem(
                        text = "Save",
                        shortcut = shortcut(FileActions.SAVE),
                        onClick = {
                            expanded = false
                            onSave()
                        },
                    )
                    FileMenuItem(
                        text = "Save As...",
                        shortcut = shortcut(FileActions.SAVE_AS),
                        onClick = {
                            expanded = false
                            onSaveAs()
                        },
                    )
                    MenuDivider()
                    FileMenuItem(
                        text = "Settings...",
                        shortcut = shortcut(FileActions.SETTINGS),
                        onClick = {
                            expanded = false
                            onSettings()
                        },
                    )
                    MenuDivider()
                    FileMenuItem(
                        text = "Close Project",
                        onClick = {
                            expanded = false
                            onCloseProject()
                        },
                    )
                }
            }
        }
    }
}

/**
 * Individual menu item in the file menu.
 */
@Composable
private fun FileMenuItem(
    text: String,
    shortcut: String? = null,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    if (isHovered) LocalIntelliJColors.current.menuItemHover else Color.Transparent,
                ).focusOutline()
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
        )
        if (shortcut != null) {
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = shortcut,
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 11.sp,
            )
        }
    }
}

/**
 * Divider line between menu sections.
 */
@Composable
private fun MenuDivider() {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)
                .height(Dimensions.splitterThickness.dp)
                .background(LocalIntelliJColors.current.border),
    )
}
