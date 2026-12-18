package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorTab
import java.awt.datatransfer.StringSelection

@Composable
internal fun DiskChangeBar(
    tab: EditorTab,
    version: Int,
    local: String,
    onIntent: (EditorIntent) -> Unit,
    focusEditor: () -> Unit,
) {
    val change = tab.diskChange ?: return
    val colors = LocalIntelliJColors.current
    var comparing by remember(tab.uri) { mutableStateOf(false) }
    FlowRow(
        Modifier
            .fillMaxWidth()
            .background(colors.warningMuted)
            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "File changed on disk · Local text kept",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = colors.textPrimary,
        )
        IntelliJButton("Compare", { comparing = true })
    }
    if (!comparing) return
    // A second watcher event refreshes the comparison and revokes any open discard prompt.
    key(change, version, tab.replacementPreview, local) {
        var confirming by remember { mutableStateOf(false) }
        if (confirming) {
            val loss = if (tab.replacementPreview != null) "the draft and any unsaved edits" else "your editor contents"
            ConfirmationDialog(
                title = "Reload from disk?",
                message = "Reloading ${tab.name} discards $loss and clears undo history.",
                confirmLabel = "Reload from disk",
                onDismiss = { confirming = false },
                onConfirm = {
                    comparing = false
                    onIntent(EditorIntent.ReloadComparedFile(tab.uri, version, tab.replacementPreview, change))
                    focusEditor()
                },
            )
        } else {
            DiskComparison(
                name = tab.name,
                local = local,
                disk = change.content,
                draft = tab.replacementPreview != null,
                reload = { confirming = true },
                keep = {
                    comparing = false
                    focusEditor()
                },
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DiskComparison(
    name: String,
    local: String,
    disk: String,
    draft: Boolean,
    reload: () -> Unit,
    keep: () -> Unit,
    saveCopy: (() -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val editorLines = remember(local) { local.lines() }
    val diskLines = remember(disk) { disk.lines() }
    val count = maxOf(editorLines.size, diskLines.size)
    val first =
        remember(local, disk) {
            (0 until count).firstOrNull { editorLines.getOrNull(it) != diskLines.getOrNull(it) }
        }
    val summary =
        when {
            first != null -> "First difference at line ${first + 1}"
            local == disk -> "Both versions have the same text"
            else -> "Only line endings differ"
        }
    val board = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copyStatus by remember { mutableStateOf("Copy local text") }
    IntelliJDialog(
        onDismissRequest = keep,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogSettingsWidth.dp,
    ) {
        val safe = remember { FocusRequester() }
        LaunchedEffect(Unit) { safe.requestFocus() }
        Column(
            Modifier.fillMaxWidth().padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Text("Compare · $name", color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(summary, color = colors.textSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text(if (draft) "Editor with draft" else "Editor", Modifier.weight(1f), color = colors.textPrimary)
                Text("On disk", Modifier.weight(1f), color = colors.textPrimary)
            }
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).heightIn(max = Dimensions.dialogFilePickerListHeight.dp),
                state = rememberLazyListState(initialFirstVisibleItemIndex = first ?: 0),
            ) {
                items(count) { index ->
                    val left = editorLines.getOrNull(index)
                    val right = diskLines.getOrNull(index)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        ComparisonLine(index, left, left != right, Modifier.weight(1f))
                        ComparisonLine(index, right, left != right, Modifier.weight(1f))
                    }
                }
            }
            Text(
                if (saveCopy != null) {
                    "Save the editor version under a new name to keep both files. Reload replaces the editor text."
                } else if (draft) {
                    "Copy includes the draft. To save it separately, use Save As."
                } else {
                    "Copy the full editor text before reloading, or keep editing and use Save As."
                },
                color = colors.textSecondary,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                IntelliJButton(
                    copyStatus,
                    {
                        scope.launch {
                            copyStatus =
                                try {
                                    board.setClipEntry(ClipEntry(StringSelection(local)))
                                    "Copied"
                                } catch (_: IllegalStateException) {
                                    "Retry copy"
                                }
                        }
                    },
                )
                IntelliJButton("Reload…", reload)
                if (saveCopy == null) {
                    IntelliJButton("Keep editing", keep, Modifier.focusRequester(safe), style = ButtonStyle.PRIMARY)
                } else {
                    IntelliJButton("Back", keep, Modifier.focusRequester(safe))
                    IntelliJButton(
                        if (draft) "Save draft as…" else "Save copy as…",
                        saveCopy,
                        style = ButtonStyle.PRIMARY,
                    )
                }
            }
        }
    }
}

@Composable
private fun ComparisonLine(
    index: Int,
    line: String?,
    changed: Boolean,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    Row(modifier.background(if (changed) colors.warningMuted else colors.editorBackground).padding(Spacing.xs.dp)) {
        if (line != null) {
            Text("${index + 1}  ", fontFamily = JetaProgFonts.codeFont, color = colors.textSecondary)
            Text(line, fontFamily = JetaProgFonts.codeFont, color = colors.textPrimary)
        }
    }
}
