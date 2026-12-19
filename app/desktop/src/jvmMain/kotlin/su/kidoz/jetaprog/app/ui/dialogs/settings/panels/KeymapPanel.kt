package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.ASSIGNABLE_KEYS
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toKeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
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
import su.kidoz.jetaprog.settings.model.ShortcutSpec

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
    var recording by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val colors = LocalIntelliJColors.current
    val inherited = parent.preset ?: KeymapPreset.INTELLIJ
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
        recording?.let { action ->
            ShortcutRecorder(
                action = action,
                owner = { spec -> spec.toKeyboardShortcut()?.let(bindings::owner) },
                onCancel = { recording = null },
                onRecorded = {
                    recording = null
                    onIntent(SettingsIntent.SetShortcut(action, it))
                },
            )
        }
        val rows =
            ACTION_DISPLAY_NAMES.mapNotNull { (action, name) ->
                val label = bindings.shortcutList(action)
                val filter = query.trim()
                if (name.contains(filter, true) || label.contains(filter, true)) Triple(action, name, label) else null
            }
        if (rows.isEmpty()) Text("No matching actions", color = colors.textMuted, fontSize = 12.sp)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            items(rows, key = { it.first }) { (action, name, label) ->
                KeymapActionRow(
                    actionName = name,
                    shortcutText = label,
                    isCustom = action in settings.customShortcuts,
                    isRecording = recording == action,
                    onModifyClick = { recording = if (recording == action) null else action },
                    onResetClick = {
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
    action: String,
    owner: (ShortcutSpec) -> String?,
    onCancel: () -> Unit,
    onRecorded: (ShortcutSpec) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val panelFindFocus = LocalPanelFindFocus.current
    var warning by remember(action) { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(panelFindFocus) {
        panelFindFocus?.value = true
        onDispose { panelFindFocus?.value = false }
    }
    LaunchedEffect(action) { focus.requestFocus() }
    Text(
        text = warning ?: "Press keys for ${ACTION_DISPLAY_NAMES[action]} · Esc to cancel",
        color = if (warning == null) LocalIntelliJColors.current.textLink else LocalIntelliJColors.current.error,
        fontSize = 12.sp,
        modifier =
            Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged {
                    if (focused && !it.isFocused) onCancel()
                    focused = it.isFocused
                }.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    if (event.key == Key.Escape) {
                        onCancel()
                        return@onPreviewKeyEvent true
                    }
                    val spec = shortcutFromEvent(event) ?: return@onPreviewKeyEvent true
                    val conflict = owner(spec)
                    when {
                        !spec.ctrl && !spec.meta && !spec.alt &&
                            spec.keyCode !in Key.F1.keyCode..Key.F12.keyCode -> {
                            warning = "Use a modifier or a function key. Esc cancels."
                        }

                        conflict != null && conflict != action -> {
                            warning =
                                "Already used by ${ACTION_DISPLAY_NAMES[conflict] ?: conflict}. Esc cancels."
                        }

                        else -> {
                            onRecorded(spec)
                        }
                    }
                    true
                }.focusable(),
    )
}

@Composable
private fun KeymapActionRow(
    actionName: String,
    shortcutText: String,
    isCustom: Boolean,
    isRecording: Boolean,
    onModifyClick: () -> Unit,
    onResetClick: () -> Unit,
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
                        isRecording -> LocalIntelliJColors.current.accentSubtle
                        isHovered -> LocalIntelliJColors.current.surfaceHover
                        else -> Color.Transparent
                    },
                ).hoverable(interactionSource)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            text = actionName,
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
        Text(
            text = shortcutText,
            color =
                if (isRecording) {
                    LocalIntelliJColors.current.textLink
                } else {
                    LocalIntelliJColors.current.textSecondary
                },
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = JetaProgFonts.codeFont,
            modifier =
                Modifier
                    .border(
                        Dimensions.splitterThickness.dp,
                        LocalIntelliJColors.current.inputBorder,
                        shape,
                    ).clip(shape)
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
        )
        IntelliJButton(text = if (isRecording) "Cancel" else "Modify", onClick = onModifyClick)
        if (isCustom) {
            IntelliJButton(text = "Reset", onClick = onResetClick)
        }
    }
}

/**
 * Converts a recorded key event into a persisted shortcut spec, or null when
 * the pressed key is not assignable (modifier-only chords, unknown keys).
 */
private fun shortcutFromEvent(event: KeyEvent): ShortcutSpec? {
    val keyCode = event.key.keyCode
    if (ASSIGNABLE_KEYS.none { it.keyCode == keyCode }) return null
    return ShortcutSpec(
        keyCode = keyCode,
        ctrl = event.isCtrlPressed,
        shift = event.isShiftPressed,
        alt = event.isAltPressed,
        meta = event.isMetaPressed,
    )
}
