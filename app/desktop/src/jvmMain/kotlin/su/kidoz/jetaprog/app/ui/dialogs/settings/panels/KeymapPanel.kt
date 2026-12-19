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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.stroke
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.LocalPanelFindFocus
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings

private data class ShortcutEdit(
    val action: String,
    val index: Int,
)

private val KeymapPreset.label: String
    get() =
        when (this) {
            KeymapPreset.INTELLIJ -> "IntelliJ IDEA"
            KeymapPreset.VS_CODE -> "VS Code"
            KeymapPreset.CLASSIC -> "JetaProg Classic"
        }

/** Preview pending changes against the inherited keymap before Apply or OK. */
@Composable
public fun KeymapPanel(
    settings: KeymapSettings,
    onIntent: (SettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
    parent: KeymapSettings = KeymapSettings.DEFAULT,
) {
    val bindings = remember(settings, parent) { settings.resolve(parent).resolveBindings() }
    var recording by remember(settings, parent) { mutableStateOf<ShortcutEdit?>(null) }
    var query by remember { mutableStateOf("") }
    val colors = LocalIntelliJColors.current
    val inherited = parent.preset ?: KeymapPreset.INTELLIJ

    fun save(
        action: String,
        keys: List<KeyboardShortcut>,
    ) {
        recording = null
        onIntent(SettingsIntent.SetShortcut(action, keys.first().toSpec(), keys.drop(1).map { it.toSpec() }))
    }

    Column(
        modifier = modifier.fillMaxSize().padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJDropdown(
                selectedItem = bindings.preset,
                items = KeymapPreset.entries,
                onItemSelected = {
                    recording = null
                    onIntent(SettingsIntent.SetKeymapPreset(it))
                },
                itemToString = { it.label },
                accessibleLabel = "Keymap preset",
                modifier = Modifier.weight(1f),
            )
            if (settings.preset != null) {
                IntelliJButton("Inherit", { onIntent(SettingsIntent.SetKeymapPreset(null)) })
            }
        }
        Text(
            text = "Inherited preset · ${inherited.label}. Custom shortcuts apply across presets.",
            color = colors.textMuted,
            fontSize = 11.sp,
        )
        IntelliJTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Filter by action or shortcut",
            modifier = Modifier.fillMaxWidth(),
        )
        recording?.let { edit ->
            val keys = bindings.keys(edit.action)
            ShortcutRecorder(
                edit = edit,
                conflict = { bindings.conflict(it, keys.getOrNull(edit.index)) },
                onCancel = { recording = null },
                onRecorded = { shortcut ->
                    val updated = keys.toMutableList()
                    if (edit.index == keys.size) updated.add(shortcut) else updated[edit.index] = shortcut
                    save(edit.action, updated)
                },
            )
        }
        val rows =
            ACTION_DISPLAY_NAMES.mapNotNull { (action, name) ->
                val label = bindings.shortcutList(action)
                val filter = query.trim()
                if (name.contains(filter, true) || label.contains(filter, true)) action to name else null
            }
        if (rows.isEmpty()) Text("No matching actions", color = colors.textMuted, fontSize = 12.sp)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            items(rows, key = { it.first }) { (action, name) ->
                val keys = bindings.keys(action)
                KeymapActionRow(
                    name = name,
                    keys = keys,
                    isCustom = action in settings.customShortcuts,
                    recordingIndex = recording?.takeIf { it.action == action }?.index,
                    onEdit = { index ->
                        val edit = ShortcutEdit(action, index)
                        recording = if (recording == edit) null else edit
                    },
                    onRemove = { index -> save(action, keys.filterIndexed { i, _ -> i != index }) },
                    onReset = {
                        recording = null
                        onIntent(SettingsIntent.ResetShortcut(action))
                    },
                )
            }
        }
    }
}

@Composable
private fun ShortcutRecorder(
    edit: ShortcutEdit,
    conflict: (KeyboardShortcut) -> String?,
    onCancel: () -> Unit,
    onRecorded: (KeyboardShortcut) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val panelFindFocus = LocalPanelFindFocus.current
    var warning by remember(edit) { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    var twoSteps by remember(edit) { mutableStateOf(false) }
    var first by remember(edit) { mutableStateOf<KeyboardShortcut?>(null) }
    var held by remember(edit) { mutableStateOf<Key?>(null) }
    DisposableEffect(panelFindFocus) {
        panelFindFocus?.value = true
        onDispose { panelFindFocus?.value = false }
    }
    LaunchedEffect(edit, twoSteps) { focus.requestFocus() }
    val name = ACTION_DISPLAY_NAMES[edit.action]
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
                }.focusGroup(),
    ) {
        Text(
            text = "${warning ?: prompt} · Esc to cancel",
            color = if (warning == null) LocalIntelliJColors.current.textLink else LocalIntelliJColors.current.error,
            fontSize = 12.sp,
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyUp && held == event.key) held = null
                        if (event.type != KeyEventType.KeyDown || held == event.key) return@onPreviewKeyEvent true
                        if (event.key == Key.Escape) {
                            onCancel()
                            return@onPreviewKeyEvent true
                        }
                        val key = event.stroke()
                        if (key.key == Key.Tab && !key.ctrl && !key.alt && !key.meta) return@onPreviewKeyEvent false
                        if (key.key !in ASSIGNABLE_KEYS) return@onPreviewKeyEvent true
                        held = event.key
                        if (first == null && !key.ctrl && !key.meta && !key.alt &&
                            key.key.keyCode !in Key.F1.keyCode..Key.F12.keyCode
                        ) {
                            warning = "Use a modifier or a function key"
                        } else if (twoSteps && first == null) {
                            first = key
                            warning = null
                        } else {
                            val candidate = first?.copy(second = key) ?: key
                            val owner = conflict(candidate)
                            when (owner) {
                                null -> onRecorded(candidate)
                                edit.action -> warning = "This action already uses that shortcut or prefix"
                                else -> warning = "Already used by ${ACTION_DISPLAY_NAMES[owner] ?: owner}"
                            }
                            first = null
                        }
                        true
                    }.focusable(),
        )
        IntelliJCheckbox(
            checked = twoSteps,
            label = "Two steps",
            onCheckedChange = {
                twoSteps = it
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
        if (isCustom) {
            Text(
                text = "custom",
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
                    if (keys.size > 1) IntelliJButton("Remove", { onRemove(index) })
                }
            }
        }
        if (keys.isNotEmpty()) {
            IntelliJButton(if (recordingIndex == keys.size) "Cancel" else "Add", { onEdit(keys.size) })
        }
        if (isCustom) IntelliJButton("Reset", onReset)
    }
}
