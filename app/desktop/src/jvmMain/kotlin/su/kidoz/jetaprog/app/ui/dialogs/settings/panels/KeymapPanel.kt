package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.ASSIGNABLE_KEYS
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.ShortcutConflict
import su.kidoz.jetaprog.app.keymap.primaryShortcut
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.stroke
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.settings.LocalPanelFindFocus
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.KeymapSettings

internal val undoKeymapShortcut = primaryShortcut(Key.Z)
internal val redoKeymapShortcut = primaryShortcut(Key.Z, shift = true)

private enum class KeymapView { EDIT, RESET, COMPARE }

private data class ShortcutEdit(
    val action: String,
    val index: Int,
)

private data class Reassignment(
    val candidate: KeyboardShortcut,
    val conflicts: Map<KeyboardShortcut, String>,
) {
    fun prompt(target: String): String {
        val mac = DefaultKeymap.isMac
        val owners =
            conflicts.entries.joinToString { (key, action) ->
                val owner = ACTION_DISPLAY_NAMES[action] ?: action
                if (candidate == key) owner else "$owner (${key.toDisplayString(mac)})"
            }
        return "${candidate.toDisplayString(mac)} · Already used by $owners\nReassign to $target?"
    }
}

/** Preview pending changes against the inherited keymap before Apply or OK. */
@Composable
public fun KeymapPanel(
    settings: KeymapSettings,
    onIntent: (SettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
    parent: KeymapSettings = KeymapSettings.DEFAULT,
    scope: SettingsScope = SettingsScope.USER,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
) {
    val resolved = remember(settings, parent) { settings.resolve(parent) }
    val bindings = remember(resolved) { resolved.resolveBindings() }
    var recording by remember(settings, parent) { mutableStateOf<ShortcutEdit?>(null) }
    var filter by remember { mutableStateOf(KeymapFilter()) }
    val bindingConflicts = remember(bindings) { bindings.bindingConflicts() }
    val conflictsByAction =
        remember(bindingConflicts, filter.status) {
            if (filter.status == KeymapStatus.CONFLICTING) {
                bindingConflicts
                    .flatMap {
                        listOf(it.activeAction to it, it.blockedAction to it)
                    }.groupBy({ it.first }, { it.second })
            } else {
                emptyMap()
            }
        }
    val results = rememberLazyListState()
    LaunchedEffect(filter) { results.scrollToItem(0) }
    var searchFocused by remember { mutableStateOf(false) }
    val panelFindFocus = LocalPanelFindFocus.current
    val capturing = searchFocused || recording != null
    DisposableEffect(panelFindFocus, capturing) {
        if (capturing) panelFindFocus?.value = true
        onDispose { if (capturing) panelFindFocus?.value = false }
    }
    val colors = LocalIntelliJColors.current
    val overrides = settings.localOverrideActions
    var view by remember(parent, scope) { mutableStateOf(KeymapView.EDIT) }

    val historyFocus = remember { FocusRequester() }
    var controlsAvailable by remember { mutableStateOf(true) }
    var filtering by remember { mutableStateOf(false) }

    fun showView(next: KeymapView) {
        recording = null
        searchFocused = false
        filtering = false
        historyFocus.requestFocus()
        view = next
    }

    fun editKeymap(intent: SettingsIntent) {
        recording = null
        historyFocus.requestFocus()
        onIntent(intent)
    }

    fun save(
        action: String,
        keys: List<KeyboardShortcut>,
        conflicts: Map<KeyboardShortcut, String> = emptyMap(),
    ) {
        if (keys.isEmpty()) {
            editKeymap(SettingsIntent.UnassignShortcut(action))
            return
        }
        editKeymap(
            SettingsIntent.SetShortcut(
                action,
                keys.first().toSpec(),
                keys.drop(1).map { it.toSpec() },
                bindings.displacedOverrides(conflicts),
            ),
        )
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .padding(Spacing.sm.dp)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || event.key != Key.Z || capturing ||
                        filtering || view == KeymapView.RESET || !controlsAvailable
                    ) {
                        return@onKeyEvent false
                    }
                    val stroke = event.stroke()
                    when {
                        canUndo && stroke == undoKeymapShortcut -> editKeymap(SettingsIntent.UndoKeymap)
                        canRedo && stroke == redoKeymapShortcut -> editKeymap(SettingsIntent.RedoKeymap)
                        else -> return@onKeyEvent false
                    }
                    true
                }.focusRequester(historyFocus)
                .focusable(),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        if (view == KeymapView.COMPARE) {
            KeymapComparison(
                settings = settings,
                parent = parent,
                canUndo = canUndo,
                canRedo = canRedo,
                onIntent = ::editKeymap,
                onBack = { showView(KeymapView.EDIT) },
                onHistoryBlocked = { filtering = it },
            )
            return@Column
        }
        if (view == KeymapView.RESET) {
            KeymapResetPreview(
                settings = settings,
                parent = parent,
                scope = scope,
                before = bindings,
                onCancel = { showView(KeymapView.EDIT) },
                onConfirm = {
                    view = KeymapView.EDIT
                    editKeymap(SettingsIntent.ResetAllShortcuts)
                },
            )
            return@Column
        }
        KeymapPresetControls(
            settings = settings,
            onPreviewReset = { showView(KeymapView.RESET) },
            onCompare = { showView(KeymapView.COMPARE) },
            resolved = resolved,
            parent = parent,
            onIntent = ::editKeymap,
            canUndo = canUndo,
            canRedo = canRedo,
            onAvailabilityChange = { controlsAvailable = it },
            conflictCount = bindingConflicts.size,
            onReviewConflicts = {
                recording = null
                searchFocused = false
                historyFocus.requestFocus()
                filter = KeymapFilter(status = KeymapStatus.CONFLICTING)
            },
        ) {
            KeymapSearch(
                filter = filter,
                bindings = bindings,
                onChange = { update -> filter = update(filter) },
                onFilterFocus = { filtering = it },
                onSearchFocus = {
                    searchFocused = it
                    if (it) recording = null
                },
            )
            recording?.let { edit ->
                val keys = bindings.keys(edit.action)
                ShortcutRecorder(
                    edit = edit,
                    conflicts = { bindings.conflicts(it, keys.getOrNull(edit.index)) },
                    onCancel = { recording = null },
                    onRecorded = { shortcut, conflicts ->
                        val updated = keys.toMutableList()
                        if (edit.index == keys.size) updated.add(shortcut) else updated[edit.index] = shortcut
                        save(edit.action, updated, conflicts)
                    },
                )
            }
            val rows =
                ACTION_DISPLAY_NAMES.mapNotNull { (action, name) ->
                    val conflicts = conflictsByAction[action].orEmpty()
                    if (filter.matches(bindings, action, name, conflicts)) action to name else null
                }
            if (rows.isEmpty()) {
                Text(filter.emptyMessage(), color = colors.textMuted, fontSize = 12.sp)
            }
            LazyColumn(
                state = results,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
            ) {
                items(rows, key = { it.first }) { (action, name) ->
                    val keys = bindings.keys(action)
                    KeymapActionRow(
                        name = name,
                        keys = keys,
                        isCustom = action in overrides,
                        inheritedOverride = action in bindings.custom && action !in overrides,
                        recordingIndex = recording?.takeIf { it.action == action }?.index,
                        onEdit = { index ->
                            val edit = ShortcutEdit(action, index)
                            recording = if (recording == edit) null else edit
                        },
                        onRemove = { index -> save(action, keys.filterIndexed { i, _ -> i != index }) },
                        onReset = { editKeymap(SettingsIntent.ResetShortcut(action)) },
                    )
                    for (conflict in conflictsByAction[action].orEmpty()) {
                        Text(
                            conflict.describe(action),
                            color = colors.warning,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = Spacing.sm.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun ShortcutConflict.describe(action: String): String {
    val active = activeKey.toDisplayString(DefaultKeymap.isMac)
    val blocked = blockedKey.toDisplayString(DefaultKeymap.isMac)
    val owner = ACTION_DISPLAY_NAMES.getValue(activeAction)
    val other = ACTION_DISPLAY_NAMES.getValue(blockedAction)
    return if (action == activeAction) {
        if (active == blocked) "$active overrides $other" else "$active blocks $blocked for $other"
    } else {
        if (active == blocked) "$blocked is assigned to $owner" else "$blocked is blocked by $active for $owner"
    }
}

@Composable
private fun ShortcutRecorder(
    edit: ShortcutEdit,
    conflicts: (KeyboardShortcut) -> Map<KeyboardShortcut, String>,
    onCancel: () -> Unit,
    onRecorded: (KeyboardShortcut, Map<KeyboardShortcut, String>) -> Unit,
) {
    val focus = remember { FocusRequester() }
    var warning by remember(edit) { mutableStateOf<String?>(null) }
    var reassignment by remember(edit) { mutableStateOf<Reassignment?>(null) }
    var focused by remember { mutableStateOf(false) }
    var twoSteps by remember(edit) { mutableStateOf(false) }
    var first by remember(edit) { mutableStateOf<KeyboardShortcut?>(null) }
    var held by remember(edit) { mutableStateOf<Key?>(null) }
    LaunchedEffect(edit, twoSteps) { focus.requestFocus() }
    val name = ACTION_DISPLAY_NAMES[edit.action] ?: edit.action
    val pending = reassignment
    val prompt =
        first?.let { "${it.toDisplayString(DefaultKeymap.isMac)}  ·  Press the second key" }
            ?: if (twoSteps) "Press the first key for $name" else "Press keys for $name"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        modifier =
            Modifier
                .onFocusChanged {
                    if (focused && !it.hasFocus) onCancel()
                    focused = it.hasFocus
                }.onPreviewKeyEvent { event ->
                    val cancel = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                    if (cancel) onCancel()
                    cancel
                }.focusGroup(),
    ) {
        Text(
            text = "${pending?.prompt(name) ?: warning ?: prompt} · Esc to cancel",
            color = if (warning == null) LocalIntelliJColors.current.textLink else LocalIntelliJColors.current.error,
            fontSize = 12.sp,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(max = (Dimensions.popupRowHeight * 4).dp)
                    .verticalScroll(rememberScrollState())
                    .focusRequester(focus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyUp && held == event.key) held = null
                        if (event.type != KeyEventType.KeyDown || held == event.key) return@onPreviewKeyEvent true
                        val key = event.stroke()
                        if (key.key == Key.Tab && !key.ctrl && !key.alt && !key.meta) return@onPreviewKeyEvent false
                        if (key.key !in ASSIGNABLE_KEYS) return@onPreviewKeyEvent true
                        held = event.key
                        reassignment = null
                        if (first == null && !key.ctrl && !key.meta && !key.alt &&
                            key.key.keyCode !in Key.F1.keyCode..Key.F12.keyCode
                        ) {
                            warning = "Use a modifier or a function key"
                        } else if (twoSteps && first == null) {
                            first = key
                            warning = null
                        } else {
                            val candidate = first?.copy(second = key) ?: key
                            val taken = conflicts(candidate)
                            warning = null
                            when {
                                taken.isEmpty() -> {
                                    onRecorded(candidate, emptyMap())
                                }

                                edit.action in taken.values -> {
                                    warning =
                                        "This action already uses that shortcut or prefix"
                                }

                                else -> {
                                    reassignment = Reassignment(candidate, taken)
                                }
                            }
                            first = null
                        }
                        true
                    }.focusable(),
        )
        if (pending != null) {
            IntelliJButton(
                "Reassign",
                { onRecorded(pending.candidate, pending.conflicts) },
                style = ButtonStyle.PRIMARY,
            )
        }
        IntelliJCheckbox(
            checked = twoSteps,
            label = "Two steps",
            onCheckedChange = {
                twoSteps = it
                reassignment = null
                first = null
                warning = null
                held = null
            },
        )
    }
}

@Composable
private fun KeymapActionRow(
    name: String,
    keys: List<KeyboardShortcut>,
    isCustom: Boolean,
    inheritedOverride: Boolean,
    recordingIndex: Int?,
    onEdit: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onReset: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    when {
                        recordingIndex != null -> LocalIntelliJColors.current.accentSubtle
                        isHovered -> LocalIntelliJColors.current.surfaceHover
                        else -> Color.Transparent
                    },
                ).hoverable(interactionSource)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            text = name,
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (isCustom || inheritedOverride) {
            Text(
                text = if (inheritedOverride) "inherited" else "custom",
                color = LocalIntelliJColors.current.textLink,
                fontSize = 10.sp,
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            repeat(keys.size.coerceAtLeast(1)) { index ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Text(
                        text = keys.getOrNull(index)?.toDisplayString(DefaultKeymap.isMac) ?: "Unassigned",
                        color = LocalIntelliJColors.current.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = JetaProgFonts.codeFont,
                        modifier =
                            Modifier
                                .border(Dimensions.splitterThickness.dp, LocalIntelliJColors.current.inputBorder, shape)
                                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
                    )
                    IntelliJButton(if (recordingIndex == index) "Cancel" else "Modify", { onEdit(index) })
                    if (keys.isNotEmpty()) IntelliJButton("Remove", { onRemove(index) })
                }
            }
        }
        if (keys.isNotEmpty()) {
            IntelliJButton(if (recordingIndex == keys.size) "Cancel" else "Add", { onEdit(keys.size) })
        }
        if (isCustom) IntelliJButton("Reset", onReset)
    }
}
