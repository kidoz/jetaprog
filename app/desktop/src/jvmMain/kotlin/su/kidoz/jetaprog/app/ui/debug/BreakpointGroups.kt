package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** A typed name creates a group on Apply. Existing names come from all files in the project. */
@Composable
internal fun BreakpointGroupField(
    value: String,
    change: (String) -> Unit,
    names: List<String>,
    input: Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.onSizeChanged { anchor = it }) {
        IntelliJTextField(
            value,
            change,
            label = "Group",
            placeholder = "No group",
            inputModifier = input,
            trailingContent = {
                if (names.isNotEmpty()) {
                    ToolWindowButton(
                        Icons.Default.KeyboardArrowDown,
                        { expanded = true },
                        "Choose breakpoint group",
                        showTooltip = !expanded,
                    )
                }
            },
        )
        if (expanded) {
            val choices = listOf("") + names
            val selected = choices.indexOf(value.trim())
            CommandPopup(
                offset = IntOffset(0, anchor.height),
                entries = choices.map { name -> IdeContextMenuItem(name.ifEmpty { "No group" }, { change(name) }) },
                onDismiss = { expanded = false },
                modifier = Modifier.width(with(LocalDensity.current) { anchor.width.toDp() }),
                initialIndex = selected.coerceAtLeast(0),
                checkedIndex = selected,
            )
        }
    }
}

@Composable
internal fun MoveBreakpointButton(
    bp: BreakpointView,
    names: List<String>,
    move: (String?) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    Box {
        ToolWindowButton(
            Icons.Default.FolderOpen,
            { editing = true },
            "Move ${bp.where} to group",
            showTooltip = !editing,
        )
        if (editing) {
            var name by remember { mutableStateOf(bp.group.orEmpty()) }
            val focus = remember { FocusRequester() }
            val save = {
                editing = false
                move(name.trim().ifEmpty { null })
            }
            PopupChromeMenu(true, { editing = false }, alignment = Alignment.TopEnd) {
                Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    BreakpointGroupField(
                        name,
                        { name = it },
                        names,
                        Modifier.focusRequester(focus).onPreviewKeyEvent {
                            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (it.key) {
                                Key.Enter, Key.NumPadEnter -> save()
                                Key.Escape -> editing = false
                                else -> return@onPreviewKeyEvent false
                            }
                            true
                        },
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
                    ) {
                        IntelliJButton("Cancel", { editing = false })
                        IntelliJButton("Move", save, style = ButtonStyle.PRIMARY)
                    }
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
    }
}

/** Keep ungrouped projects flat and preserve the original order within each section. */
internal fun LazyListScope.breakpointGroups(
    groups: Map<String?, List<BreakpointView>>,
    collapsed: Set<String>,
    toggle: (String) -> Unit,
    enable: (String, List<BreakpointView>, Boolean) -> Unit,
    remove: ((List<BreakpointView>) -> Unit)? = null,
    filtered: Boolean = false,
    row: @Composable (BreakpointView) -> Unit,
) {
    for (name in groups.keys.filterNotNull().sorted()) {
        val members = groups.getValue(name)
        item(key = "group:$name") {
            GroupHeader(
                name,
                members,
                name in collapsed,
                filtered,
                { toggle(name) },
                { enable(name, members, it) },
                remove?.let { action -> { action(members) } },
            )
        }
        if (name !in collapsed) items(members, key = { it.id }) { row(it) }
    }
    val ungrouped = groups[null].orEmpty()
    if (groups.size > 1 && ungrouped.isNotEmpty()) {
        item {
            val colors = LocalIntelliJColors.current
            Text(
                "Ungrouped",
                Modifier.fillMaxWidth().background(colors.toolWindowHeader).padding(Spacing.sm.dp),
                color = colors.textSecondary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
    items(ungrouped, key = { it.id }) { row(it) }
}

@Composable
private fun GroupHeader(
    name: String,
    members: List<BreakpointView>,
    collapsed: Boolean,
    filtered: Boolean,
    toggle: () -> Unit,
    enable: (Boolean) -> Unit,
    remove: (() -> Unit)?,
) {
    val colors = LocalIntelliJColors.current
    val enabled = members.count { it.enabled }
    Row(
        Modifier.fillMaxWidth().background(colors.toolWindowHeader).padding(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .focusOutline()
                .semantics { contentDescription = if (collapsed) "Expand group $name" else "Collapse group $name" }
                .clickable(onClick = toggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(Dimensions.iconMd.dp),
                tint = colors.iconDefault,
            )
            Text(
                name,
                Modifier.weight(1f),
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$enabled/${members.size}",
                Modifier.padding(horizontal = Spacing.xs.dp),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val canEnable = enabled < members.size
        val canDisable = enabled > 0
        val scope = if (filtered) "matches" else "all"
        if (remove == null) {
            ToolWindowButton(Icons.Default.CheckBox, { enable(true) }, "Enable $scope in $name", enabled = canEnable)
            ToolWindowButton(
                Icons.Default.CheckBoxOutlineBlank,
                { enable(false) },
                "Disable $scope in $name",
                enabled = canDisable,
            )
        } else {
            GroupAction("Enable $scope", name, canEnable) { enable(true) }
            GroupAction("Disable $scope", name, canDisable) { enable(false) }
            val label = if (filtered) "Remove matches in $name" else "Remove all breakpoints in $name"
            ToolWindowButton(Icons.Default.DeleteOutline, remove, label)
        }
    }
}

@Composable
private fun GroupAction(
    label: String,
    name: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Text(
        label,
        Modifier
            .focusOutline()
            .semantics { contentDescription = "$label in $name" }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        color = if (enabled) colors.textLink else colors.textDisabled,
        style = MaterialTheme.typography.bodyMedium,
    )
}
