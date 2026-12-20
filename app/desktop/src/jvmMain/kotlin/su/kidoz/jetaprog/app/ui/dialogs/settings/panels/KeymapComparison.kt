package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import java.nio.file.Path

/** Stable selection across edits. Undoing a new copy restores its original column. */
private data class ComparisonSelection(
    val preset: KeymapPreset?,
    val name: String? = null,
) {
    fun resolve(
        settings: KeymapSettings,
        parent: KeymapSettings,
    ): KeymapSettings = settings.copy(preset = preset, activeProfile = name).resolve(parent)

    fun label(parent: KeymapSettings): String = name ?: preset?.label ?: "Inherited · ${parent.label}"
}

private data class CopyRequest(
    val actions: List<String>,
    val toRight: Boolean,
)

@Composable
internal fun KeymapComparison(
    settings: KeymapSettings,
    parent: KeymapSettings,
    canUndo: Boolean,
    canRedo: Boolean,
    onIntent: (SettingsIntent) -> Unit,
    onBack: () -> Unit,
    onHistoryBlocked: (Boolean) -> Unit,
    chooseFile: (String?) -> Path? = ::chooseKeymapFile,
) {
    val options =
        remember(settings.profiles.keys, parent) {
            buildList {
                KeymapPreset.entries.forEach { add(ComparisonSelection(it)) }
                settings.profiles.keys.forEach { add(ComparisonSelection(null, it)) }
                if (parent.selectedProfile != null) add(ComparisonSelection(null))
            }
        }
    val initial =
        remember {
            val active = settings.activeProfile?.takeIf { it in settings.profiles }
            val fallback = if (parent.selectedProfile != null) null else parent.preset ?: KeymapPreset.INTELLIJ
            if (active == null) ComparisonSelection(settings.preset ?: fallback) else ComparisonSelection(null, active)
        }
    var selectedLeft by remember { mutableStateOf(initial) }
    var selectedRight by remember {
        val base = ComparisonSelection(initial.resolve(settings, parent).snapshot().base)
        mutableStateOf(if (base != initial) base else options.first { it != initial })
    }
    val origins = remember { mutableMapOf<ComparisonSelection, ComparisonSelection>() }

    fun current(selection: ComparisonSelection) = selection.takeIf { it in options } ?: origins[selection]
    val first = current(selectedLeft) ?: options.first { it != current(selectedRight) }
    val second = current(selectedRight)?.takeUnless { it == first } ?: options.first { it != first }
    val leftSettings = remember(settings, first) { first.resolve(settings, parent) }
    val rightSettings = remember(settings, second) { second.resolve(settings, parent) }
    val left = remember(leftSettings) { leftSettings.resolveBindings() }
    val right = remember(rightSettings) { rightSettings.resolveBindings() }
    var request by remember(settings, first, second) { mutableStateOf<CopyRequest?>(null) }
    var selected by remember(settings, first, second) { mutableStateOf(emptySet<String>()) }
    var exporting by remember(settings, first, second) { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var onlyDifferences by remember { mutableStateOf(true) }
    val differences = remember(left, right) { ACTION_DISPLAY_NAMES.keys.filter { left.keys(it) != right.keys(it) } }
    val actions =
        remember(left, right, query, onlyDifferences) {
            val candidates = if (onlyDifferences) differences else ACTION_DISPLAY_NAMES.keys
            filterShortcutActions(candidates, left, right, query)
        }
    val colors = LocalIntelliJColors.current
    val gap = Arrangement.spacedBy(Spacing.sm.dp)
    val focus = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    var copied by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(query, onlyDifferences, first, second) { list.scrollToItem(0) }
    val checked = differences.filter { it in selected }
    if (request != null || exporting) {
        DisposableEffect(Unit) {
            onHistoryBlocked(true)
            onDispose { onHistoryBlocked(false) }
        }
    }
    if (exporting) {
        KeymapSelectionExport(
            actions = checked,
            left = left,
            right = right,
            leftLabel = first.label(parent),
            rightLabel = second.label(parent),
            chooseFile = chooseFile,
            onBack = { exporting = false },
        )
        return
    }
    request?.let { copy ->
        val source = if (copy.toRight) first else second
        val target = if (copy.toRight) second else first
        KeymapCopy(
            source = source.label(parent),
            sourceKeys = copy.actions.associateWith((if (copy.toRight) left else right)::keys),
            target = if (copy.toRight) rightSettings else leftSettings,
            localName = target.name,
            onCancel = {
                copied = false
                request = null
            },
            onConfirm = { edit ->
                if (edit.original == null) {
                    val created = ComparisonSelection(null, edit.destination)
                    origins[created] = target
                    if (copy.toRight) selectedRight = created else selectedLeft = created
                }
                copied = true
                selected = emptySet()
                request = null
                onIntent(edit)
            },
        )
        return
    }
    LaunchedEffect(Unit) { if (copied) back.requestFocus() else focus.requestFocus() }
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
            ToolWindowButton(Icons.AutoMirrored.Filled.Undo, {
                onIntent(SettingsIntent.UndoKeymap)
            }, "Undo keymap change", enabled = canUndo)
            ToolWindowButton(Icons.AutoMirrored.Filled.Redo, {
                onIntent(SettingsIntent.RedoKeymap)
            }, "Redo keymap change", enabled = canRedo)
            IntelliJButton("Back to Keymap", onBack, Modifier.focusRequester(back))
        }
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            IntelliJDropdown(
                selectedItem = first,
                items = options,
                onItemSelected = {
                    if (it == second) selectedRight = first
                    selectedLeft = it
                },
                itemToString = { it.label(parent) },
                accessibleLabel = "Left preset",
                modifier = Modifier.weight(1f),
            )
            ToolWindowButton(
                Icons.AutoMirrored.Filled.CompareArrows,
                {
                    selectedLeft = second
                    selectedRight = first
                },
                "Swap presets",
            )
            IntelliJDropdown(
                selectedItem = second,
                items = options,
                onItemSelected = {
                    if (it == first) selectedLeft = second
                    selectedRight = it
                },
                itemToString = { it.label(parent) },
                accessibleLabel = "Right preset",
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            IntelliJTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Filter by action or shortcut",
                inputModifier = Modifier.focusRequester(focus).onFocusChanged { onHistoryBlocked(it.isFocused) },
                modifier = Modifier.weight(1f),
            )
            IntelliJCheckbox(onlyDifferences, { onlyDifferences = it }, label = "Differences only")
        }
        if (selected.isEmpty()) {
            val count = differences.size
            Text(
                if (count == 1) "1 action differs" else "$count actions differ",
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
        } else {
            FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
                Text(
                    selected.selectionSummary(actions),
                    Modifier.align(Alignment.CenterVertically),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
                IntelliJButton("Clear", { selected = emptySet() })
                Row(horizontalArrangement = gap) {
                    IntelliJButton("Copy left", { request = CopyRequest(checked, false) })
                    IntelliJButton("Copy right", { request = CopyRequest(checked, true) })
                    IntelliJButton("Export…", { exporting = true })
                }
            }
        }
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
                left = left::shortcutList,
                right = right::shortcutList,
                selectable = remember(actions, differences) { differences.intersect(actions.toSet()) },
                leftLabel = first.label(parent),
                rightLabel = second.label(parent),
                modifier = Modifier.weight(1f),
                list = list,
                selected = selected,
                onSelect = { selected = it },
                onCopy = { action, toRight -> request = CopyRequest(listOf(action), toRight) },
            )
        }
    }
}

internal fun filterShortcutActions(
    candidates: Collection<String>,
    left: ResolvedKeymap,
    right: ResolvedKeymap,
    query: String,
): List<String> {
    val term = query.trim()
    return candidates.filter { action ->
        ACTION_DISPLAY_NAMES.getValue(action).contains(term, ignoreCase = true) ||
            left.shortcutList(action).contains(term, ignoreCase = true) ||
            right.shortcutList(action).contains(term, ignoreCase = true)
    }
}

internal fun Set<String>.selectionSummary(visible: List<String>): String {
    val hidden = count { it !in visible }
    return if (hidden == 0) "$size selected" else "$size selected · $hidden hidden"
}

/** Three-column view shared by comparison and shortcut previews. */
@Composable
internal fun ShortcutComparisonTable(
    actions: List<String>,
    left: (String) -> String,
    right: (String) -> String,
    leftLabel: String,
    rightLabel: String,
    modifier: Modifier = Modifier,
    list: LazyListState = rememberLazyListState(),
    selectable: Set<String> = emptySet(),
    selected: Set<String> = emptySet(),
    onSelect: ((Set<String>) -> Unit)? = null,
    onCopy: ((String, Boolean) -> Unit)? = null,
    details: (@Composable (String) -> Unit)? = null,
) {
    val showArrows = onCopy != null && selected.isEmpty()
    Column(modifier) {
        ShortcutRow(
            "Action",
            leftLabel,
            rightLabel,
            header = true,
            copySpace = showArrows,
            checked = selectable.isNotEmpty() && selected.containsAll(selectable),
            enabled = selectable.isNotEmpty(),
            onCheck =
                onSelect?.let { change ->
                    { checked -> change(if (checked) selected + selectable else selected - selectable) }
                },
        )
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(state = list) {
                items(actions, key = { it }) { action ->
                    ShortcutRow(
                        ACTION_DISPLAY_NAMES[action] ?: action,
                        left(action),
                        right(action),
                        copySpace = showArrows,
                        checked = action in selected,
                        enabled = action in selectable,
                        onCheck =
                            onSelect?.let { change ->
                                { checked -> change(if (checked) selected + action else selected - action) }
                            },
                        onCopy =
                            if (showArrows && action in selectable) {
                                { toRight -> onCopy(action, toRight) }
                            } else {
                                null
                            },
                    )
                    details?.invoke(action)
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
    copySpace: Boolean = false,
    checked: Boolean,
    enabled: Boolean,
    onCheck: ((Boolean) -> Unit)?,
    onCopy: ((Boolean) -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val different = enabled && !header
    val background = if (header) Modifier.background(colors.surfaceHover) else Modifier
    Row(
        modifier = background.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(if (onCheck != null) Spacing.xs.dp else Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onCheck != null) {
            IntelliJCheckbox(
                checked = checked,
                onCheckedChange = onCheck,
                enabled = enabled,
                accessibleLabel = if (header) "Select all filtered differences" else "Select $action",
            )
        }
        listOf(action, left, right).forEachIndexed { index, text ->
            if (copySpace && index == 2) {
                Row(
                    modifier = Modifier.width((Dimensions.compactActionSize * 2).dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (header) {
                        Text("Copy to", color = colors.textSecondary, fontSize = 11.sp)
                    } else if (onCopy != null) {
                        ToolWindowButton(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            { onCopy(false) },
                            "Copy $action to left preset",
                        )
                        ToolWindowButton(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            { onCopy(true) },
                            "Copy $action to right preset",
                        )
                    }
                }
            }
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
                textAlign = if (onCheck != null && index != 0) TextAlign.Center else TextAlign.Start,
                fontFamily = if (header || index == 0) null else JetaProgFonts.codeFont,
                fontWeight = if (header || different) FontWeight.Medium else FontWeight.Normal,
                fontSize = 12.sp,
            )
        }
    }
}
