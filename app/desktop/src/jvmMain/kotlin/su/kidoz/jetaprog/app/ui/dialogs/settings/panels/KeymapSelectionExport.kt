package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import su.kidoz.jetaprog.app.keymap.KeymapFile
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.keymap.ideaActions
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.nio.file.Path

/** Preview the exact action lists being saved, including any rows hidden by a comparison filter. */
@Composable
internal fun KeymapSelectionExport(
    actions: List<String>,
    left: ResolvedKeymap,
    right: ResolvedKeymap,
    leftLabel: String,
    rightLabel: String,
    chooseFile: (String?) -> Path?,
    onBack: () -> Unit,
) {
    var fromLeft by remember { mutableStateOf(true) }
    val source = if (fromLeft) left else right
    val name = if (fromLeft) leftLabel else rightLabel
    val scope = rememberCoroutineScope()
    val transfer =
        remember(source, name, actions) {
            KeymapTransfer(scope, KeymapFile.fromSelection(name, source, actions), selectionOnly = true)
        }
    val supported = remember(actions) { actions.intersect(ideaActions.values.toSet()) }
    val available = !transfer.busy && transfer.replace == null
    val colors = LocalIntelliJColors.current
    val gap = Arrangement.spacedBy(Spacing.sm.dp)
    val back = remember { FocusRequester() }
    LaunchedEffect(Unit) { back.requestFocus() }
    Column(
        modifier =
            Modifier.fillMaxSize().onPreviewKeyEvent {
                val escape = it.type == KeyEventType.KeyDown && it.key == Key.Escape
                if (escape && !transfer.busy) {
                    if (transfer.replace != null) transfer.cancelReplacement() else onBack()
                }
                escape
            },
        verticalArrangement = gap,
    ) {
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (actions.size == 1) "Export 1 action" else "Export ${actions.size} actions",
                modifier = Modifier.weight(1f).semantics { heading() },
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            IntelliJButton("Back to Compare", onBack, Modifier.focusRequester(back), enabled = available)
        }
        IntelliJDropdown(
            selectedItem = fromLeft,
            items = listOf(true, false),
            onItemSelected = { fromLeft = it },
            label = "Export from",
            itemToString = { if (it) "Left · $leftLabel" else "Right · $rightLabel" },
            enabled = available,
        )
        Text(
            "JSON uses the ${source.preset.label} base. XML uses the IntelliJ IDEA base.",
            color = colors.textSecondary,
            fontSize = 12.sp,
        )
        if (supported.size < actions.size) {
            Text(
                "XML skips JetaProg-only actions (${actions.size - supported.size}).",
                color = colors.warning,
                fontSize = 12.sp,
            )
        }
        ShortcutComparisonTable(
            actions = actions,
            left = source::shortcutList,
            right = { if (it in supported) source.shortcutList(it) else "Skipped" },
            leftLabel = "JSON",
            rightLabel = "IntelliJ XML",
            modifier = Modifier.weight(1f),
        )
        transfer.Feedback()
        if (transfer.replace != null) {
            transfer.ConfirmReplacement()
        } else {
            Row(horizontalArrangement = gap) {
                IntelliJButton("Export JSON…", { transfer.export("json", chooseFile) }, enabled = available)
                IntelliJButton("Export XML…", {
                    transfer.export("xml", chooseFile)
                }, enabled = available && supported.isNotEmpty())
            }
        }
    }
}
