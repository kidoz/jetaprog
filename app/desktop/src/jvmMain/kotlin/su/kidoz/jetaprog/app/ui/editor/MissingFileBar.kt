package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerRequest
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.needsRecovery
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.RecoverySource
import java.io.File

internal fun recoveryRequest(editor: EditorState): FilePickerRequest? {
    val tab = editor.activeTab?.takeIf { it.needsRecovery } ?: return null
    return recoveryRequest(RecoverySource(tab, editor.documentVersion))
}

internal fun recoveryRequest(source: RecoverySource): FilePickerRequest {
    val file =
        File(
            source.tab.uri.value
                .filePath(),
        )
    val dot = file.name.lastIndexOf('.').takeIf { it > 0 } ?: file.name.length
    val name = file.name.take(dot) + "-recovered" + file.name.drop(dot)
    return FilePickerRequest.saveFileAs(file.parent.orEmpty(), name, source)
}

@Composable
internal fun MissingFileBar(
    tabs: State<List<EditorTab>>,
    activeIndex: Int,
    saveAs: () -> Unit,
    recheck: (String) -> Unit,
) {
    val tab = tabs.value.getOrNull(activeIndex)?.takeIf { it.isMissing } ?: return
    val colors = LocalIntelliJColors.current
    val draft = tab.replacementPreview != null
    FlowRow(
        Modifier
            .fillMaxWidth()
            .background(colors.warningMuted)
            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(
                "File missing · ${tab.name}",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (draft) "Save the full file with your draft at a new path." else "Your text is still in the editor.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJButton("Check again", { recheck(tab.uri.value.filePath()) })
            IntelliJButton(if (draft) "Save draft as…" else "Save As…", saveAs, style = ButtonStyle.PRIMARY)
        }
    }
}
