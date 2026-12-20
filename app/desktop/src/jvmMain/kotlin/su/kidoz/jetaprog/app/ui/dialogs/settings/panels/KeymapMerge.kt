package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings

/** Merge only explicit file entries. The source's base layout never contributes additional actions. */
@Composable
internal fun KeymapMerge(
    sourceName: String,
    profile: KeymapProfile,
    notices: List<String>,
    settings: KeymapSettings,
    resolved: KeymapSettings,
    onBack: () -> Unit,
    onConfirm: (SettingsIntent.CopyKeymapShortcuts) -> Unit,
) {
    val local = settings.activeProfile?.takeIf { it in settings.profiles }
    val destinations = remember(settings) { (listOf(local) + settings.profiles.keys).distinct() }
    var destination by remember(settings) { mutableStateOf(local) }
    val target = destination?.let { settings.copy(activeProfile = it) } ?: resolved
    val current = remember(target) { target.resolveBindings() }
    val incoming = remember(profile) { profile.resolveBindings() }
    val entries = remember(profile) { ACTION_DISPLAY_NAMES.keys.filter { it in profile.shortcuts } }
    val differences = remember(current, incoming) { entries.filter { current.keys(it) != incoming.keys(it) } }
    var selected by remember(destination) { mutableStateOf(emptySet<String>()) }
    var query by remember { mutableStateOf("") }
    var reviewing by remember(destination) { mutableStateOf(false) }
    val list = rememberLazyListState()
    if (reviewing) {
        KeymapCopy(
            source = sourceName,
            sourceKeys = entries.filter { it in selected }.associateWith(incoming::keys),
            target = target,
            localName = destination,
            onCancel = { reviewing = false },
            onConfirm = onConfirm,
            merging = true,
        )
        return
    }
    val actions =
        remember(entries, current, incoming, query) { filterShortcutActions(entries, current, incoming, query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, destination) { list.scrollToItem(0) }
    val colors = LocalIntelliJColors.current
    val gap = Arrangement.spacedBy(Spacing.sm.dp)
    Column(
        modifier =
            Modifier.fillMaxSize().onPreviewKeyEvent {
                val escape = it.type == KeyEventType.KeyDown && it.key == Key.Escape
                if (escape) onBack()
                escape
            },
        verticalArrangement = gap,
    ) {
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Merge shortcuts",
                Modifier.weight(1f).semantics { heading() },
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            )
            IntelliJButton("Back to Import", onBack)
        }
        Text("From $sourceName", color = colors.textSecondary, fontSize = 12.sp)
        if (notices.isNotEmpty()) Text(notices.joinToString(" "), color = colors.warning, fontSize = 12.sp)
        IntelliJDropdown(
            selectedItem = destination,
            items = destinations,
            onItemSelected = { destination = it },
            label = "Destination preset",
            itemToString = { it ?: "Local copy of ${resolved.label}" },
        )
        IntelliJTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Filter by action or shortcut",
            inputModifier = Modifier.focusRequester(focus),
        )
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (differences.isEmpty()) "No differences" else selected.selectionSummary(actions),
                Modifier.weight(1f),
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
            if (selected.isNotEmpty()) IntelliJButton("Clear", { selected = emptySet() })
            IntelliJButton(
                "Review merge…",
                { reviewing = true },
                enabled = selected.isNotEmpty(),
                style = ButtonStyle.PRIMARY,
            )
        }
        if (actions.isEmpty()) {
            Text("No matching actions", color = colors.textMuted, fontSize = 12.sp)
        } else {
            ShortcutComparisonTable(
                actions = actions,
                left = current::shortcutList,
                right = incoming::shortcutList,
                leftLabel = "Current",
                rightLabel = "From file",
                modifier = Modifier.weight(1f),
                list = list,
                selectable = remember(actions, differences) { differences.intersect(actions.toSet()) },
                selected = selected,
                onSelect = { selected = it },
            )
        }
    }
}
