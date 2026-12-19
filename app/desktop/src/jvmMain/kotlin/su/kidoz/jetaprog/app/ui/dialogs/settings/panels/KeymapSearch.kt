package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.ASSIGNABLE_KEYS
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.DoubleShiftGesture
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.keymap.ShortcutConflict
import su.kidoz.jetaprog.app.keymap.doubleShift
import su.kidoz.jetaprog.app.keymap.stroke
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.inputFrame
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal enum class KeymapStatus(
    val label: String,
    val emptyMessage: String,
) {
    ALL("All actions", "No matching actions"),
    CUSTOMIZED("Customized", "No customized actions"),
    UNASSIGNED("Unassigned", "All actions have shortcuts"),
    CONFLICTING("Conflicting", "No shortcut conflicts"),
}

/** Text and physical shortcuts have different matching rules. Keep the text for Escape. */
internal data class KeymapFilter(
    val status: KeymapStatus = KeymapStatus.ALL,
    val query: String = "",
    val byShortcut: Boolean = false,
    val shortcut: KeyboardShortcut? = null,
) {
    fun matches(
        bindings: ResolvedKeymap,
        action: String,
        name: String,
        conflicts: List<ShortcutConflict>,
    ): Boolean {
        val included =
            when (status) {
                KeymapStatus.ALL -> true
                KeymapStatus.CUSTOMIZED -> action in bindings.custom
                KeymapStatus.UNASSIGNED -> bindings.keys(action).isEmpty()
                KeymapStatus.CONFLICTING -> conflicts.isNotEmpty()
            }
        if (!included) return false
        if (!byShortcut && name.contains(query.trim(), ignoreCase = true)) return true
        if (!byShortcut && bindings.shortcutList(action).contains(query.trim(), ignoreCase = true)) return true
        if (byShortcut && (shortcut == null || bindings.keys(action).any(::matchesKey))) return true
        return status == KeymapStatus.CONFLICTING &&
            conflicts.any { matchesKey(it.activeKey) || matchesKey(it.blockedKey) }
    }

    private fun matchesKey(key: KeyboardShortcut): Boolean =
        if (byShortcut) {
            key == shortcut || key.copy(second = null) == shortcut
        } else {
            key.toDisplayString(DefaultKeymap.isMac).contains(query.trim(), ignoreCase = true)
        }

    fun emptyMessage(): String {
        val searching = if (byShortcut) shortcut != null else query.isNotBlank()
        if (!searching) return status.emptyMessage
        if (status != KeymapStatus.ALL) return "No matching actions in ${status.label}"
        return if (byShortcut) "No action uses this shortcut" else status.emptyMessage
    }
}

@Composable
internal fun KeymapSearch(
    filter: KeymapFilter,
    bindings: ResolvedKeymap,
    onChange: ((KeymapFilter) -> KeymapFilter) -> Unit,
    onSearchFocus: (Boolean) -> Unit,
    onFilterFocus: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJDropdown(
            selectedItem = filter.status,
            items = KeymapStatus.entries,
            onItemSelected = { status -> onChange { it.copy(status = status) } },
            itemToString = { it.label },
            accessibleLabel = "Filter actions",
            modifier = Modifier.width(Dimensions.settingsScopeWidth.dp),
        )
        if (!filter.byShortcut) {
            IntelliJTextField(
                value = filter.query,
                onValueChange = { text -> onChange { it.copy(query = text) } },
                placeholder = "Filter by action or shortcut",
                inputModifier = Modifier.onFocusChanged { onFilterFocus(it.isFocused) },
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Find by Shortcut", { onChange { it.copy(byShortcut = true) } })
            return@Row
        }
        val focus = remember { FocusRequester() }
        var focused by remember { mutableStateOf(false) }
        val gesture = remember(focused) { DoubleShiftGesture() }
        var held by remember(focused) { mutableStateOf<Key?>(null) }
        val shortcut = filter.shortcut
        val prefix = shortcut?.takeIf { bindings.isPrefix(it) }
        val prompt =
            when {
                !focused -> "Click to enter a shortcut"
                prefix != null -> "Press the second key"
                shortcut == null -> "Press a shortcut"
                else -> "Press another shortcut"
            }

        fun close(clear: Boolean) {
            onSearchFocus(false)
            onChange { it.copy(byShortcut = false, shortcut = null, query = if (clear) "" else it.query) }
        }

        LaunchedEffect(Unit) { focus.requestFocus() }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            modifier =
                Modifier
                    .weight(1f)
                    .inputFrame(enabled = true)
                    .focusRequester(focus)
                    .onFocusChanged {
                        focused = it.isFocused
                        onSearchFocus(focused)
                    }.onPreviewKeyEvent { event ->
                        if (gesture.onKeyEvent(event)) {
                            onChange { it.copy(shortcut = doubleShift) }
                            return@onPreviewKeyEvent true
                        }
                        if (event.type == KeyEventType.KeyUp && event.key == held) held = null
                        if (event.type != KeyEventType.KeyDown || held == event.key) return@onPreviewKeyEvent true
                        val key = event.stroke()
                        if (key.key == Key.Escape) {
                            close(clear = false)
                            return@onPreviewKeyEvent true
                        }
                        if (key.key == Key.Tab && !key.ctrl && !key.meta && !key.alt) return@onPreviewKeyEvent false
                        if (key.key !in ASSIGNABLE_KEYS) return@onPreviewKeyEvent true
                        held = key.key
                        // Both presses can arrive before the first result is drawn.
                        onChange { current ->
                            val first = current.shortcut?.takeIf(bindings::isPrefix)
                            current.copy(shortcut = first?.copy(second = key) ?: key)
                        }
                        true
                    }.clickable { focus.requestFocus() }
                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        ) {
            if (shortcut != null) {
                Text(
                    shortcut.toDisplayString(DefaultKeymap.isMac),
                    color = LocalIntelliJColors.current.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 12.sp,
                )
            }
            Text(
                if (focused) "$prompt · Esc to exit" else prompt,
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
        }
        IntelliJButton(if (shortcut == null) "Cancel" else "Clear", { close(clear = shortcut != null) })
    }
}
