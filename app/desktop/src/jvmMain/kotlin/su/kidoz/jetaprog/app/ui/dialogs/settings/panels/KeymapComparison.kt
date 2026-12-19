package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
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
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings

/** Each option represents what selecting it in this scope would actually activate. */
private fun KeymapSettings.comparisonOptions(parent: KeymapSettings): List<KeymapSettings> =
    buildList {
        for (base in KeymapPreset.entries) add(copy(preset = base, activeProfile = null))
        for (name in profiles.keys) add(copy(activeProfile = name))
        if (parent.selectedProfile != null) add(copy(preset = null, activeProfile = null))
    }

@Composable
internal fun KeymapComparison(
    settings: KeymapSettings,
    parent: KeymapSettings,
    onBack: () -> Unit,
) {
    val options = remember(settings, parent) { settings.comparisonOptions(parent) }

    fun label(option: KeymapSettings): String =
        if (option.activeProfile == null && option.preset == null) "Inherited · ${parent.label}" else option.label

    var first by remember {
        val current =
            options.find { it == settings } ?: options.first { it.preset == (parent.preset ?: KeymapPreset.INTELLIJ) }
        mutableStateOf(current)
    }
    var second by remember {
        val base = first.resolve(parent).snapshot().base
        mutableStateOf(
            options.find { it.activeProfile == null && it.preset == base && it != first }
                ?: options.first { it != first },
        )
    }
    val left = remember(first) { first.resolve(parent).resolveBindings() }
    val right = remember(second) { second.resolve(parent).resolveBindings() }
    var query by remember { mutableStateOf("") }
    var onlyDifferences by remember { mutableStateOf(true) }
    val differences = remember(left, right) { ACTION_DISPLAY_NAMES.keys.filter { left.keys(it) != right.keys(it) } }
    val actions =
        remember(left, right, query, onlyDifferences) {
            val term = query.trim()
            val candidates = if (onlyDifferences) differences else ACTION_DISPLAY_NAMES.keys
            candidates.filter { action ->
                ACTION_DISPLAY_NAMES.getValue(action).contains(term, ignoreCase = true) ||
                    left.shortcutList(action).contains(term, ignoreCase = true) ||
                    right.shortcutList(action).contains(term, ignoreCase = true)
            }
        }
    val colors = LocalIntelliJColors.current
    val gap = Arrangement.spacedBy(Spacing.sm.dp)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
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
                "Compare presets",
                Modifier.weight(1f).semantics { heading() },
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            )
            IntelliJButton("Back to Keymap", onBack)
        }
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            IntelliJDropdown(
                selectedItem = first,
                items = options,
                onItemSelected = {
                    if (it == second) second = first
                    first = it
                },
                itemToString = ::label,
                accessibleLabel = "Left preset",
                modifier = Modifier.weight(1f),
            )
            ToolWindowButton(
                Icons.AutoMirrored.Filled.CompareArrows,
                {
                    val previous = first
                    first = second
                    second = previous
                },
                "Swap presets",
            )
            IntelliJDropdown(
                selectedItem = second,
                items = options,
                onItemSelected = {
                    if (it == first) first = second
                    second = it
                },
                itemToString = ::label,
                accessibleLabel = "Right preset",
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            IntelliJTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Filter by action or shortcut",
                inputModifier = Modifier.focusRequester(focus),
                modifier = Modifier.weight(1f),
            )
            IntelliJCheckbox(onlyDifferences, { onlyDifferences = it }, label = "Differences only")
        }
        val count = differences.size
        Text(
            if (count == 1) "1 action differs" else "$count actions differ",
            color = colors.textSecondary,
            fontSize = 12.sp,
        )
        if (actions.isEmpty()) {
            val identical = onlyDifferences && differences.isEmpty()
            Text(
                if (identical) "These presets have the same shortcuts." else "No matching actions",
                color = colors.textMuted,
                fontSize = 12.sp,
            )
        } else {
            ShortcutComparisonTable(
                actions = actions,
                left = left,
                right = right,
                leftLabel = label(first),
                rightLabel = label(second),
                modifier = Modifier.weight(1f),
                highlightDifferences = true,
            )
        }
    }
}

/** Shared three-column view for preset comparison and the reset preview. */
@Composable
internal fun ShortcutComparisonTable(
    actions: List<String>,
    left: ResolvedKeymap,
    right: ResolvedKeymap,
    leftLabel: String,
    rightLabel: String,
    modifier: Modifier = Modifier,
    highlightDifferences: Boolean = false,
) {
    val list = rememberLazyListState()
    LaunchedEffect(actions, left, right) { list.scrollToItem(0) }
    Column(modifier) {
        ShortcutRow("Action", leftLabel, rightLabel, header = true)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(state = list) {
                items(actions, key = { it }) { action ->
                    ShortcutRow(
                        ACTION_DISPLAY_NAMES[action] ?: action,
                        left.shortcutList(action),
                        right.shortcutList(action),
                        different = highlightDifferences && left.keys(action) != right.keys(action),
                    )
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun ShortcutRow(
    action: String,
    left: String,
    right: String,
    header: Boolean = false,
    different: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    val background = if (header) Modifier.background(colors.surfaceHover) else Modifier
    Row(
        modifier = background.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        listOf(action, left, right).forEachIndexed { index, text ->
            val color =
                when {
                    header || index == 0 -> colors.textPrimary
                    different && text == "Unassigned" -> colors.warning
                    different -> colors.accent
                    index == 1 -> colors.textSecondary
                    else -> colors.textPrimary
                }
            Text(
                text,
                modifier = Modifier.weight(1f),
                color = color,
                fontFamily = if (header || index == 0) null else JetaProgFonts.codeFont,
                fontWeight = if (header || different) FontWeight.Medium else FontWeight.Normal,
                fontSize = 12.sp,
            )
        }
    }
}
