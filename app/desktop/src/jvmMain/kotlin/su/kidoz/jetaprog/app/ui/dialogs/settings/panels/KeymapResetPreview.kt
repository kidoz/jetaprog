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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.dialogs.settings.label
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.KeymapSettings

/** Compare effective bindings, including actions freed by the removal of a conflicting override. */
@Composable
internal fun KeymapResetPreview(
    settings: KeymapSettings,
    parent: KeymapSettings,
    scope: SettingsScope,
    before: ResolvedKeymap,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val after = remember(settings, parent) { settings.resetAllShortcuts().resolve(parent).resolveBindings() }
    val actions =
        remember(settings, before, after) {
            val overrides = settings.localOverrideActions
            (ACTION_DISPLAY_NAMES.keys + overrides).filter { it in overrides || before.keys(it) != after.keys(it) }
        }
    val target =
        when {
            settings.selectedProfile != null -> {
                "Only the “${settings.label}” preset will be reset."
            }

            settings.preset == null && parent.selectedProfile != null -> {
                "Remove local overrides for “${parent.label}” and the built-in layouts. The inherited preset stays intact."
            }

            else -> {
                "Remove overrides shared by all three built-in layouts. Named presets stay intact."
            }
        }
    val colors = LocalIntelliJColors.current
    val cancel = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { cancel.requestFocus() }
    Column(
        modifier =
            Modifier.fillMaxSize().onPreviewKeyEvent {
                val escape = it.type == KeyEventType.KeyDown && it.key == Key.Escape
                if (escape) onCancel()
                escape
            },
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            "Reset all shortcuts?",
            modifier = Modifier.semantics { heading() },
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
        )
        Text("${scope.label} · $target", color = colors.textSecondary, fontSize = 12.sp)
        ResetRow("Action", "Current", "After reset", header = true)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(state = list) {
                items(actions, key = { it }) { action ->
                    ResetRow(
                        ACTION_DISPLAY_NAMES[action] ?: action,
                        before.shortcutList(action),
                        after.shortcutList(action),
                    )
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            val count = if (actions.size == 1) "1 affected action" else "${actions.size} affected actions"
            Text(
                "$count · Choose Apply or OK to save",
                Modifier.weight(1f),
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
            IntelliJButton("Cancel", onCancel, Modifier.focusRequester(cancel))
            IntelliJButton("Reset All", onConfirm, style = ButtonStyle.DANGER)
        }
    }
}

@Composable
private fun ResetRow(
    action: String,
    current: String,
    after: String,
    header: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    val background = if (header) Modifier.background(colors.surfaceHover) else Modifier
    Row(
        modifier = background.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        listOf(action, current, after).forEachIndexed { index, text ->
            Text(
                text,
                modifier = Modifier.weight(1f),
                color = if (!header && index == 1) colors.textSecondary else colors.textPrimary,
                fontFamily = if (header || index == 0) null else JetaProgFonts.codeFont,
                fontWeight = if (header) FontWeight.Medium else FontWeight.Normal,
                fontSize = 12.sp,
            )
        }
    }
}
