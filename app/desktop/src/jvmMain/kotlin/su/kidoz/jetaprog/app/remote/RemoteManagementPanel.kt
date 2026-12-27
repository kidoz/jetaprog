package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ColumnScope.RemoteManagementPanel(
    state: ExplorerState,
    management: ManagementState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val change = management.change
    if (change == null && management.trash != null) {
        Text("/${state.folder}", color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
        key(management.offset) { TrashList(management, management.trash, dispatch) }
        return
    }
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
        verticalArrangement = space,
    ) {
        val entry = management.item ?: change?.entry
        val path = if (entry == null) state.folder else state.relative(entry.name)
        Text("/$path", color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
        if (entry?.folder == true) {
            Text("This affects the entire folder, including hidden files.", color = colors.warning)
        }
        Text("Local files and drafts stay at their current paths.", color = colors.textSecondary)
        if (change == null) {
            FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                IntelliJButton("Rename…", { dispatch(ManagementIntent.Choose(FileOperation.RENAME)) })
                IntelliJButton("Move…", { dispatch(ManagementIntent.Choose(FileOperation.MOVE)) })
                IntelliJButton("Delete…", { dispatch(ManagementIntent.Choose(FileOperation.DELETE)) })
            }
        } else if (change.kind == FileOperation.DELETE) {
            ConfirmAction(
                "Move this item to .jetaprog-trash in its current folder? You can restore it from Trash.",
                change.kind.button,
                { dispatch(ExplorerIntent.Back) },
            ) { dispatch(ManagementIntent.Apply) }
        } else {
            ChangeForm(state.folder, change, dispatch)
        }
    }
}

@Composable
private fun ChangeForm(
    folder: String,
    change: FolderChange,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val problem = change.problem(folder)
    val label =
        when (change.kind) {
            FileOperation.MOVE -> "Destination folder"
            FileOperation.RESTORE -> "Restore as"
            FileOperation.RENAME -> "New name"
            FileOperation.FILE -> "File name"
            FileOperation.FOLDER -> "Folder name"
            FileOperation.DELETE -> return
        }
    if (change.kind == FileOperation.MOVE) {
        Text("Enter an existing path from the workspace root. Leave blank for the root.", color = colors.textSecondary)
    }
    IntelliJTextField(
        change.value,
        { dispatch(ManagementIntent.Type(it)) },
        label = label,
        inputModifier = Modifier.focusRequester(focus),
        error = problem?.takeUnless { change.value.isEmpty() || change.value == change.entry?.name },
    )
    if (problem == null) {
        Text("To /${change.destination(folder)}", color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
    }
    IntelliJButton(
        change.kind.button,
        { dispatch(ManagementIntent.Apply) },
        style = ButtonStyle.PRIMARY,
        enabled = problem == null,
    )
}

@Composable
private fun ColumnScope.TrashList(
    management: ManagementState,
    page: FolderPage,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val format = remember { DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm:ss").withZone(ZoneId.systemDefault()) }
    if (page.total == 0) Text("No items to restore in this folder.", color = colors.textSecondary)
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        items(page.entries, key = { it.slot }) { item ->
            val time = Instant.ofEpochMilli(item.slot.substringBefore('-').toLong())
            val type = if (item.folder) "Folder" else "File"
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                    Text("$type · ${format.format(time)}", color = colors.textSecondary)
                }
                IntelliJButton("Restore…", { dispatch(ManagementIntent.Recover(item.slot)) })
            }
            HorizontalDivider(color = colors.border)
        }
    }
    FlowRow(
        horizontalArrangement = space,
        verticalArrangement = space,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val offset = management.offset
        val count = if (page.total == 1) "1 item" else "${page.total} items"
        Text("$count · ${management.skipped} skipped", color = colors.textSecondary)
        if (offset > 0) {
            IntelliJButton("Previous page", { dispatch(ManagementIntent.Trash(offset - FOLDER_PAGE_SIZE)) })
        }
        if (offset + page.entries.size < page.total) {
            IntelliJButton("Next page", { dispatch(ManagementIntent.Trash(offset + FOLDER_PAGE_SIZE)) })
        }
        IntelliJButton("Refresh", { dispatch(ManagementIntent.Trash()) })
    }
}
