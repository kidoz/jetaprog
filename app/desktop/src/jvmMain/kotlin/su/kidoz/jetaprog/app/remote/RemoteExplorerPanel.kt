package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val PREVIEW_LIMIT = 65536

private fun fileSize(size: Int): String = if (size < 1024) "$size B" else "${(size + 1023) / 1024} KiB"

@Composable
internal fun RemoteExplorerPanel(
    target: SshEndpoint,
    state: ExplorerState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val back = { dispatch(if (state.busy == null) ExplorerIntent.Back else ExplorerIntent.Cancel) }
    val list = key(state.folder, state.offset) { rememberLazyListState() }
    val matches = key(state.search?.query, state.search?.results) { rememberLazyListState() }
    val history = state.git?.log
    val commits =
        key(history?.query) {
            rememberLazyListState(history?.selectedIndex ?: 0)
        }
    val stashList =
        key(
            state.git
                ?.stash
                ?.list
                ?.token,
        ) { rememberLazyListState() }
    val stashFiles =
        key(
            state.git
                ?.stash
                ?.detail
                ?.token,
        ) { rememberLazyListState() }
    val changedFiles = key(history?.detail?.revision, history?.base) { rememberLazyListState() }
    DialogOverlay(true, back) {
        DialogContainer(
            Modifier.width(Dimensions.dialogSettingsWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Column(verticalArrangement = space) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                    val title =
                        when {
                            state.git?.branchAction == GitAction.RESOLVE -> "Saving resolution"
                            state.git?.conflict != null -> state.git.conflict.title
                            state.git?.worktrees != null -> state.git.worktrees.title
                            state.git?.integration != null -> state.git.integration.title
                            state.git?.stash != null -> state.git.stash.title
                            state.git?.commit != null -> state.git.commit.title
                            state.git?.sync != null -> state.git.sync.title
                            state.git?.branches != null -> state.git.branches.title
                            state.git?.log != null -> state.git.log.title
                            state.git?.status?.diff != null -> "Remote Git diff"
                            state.git != null -> "Remote Git"
                            state.comparison != null -> "Compare with host"
                            state.management != null -> state.management.title
                            state.history != null -> "Edit history"
                            state.edit?.latest != null -> "Review remote save"
                            state.edit != null -> "Edit remote file"
                            state.reviewing -> "Review downloads"
                            state.preview != null -> "Read-only preview"
                            state.replacing?.result != null -> "Replacement results"
                            state.replacing?.changes?.isNotEmpty() == true -> "Review replacements"
                            state.replacing != null -> "Replace remote text"
                            state.search != null -> "Search remote files"
                            else -> "Remote files"
                        }
                    Text(
                        title,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    val action =
                        when {
                            state.busy != null || state.management?.change != null -> "Cancel"
                            state.git?.conflict != null -> state.git.conflict.backLabel
                            state.git?.worktrees != null -> state.git.worktrees.backLabel
                            state.git?.integration != null -> state.git.integration.backLabel
                            state.git?.stash != null -> state.git.stash.backLabel
                            state.git?.commit != null -> state.git.commit.backLabel
                            state.git?.sync != null -> state.git.sync.backLabel
                            state.git?.branches != null -> state.git.branches.backLabel
                            state.git?.log != null -> state.git.log.backLabel
                            state.git?.status?.diff != null -> "Back to changes"
                            state.git != null -> "Back to folder"
                            state.comparison != null -> "Back"
                            state.management != null -> "Back to folder"
                            state.edit?.latest != null -> "Back to editor"
                            state.edit?.discarding == true -> "Cancel"
                            state.edit != null || state.history != null -> "Back to preview"
                            state.replacing != null -> state.replacing.backLabel
                            state.search != null && state.preview != null -> "Back to results"
                            state.reviewing || state.preview != null || state.search != null -> "Back to folder"
                            else -> "Back to workspace"
                        }
                    IntelliJButton(action, back)
                }
                Text(target.label, color = colors.textSecondary)
                HorizontalDivider(color = colors.border)
                state.error?.let { Text(it, color = colors.error) }
                state.message?.let { Text(it, color = colors.success) }
                if (state.canMonitor) MonitorBar(state, dispatch)
                when {
                    state.busy != null -> {
                        Text(state.busy, color = colors.textSecondary)
                    }

                    state.git?.conflict != null -> {
                        RemoteConflictPanel(state.git.conflict, dispatch)
                    }

                    state.git?.worktrees != null -> {
                        RemoteWorktreesPanel(state.git.worktrees, dispatch)
                    }

                    state.git?.integration != null -> {
                        RemoteIntegrationPanel(state.git.integration, dispatch)
                    }

                    state.git?.stash != null -> {
                        RemoteStashPanel(state.git.stash, stashList, stashFiles, dispatch)
                    }

                    state.git?.commit != null -> {
                        RemoteGitCommitPanel(state.git.commit, state.git.commitDraft, dispatch)
                    }

                    state.git?.sync != null -> {
                        RemoteGitSyncPanel(state.git.sync, dispatch)
                    }

                    state.git?.branches != null -> {
                        RemoteBranchesPanel(state.git.branches, dispatch)
                    }

                    history?.blame != null -> {
                        RemoteBlamePanel(history, checkNotNull(state.preview), commits, dispatch)
                    }

                    history != null -> {
                        RemoteHistoryPanel(history, commits, changedFiles, dispatch)
                    }

                    state.git != null -> {
                        RemoteGitPanel(state.git, dispatch)
                    }

                    state.comparison != null -> {
                        MonitorComparison(state, state.comparison, dispatch)
                    }

                    state.management != null -> {
                        RemoteManagementPanel(state, state.management, dispatch)
                    }

                    state.history != null -> {
                        EditHistory(checkNotNull(state.preview), state.history, dispatch)
                    }

                    state.edit != null -> {
                        RemoteEditPanel(checkNotNull(state.preview), state.edit, state.fileChanged, dispatch)
                    }

                    state.reviewing -> {
                        SelectionReview(state, dispatch)
                    }

                    state.preview != null -> {
                        FilePreview(state.preview, state, dispatch)
                    }

                    state.replacing != null -> {
                        RemoteReplacePanel(checkNotNull(state.search).query.term, state.replacing, dispatch)
                    }

                    state.search != null -> {
                        RemoteSearchPanel(state.search, matches, dispatch)
                    }

                    else -> {
                        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                            if (state.folder.isNotEmpty()) {
                                IntelliJButton("Root", { dispatch(ExplorerIntent.Root) })
                                IntelliJButton("Up", { dispatch(ExplorerIntent.Up) })
                            }
                            Text(
                                "/${state.folder}",
                                Modifier.weight(1f),
                                color = colors.textPrimary,
                                fontFamily = JetaProgFonts.codeFont,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IntelliJButton("Git…", { dispatch(GitIntent.Open) })
                            IntelliJButton("Refresh", { dispatch(ExplorerIntent.Refresh) })
                        }
                        val page = state.page
                        if (page != null) {
                            FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                                IntelliJButton(
                                    "Search…",
                                    { dispatch(SearchIntent.Open) },
                                    icon = Icons.Default.Search,
                                )
                                IntelliJButton("New file…", { dispatch(ManagementIntent.Choose(FileOperation.FILE)) })
                                IntelliJButton("New folder…", {
                                    dispatch(ManagementIntent.Choose(FileOperation.FOLDER))
                                })
                                IntelliJButton("Trash…", { dispatch(ManagementIntent.Trash()) })
                            }
                            val snapshot = state.gitSnapshot
                            if (snapshot == null) {
                                Text("Click to open or preview. Check files to download.", color = colors.textSecondary)
                            } else {
                                Text(
                                    "Git snapshot · ${snapshot.label}",
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            LazyColumn(
                                Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .background(colors.editorBackground),
                                state = list,
                            ) {
                                items(page.entries, key = { it.name }) { entry ->
                                    ExplorerRow(entry, state, dispatch)
                                }
                            }
                            FlowRow(horizontalArrangement = space, itemVerticalAlignment = Alignment.CenterVertically) {
                                val end = state.offset + page.entries.size
                                val range =
                                    if (page.entries.isEmpty()) {
                                        "No visible entries"
                                    } else {
                                        "${state.offset + 1}–$end of ${page.total}"
                                    }
                                Text("$range · ${state.skipped} skipped", color = colors.textSecondary)
                                if (state.offset > 0) {
                                    IntelliJButton("Previous page", { dispatch(ExplorerIntent.Page(false)) })
                                }
                                if (end < page.total) {
                                    IntelliJButton("Next page", { dispatch(ExplorerIntent.Page(true)) })
                                }
                            }
                        }
                        HorizontalDivider(color = colors.border)
                        FlowRow(
                            horizontalArrangement = space,
                            verticalArrangement = space,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${state.selected.size} selected · ${fileSize(state.selected.values.sum())}",
                                color = colors.textPrimary,
                            )
                            if (state.selected.isNotEmpty()) {
                                IntelliJButton(
                                    "Clear selection",
                                    { dispatch(ExplorerIntent.Clear) },
                                )
                            }
                            IntelliJButton(
                                "Review downloads…",
                                { dispatch(ExplorerIntent.Review) },
                                style = ButtonStyle.PRIMARY,
                                enabled = state.selected.isNotEmpty(),
                            )
                            if (state.downloaded) {
                                IntelliJButton(
                                    "Open local copy",
                                    { dispatch(ExplorerIntent.OpenCopy) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExplorerRow(
    entry: FolderEntry,
    state: ExplorerState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val path = state.relative(entry.name)
    val selected = path in state.selected
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val background =
        when {
            selected -> colors.treeSelectionBackground
            hovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Row(
        Modifier.fillMaxWidth().background(background).padding(horizontal = Spacing.sm.dp),
        horizontalArrangement = space,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!entry.folder) {
            IntelliJCheckbox(selected, { dispatch(ExplorerIntent.Pick(path, it)) }, accessibleLabel = "Select $path")
        }
        val action = if (entry.folder) "Open folder" else "Preview"
        Row(
            Modifier
                .weight(1f)
                .hoverable(interactions)
                .focusOutline()
                .clickable(onClickLabel = action) {
                    dispatch(if (entry.folder) ExplorerIntent.Enter(entry.name) else ExplorerIntent.Preview(entry.name))
                }.padding(vertical = Spacing.sm.dp),
            horizontalArrangement = space,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (entry.folder) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                contentDescription = null,
                modifier = Modifier.size(Dimensions.iconMd.dp),
                tint = if (entry.folder) colors.accent else colors.textSecondary,
            )
            Text(entry.name, Modifier.weight(1f), color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
            state.gitSnapshot
                ?.entries
                ?.find { it.path == path }
                ?.let { GitIndicator(it) }
            Text(if (entry.folder) "Folder" else fileSize(entry.bytes), color = colors.textSecondary)
        }
        ToolWindowTooltip("Rename, move or delete") {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = "Manage $path",
                tint = colors.textSecondary,
                modifier =
                    Modifier
                        .size(Dimensions.toolbarIcon.dp)
                        .focusOutline()
                        .clickable { dispatch(ManagementIntent.Select(entry.name)) }
                        .padding(Spacing.xs.dp),
            )
        }
    }
}

@Composable
private fun ColumnScope.FilePreview(
    file: RemoteText,
    state: ExplorerState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Text(file.path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
    val text = file.text
    val size = remember(text) { fileSize(text.encodeToByteArray().size) }
    val hit = state.search?.opened?.takeIf { it.line > 0 }
    val start =
        remember(text, hit) {
            if (hit == null) {
                0
            } else {
                // Keep the match visible even beyond the normal preview limit or on a very long line.
                val left = (hit.offset - 128).coerceAtLeast(0)
                val nearby = text.substring(left, hit.offset)
                val lines = nearby.lastIndexOf('\n', nearby.lastIndexOf('\n') - 1)
                when {
                    lines >= 0 -> left + lines + 1
                    left == 0 -> 0
                    else -> hit.offset - hit.prefix.length
                }
            }
        }
    val detail = if (start > 0 || text.length > PREVIEW_LIMIT) " · Preview truncated" else ""
    val location = if (hit == null) "" else " · Line ${hit.line}, column ${hit.column}"
    Text("UTF-8 · $size$location$detail", color = colors.textSecondary)
    val excerpt =
        remember(text, start) {
            text.substring(start, minOf(text.length, start + PREVIEW_LIMIT)).ifEmpty { "Empty file" }
        }
    val content =
        if (hit == null) AnnotatedString(excerpt) else highlightedMatch(excerpt, hit.offset - start, hit.match.length)
    SelectionContainer(Modifier.weight(1f, fill = false).fillMaxWidth().background(colors.editorBackground)) {
        Text(
            content,
            Modifier
                .heightIn(min = Dimensions.bottomPanelMinHeight.dp)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.sm.dp),
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
        )
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        IntelliJButton("Edit remote file…", { dispatch(RemoteEditIntent.Start) })
        IntelliJButton("Edit history…", { dispatch(RemoteEditIntent.History) })
        IntelliJButton("Git history…", { dispatch(HistoryIntent.Open) })
        IntelliJButton("Git blame…", { dispatch(HistoryIntent.Blame) })
        IntelliJCheckbox(
            file.path in state.selected,
            { dispatch(ExplorerIntent.Pick(file.path, it)) },
            label = "Include in download",
        )
    }
}

@Composable
private fun ColumnScope.SelectionReview(
    state: ExplorerState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val directions = remember(state.review) { state.review?.changes?.associateBy { it.path } }
    val eligible = state.eligible
    Text(
        "Only new files and incoming changes can be downloaded. Local edits stay untouched.",
        color = colors.textSecondary,
    )
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        items(state.selected.keys.sorted(), key = { it }) { path ->
            val change = directions?.get(path)
            val label =
                when {
                    path in state.stale -> "Changed since preview"
                    path in state.unsaved -> "Unsaved edits"
                    directions == null -> "Unchecked"
                    change == null -> "Up to date"
                    !change.reviewable -> "Unsupported local file"
                    path !in eligible -> change.direction.label
                    change.local == null -> "New file"
                    else -> "Update local file"
                }
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                    Text(label, color = if (path in eligible) colors.success else colors.textSecondary)
                }
                IntelliJButton(
                    "Remove",
                    { dispatch(ExplorerIntent.Pick(path, false)) },
                    Modifier.semantics { contentDescription = "Remove $path" },
                )
            }
        }
    }
    HorizontalDivider(color = colors.border)
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        IntelliJButton("Check again", { dispatch(ExplorerIntent.Review) })
        IntelliJButton(
            "Download ${eligible.size}",
            { dispatch(ExplorerIntent.Download) },
            style = ButtonStyle.PRIMARY,
            enabled = eligible.isNotEmpty(),
        )
    }
}
