package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.coerceInDp
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.GitChangesViewMode
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType

/**
 * The Git **commit panel** (left tool window of the Version Control perspective):
 * changed files grouped into Staged Changes, Unstaged Changes, and Unversioned Files
 * with stage checkboxes, context menus, compact IntelliJ-style toolbar actions,
 * resizable commit message area, and Commit / Commit and Push.
 *
 * @param viewModel the Git view model.
 * @param modifier the layout modifier.
 * @param onSaveOpenDocuments saves open documents and returns whether commit may proceed.
 * @param onOpenFile optional callback to open a repository-relative file in the editor.
 * @param onGitignoreUpdated optional callback invoked after `.gitignore` is modified.
 */
@Composable
@Suppress("LongMethod")
public fun GitPanel(
    viewModel: GitViewModel,
    modifier: Modifier = Modifier,
    onSaveOpenDocuments: suspend () -> Boolean = { true },
    onOpenFile: ((String) -> Unit)? = null,
    onGitignoreUpdated: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsState()

    if (!state.isRepository) {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(LocalIntelliJColors.current.toolWindowBackground)
                    .padding(Spacing.md.dp),
        ) {
            Text(
                text = "Not a Git repository",
                color = LocalIntelliJColors.current.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }

    val trackedUnstaged = remember(state.unstaged) { state.unstaged.filter { it.type != GitChangeType.UNTRACKED } }
    val untracked = remember(state.unstaged) { state.unstaged.filter { it.type == GitChangeType.UNTRACKED } }
    val trackedChanges = remember(state.staged, trackedUnstaged) { state.staged + trackedUnstaged }
    val changes = remember(trackedChanges, untracked) { trackedChanges + untracked }
    val headerStageTargets = if (trackedChanges.isNotEmpty()) trackedChanges else untracked
    val headerStageSelection = headerStageTargets.stageSelection()

    var stagedExpanded by remember { mutableStateOf(true) }
    var unstagedExpanded by remember { mutableStateOf(true) }
    var unversionedExpanded by remember { mutableStateOf(true) }
    var collapsedDirectories by remember { mutableStateOf(emptySet<String>()) }
    var pendingRollback by remember { mutableStateOf<List<GitChange>?>(null) }
    var selectedKeys by remember { mutableStateOf(setOfNotNull(state.selected?.selectionKey())) }
    var selectionAnchor by remember { mutableStateOf(state.selected?.selectionKey()) }
    var commitAreaHeight by remember { mutableStateOf(Dimensions.gitCommitAreaDefaultHeight.dp) }
    val currentKeys = changes.map { it.selectionKey() }.toSet()
    LaunchedEffect(currentKeys) { selectedKeys = selectedKeys.intersect(currentKeys) }

    val stagedTree = buildGitChangeTreeItems(state.staged, collapsedDirectories)
    val unstagedTree = buildGitChangeTreeItems(trackedUnstaged, collapsedDirectories)
    val unversionedTree = buildGitChangeTreeItems(untracked, collapsedDirectories)
    val allDirectoryPaths =
        remember(state.staged, trackedUnstaged, untracked) {
            (
                buildGitChangeTreeItems(state.staged) +
                    buildGitChangeTreeItems(trackedUnstaged) +
                    buildGitChangeTreeItems(untracked)
            ).filterIsInstance<GitChangeTreeItem.Directory>()
                .map { it.path }
                .toSet()
        }
    val visibleKeys =
        buildList {
            if (stagedExpanded) {
                addAll(sectionVisibleKeys(state.staged, stagedTree, state.changesViewMode))
            }
            if (unstagedExpanded) {
                addAll(sectionVisibleKeys(trackedUnstaged, unstagedTree, state.changesViewMode))
            }
            if (unversionedExpanded) {
                addAll(sectionVisibleKeys(untracked, unversionedTree, state.changesViewMode))
            }
        }
    val selectFile: (GitChange, Boolean, Boolean) -> Unit = { change, toggle, extend ->
        val key = change.selectionKey()
        val anchorIndex = visibleKeys.indexOf(selectionAnchor)
        val clickedIndex = visibleKeys.indexOf(key)
        selectedKeys =
            when {
                extend && anchorIndex >= 0 && clickedIndex >= 0 -> {
                    val range =
                        visibleKeys
                            .subList(
                                minOf(anchorIndex, clickedIndex),
                                maxOf(anchorIndex, clickedIndex) + 1,
                            ).toSet()
                    if (toggle) selectedKeys + range else range
                }

                toggle -> {
                    if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                }

                else -> {
                    setOf(key)
                }
            }
        if (!extend) selectionAnchor = key
        viewModel.select(change)
    }
    val hasSelectedChanges = changes.any { it.selectionKey() in selectedKeys }
    val toggleDirectory: (String) -> Unit = { path ->
        collapsedDirectories =
            if (path in collapsedDirectories) {
                collapsedDirectories - path
            } else {
                collapsedDirectories + path
            }
    }
    val ignoreChange: (GitChange) -> Unit = { change ->
        viewModel.addToGitignore(listOf(change.path)) { onGitignoreUpdated?.invoke() }
    }
    val ignoreDirectory: (GitChangeTreeItem.Directory) -> Unit = { directory ->
        viewModel.addToGitignore(listOf("${directory.path}/")) { onGitignoreUpdated?.invoke() }
    }
    val rollbackDirectory: (GitChangeTreeItem.Directory) -> Unit = { directory ->
        pendingRollback = directory.changes
    }
    val showTrackedUnstagedHeader =
        trackedUnstaged.isNotEmpty() && (state.staged.isNotEmpty() || untracked.isNotEmpty())

    BoxWithConstraints(modifier.fillMaxSize().background(LocalIntelliJColors.current.toolWindowBackground)) {
        val reviewHeight =
            (
                Dimensions.panelHeaderHeight + Dimensions.gitChangesHeaderHeight +
                    Dimensions.gitChangeRowHeight * 5
            ).dp
        val compact = maxHeight < reviewHeight + Dimensions.gitCommitAreaMinHeight.dp
        var composing by remember(compact) { mutableStateOf(false) }
        val available = (maxHeight - reviewHeight).coerceAtLeast(Dimensions.gitCommitAreaMinHeight.dp)
        Column(Modifier.fillMaxSize()) {
            if (!compact || !composing) {
                CommitHeader(
                    isBusy = state.isBusy,
                    canRevertSelected = !state.isBusy && hasSelectedChanges,
                    viewMode = state.changesViewMode,
                    hasDirectories = allDirectoryPaths.isNotEmpty(),
                    onRefresh = viewModel::refresh,
                    onRevertSelected = {
                        pendingRollback = changes.filter { it.selectionKey() in selectedKeys }
                    },
                    onToggleViewMode = {
                        viewModel.setChangesViewMode(
                            if (state.changesViewMode == GitChangesViewMode.FLAT) {
                                GitChangesViewMode.DIRECTORY_TREE
                            } else {
                                GitChangesViewMode.FLAT
                            },
                        )
                    },
                    onExpandAll = { collapsedDirectories = emptySet() },
                    onCollapseAll = { collapsedDirectories = allDirectoryPaths },
                )

                state.error?.let { error ->
                    Text(
                        text = error,
                        color = LocalIntelliJColors.current.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier =
                            Modifier.fillMaxWidth().padding(
                                horizontal = Spacing.md.dp,
                                vertical = Spacing.sm.dp,
                            ),
                    )
                }

                ChangesHeader(
                    fileCount = changes.distinctBy { it.path }.size,
                    stagedCount = state.staged.size,
                    stageSelection = headerStageSelection,
                    isBusy = state.isBusy,
                    onToggleAll = {
                        viewModel.setStaged(headerStageTargets, headerStageSelection != StageSelection.CHECKED)
                    },
                )

                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (changes.isEmpty()) {
                        item { EmptyChanges() }
                    } else {
                        if (state.staged.isNotEmpty()) {
                            item(key = "section:staged") {
                                ChangeSectionHeader(
                                    title = "Staged Changes",
                                    count = state.staged.size,
                                    staged = true,
                                    isExpanded = stagedExpanded,
                                    isBusy = state.isBusy,
                                    checkboxDescription = "Unstage all staged changes",
                                    onToggleExpanded = { stagedExpanded = !stagedExpanded },
                                    onToggleStageSection = { viewModel.setStaged(state.staged, staged = false) },
                                )
                            }
                            if (stagedExpanded) {
                                changeEntries(
                                    sectionPrefix = "staged",
                                    changes = state.staged,
                                    treeItems = stagedTree,
                                    viewMode = state.changesViewMode,
                                    selectedKeys = selectedKeys,
                                    collapsedDirectories = collapsedDirectories,
                                    isBusy = state.isBusy,
                                    onToggleStage = viewModel::toggleStage,
                                    onStageDirectory = { dir ->
                                        val selection = dir.changes.stageSelection()
                                        viewModel.setStaged(dir.changes, selection != StageSelection.CHECKED)
                                    },
                                    onToggleDirectory = toggleDirectory,
                                    onSelectFile = selectFile,
                                    onRollback = { target ->
                                        pendingRollback = changes.filter { it.selectionKey() == target.selectionKey() }
                                    },
                                    onIgnore = ignoreChange,
                                    onIgnoreDirectory = ignoreDirectory,
                                    onRollbackDirectory = rollbackDirectory,
                                    onOpenFile = onOpenFile,
                                )
                            }
                        }
                        if (trackedUnstaged.isNotEmpty()) {
                            if (showTrackedUnstagedHeader) {
                                item(key = "section:unstaged") {
                                    ChangeSectionHeader(
                                        title = "Unstaged Changes",
                                        count = trackedUnstaged.size,
                                        staged = false,
                                        isExpanded = unstagedExpanded,
                                        isBusy = state.isBusy,
                                        checkboxDescription = "Stage all unstaged changes",
                                        onToggleExpanded = { unstagedExpanded = !unstagedExpanded },
                                        onToggleStageSection = { viewModel.setStaged(trackedUnstaged, staged = true) },
                                    )
                                }
                            }
                            if (!showTrackedUnstagedHeader || unstagedExpanded) {
                                changeEntries(
                                    sectionPrefix = "unstaged",
                                    changes = trackedUnstaged,
                                    treeItems = unstagedTree,
                                    viewMode = state.changesViewMode,
                                    selectedKeys = selectedKeys,
                                    collapsedDirectories = collapsedDirectories,
                                    isBusy = state.isBusy,
                                    onToggleStage = viewModel::toggleStage,
                                    onStageDirectory = { dir ->
                                        val selection = dir.changes.stageSelection()
                                        viewModel.setStaged(dir.changes, selection != StageSelection.CHECKED)
                                    },
                                    onToggleDirectory = toggleDirectory,
                                    onSelectFile = selectFile,
                                    onRollback = { target ->
                                        pendingRollback = changes.filter { it.selectionKey() == target.selectionKey() }
                                    },
                                    onIgnore = ignoreChange,
                                    onIgnoreDirectory = ignoreDirectory,
                                    onRollbackDirectory = rollbackDirectory,
                                    onOpenFile = onOpenFile,
                                )
                            }
                        }
                        if (untracked.isNotEmpty()) {
                            item(key = "section:unversioned") {
                                ChangeSectionHeader(
                                    title = "Unversioned Files",
                                    count = untracked.size,
                                    staged = false,
                                    isExpanded = unversionedExpanded,
                                    isBusy = state.isBusy,
                                    checkboxDescription = "Stage all unversioned files",
                                    titleColor = LocalIntelliJColors.current.vcsUntracked,
                                    onToggleExpanded = { unversionedExpanded = !unversionedExpanded },
                                    onToggleStageSection = { viewModel.setStaged(untracked, staged = true) },
                                )
                            }
                            if (unversionedExpanded) {
                                changeEntries(
                                    sectionPrefix = "unversioned",
                                    changes = untracked,
                                    treeItems = unversionedTree,
                                    viewMode = state.changesViewMode,
                                    selectedKeys = selectedKeys,
                                    collapsedDirectories = collapsedDirectories,
                                    isBusy = state.isBusy,
                                    onToggleStage = viewModel::toggleStage,
                                    onStageDirectory = { dir ->
                                        val selection = dir.changes.stageSelection()
                                        viewModel.setStaged(dir.changes, selection != StageSelection.CHECKED)
                                    },
                                    onToggleDirectory = toggleDirectory,
                                    onSelectFile = selectFile,
                                    onRollback = { target ->
                                        pendingRollback = changes.filter { it.selectionKey() == target.selectionKey() }
                                    },
                                    onIgnore = ignoreChange,
                                    onIgnoreDirectory = ignoreDirectory,
                                    onRollbackDirectory = rollbackDirectory,
                                    onOpenFile = onOpenFile,
                                )
                            }
                        }
                    }
                }
            }
            if (compact) {
                IntelliJButton(
                    text = if (composing) "Back to changes" else "Commit… (${state.staged.size} staged)",
                    onClick = { composing = !composing },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                HorizontalDragHandle(
                    onDelta = { delta ->
                        commitAreaHeight =
                            (minOf(available, commitAreaHeight) - delta).coerceInDp(
                                Dimensions.gitCommitAreaMinHeight.dp,
                                Dimensions.gitCommitAreaMaxHeight.dp,
                            )
                    },
                )
            }
            if (!compact || composing) {
                CommitArea(
                    commitMessage = state.commitMessage,
                    canAmend = state.commitLog.isNotEmpty(),
                    amendMode = state.amendMode,
                    isBusy = state.isBusy,
                    hasStagedChanges = state.staged.isNotEmpty(),
                    onCommitMessageChange = viewModel::setCommitMessage,
                    onAmendModeChange = viewModel::setAmendMode,
                    onCommit = { viewModel.commit(onSaveOpenDocuments) },
                    onCommitAndPush = { viewModel.commitAndPush(onSaveOpenDocuments) },
                    modifier =
                        if (compact) {
                            Modifier.weight(1f)
                        } else {
                            Modifier.height(minOf(available, commitAreaHeight))
                        },
                )
            }
        }
    }

    pendingRollback?.let { rollbackTargets ->
        val untrackedOnly = rollbackTargets.all { it.type == GitChangeType.UNTRACKED && !it.staged }
        ConfirmationDialog(
            title = if (untrackedOnly) "Delete unversioned file(s)?" else "Revert uncommitted changes?",
            message =
                if (untrackedOnly) {
                    deleteUnversionedMessage(rollbackTargets)
                } else {
                    revertChangesMessage(rollbackTargets)
                },
            confirmLabel = if (untrackedOnly) "Delete" else "Revert changes",
            onConfirm = {
                viewModel.discardChanges(rollbackTargets.distinctBy { it.path })
                pendingRollback = null
            },
            onDismiss = { pendingRollback = null },
        )
    }
}

private fun sectionVisibleKeys(
    changes: List<GitChange>,
    treeItems: List<GitChangeTreeItem>,
    viewMode: GitChangesViewMode,
): List<GitChangeKey> =
    if (viewMode == GitChangesViewMode.FLAT) {
        changes.map { it.selectionKey() }
    } else {
        treeItems.filterIsInstance<GitChangeTreeItem.File>().map { it.change.selectionKey() }
    }

@Suppress("LongParameterList")
private fun LazyListScope.changeEntries(
    sectionPrefix: String,
    changes: List<GitChange>,
    treeItems: List<GitChangeTreeItem>,
    viewMode: GitChangesViewMode,
    selectedKeys: Set<GitChangeKey>,
    collapsedDirectories: Set<String>,
    isBusy: Boolean,
    onToggleStage: (GitChange) -> Unit,
    onStageDirectory: (GitChangeTreeItem.Directory) -> Unit,
    onToggleDirectory: (String) -> Unit,
    onSelectFile: (GitChange, Boolean, Boolean) -> Unit,
    onRollback: (GitChange) -> Unit,
    onIgnore: (GitChange) -> Unit,
    onIgnoreDirectory: (GitChangeTreeItem.Directory) -> Unit,
    onRollbackDirectory: (GitChangeTreeItem.Directory) -> Unit,
    onOpenFile: ((String) -> Unit)?,
) {
    if (viewMode == GitChangesViewMode.FLAT) {
        items(changes, key = { "$sectionPrefix:${it.staged}:${it.path}" }) { change ->
            ChangeRow(
                change = change,
                isSelected = change.selectionKey() in selectedKeys,
                showParentPath = true,
                onToggle = { onToggleStage(change) },
                onClick = { toggle, extend -> onSelectFile(change, toggle, extend) },
                onRollback = { onRollback(change) },
                onIgnore = { onIgnore(change) },
                onOpenFile = onOpenFile?.let { open -> { open(change.path) } },
                canRevert = !isBusy,
                canStage = !isBusy,
            )
        }
    } else {
        items(treeItems, key = { "$sectionPrefix:${it.key}" }) { item ->
            when (item) {
                is GitChangeTreeItem.Directory -> {
                    DirectoryRow(
                        directory = item,
                        isExpanded = item.path !in collapsedDirectories,
                        canStage = !isBusy,
                        canRevert = !isBusy,
                        onToggleExpanded = { onToggleDirectory(item.path) },
                        onToggleStage = { onStageDirectory(item) },
                        onIgnore = { onIgnoreDirectory(item) },
                        onRollback = { onRollbackDirectory(item) },
                    )
                }

                is GitChangeTreeItem.File -> {
                    ChangeRow(
                        change = item.change,
                        isSelected = item.change.selectionKey() in selectedKeys,
                        depth = item.depth,
                        showParentPath = false,
                        onToggle = { onToggleStage(item.change) },
                        onClick = { toggle, extend -> onSelectFile(item.change, toggle, extend) },
                        onRollback = { onRollback(item.change) },
                        onIgnore = { onIgnore(item.change) },
                        onOpenFile = onOpenFile?.let { open -> { open(item.change.path) } },
                        canRevert = !isBusy,
                        canStage = !isBusy,
                    )
                }
            }
        }
    }
}

/** Describes the exact paths and both index/worktree effects of a confirmed revert. */
internal fun revertChangesMessage(changes: List<GitChange>): String {
    val paths = changes.flatMap { listOfNotNull(it.originalPath, it.path) }.distinct()
    val preview = paths.take(REVERT_PREVIEW_LIMIT).joinToString("\n")
    val remaining = paths.size - REVERT_PREVIEW_LIMIT
    return "Discard staged and unstaged changes in ${paths.size} file(s)?\n\n" +
        preview + (if (remaining > 0) "\n…and $remaining more" else "") +
        "\n\nTracked files will be restored to HEAD. Newly added and untracked files will be deleted. " +
        "This cannot be undone."
}

/** Describes deleting one or more unversioned files (moving to Trash when supported). */
internal fun deleteUnversionedMessage(changes: List<GitChange>): String {
    val paths = changes.map { it.path }.distinct()
    val preview = paths.take(REVERT_PREVIEW_LIMIT).joinToString("\n")
    val remaining = paths.size - REVERT_PREVIEW_LIMIT
    return "Delete ${paths.size} unversioned file(s)?\n\n" +
        preview + (if (remaining > 0) "\n…and $remaining more" else "") +
        "\n\nFiles will be moved to the system Trash when supported, or permanently deleted otherwise."
}

private const val REVERT_PREVIEW_LIMIT = 8

@Composable
@Suppress("LongParameterList")
private fun CommitHeader(
    isBusy: Boolean,
    canRevertSelected: Boolean,
    viewMode: GitChangesViewMode,
    hasDirectories: Boolean,
    onRefresh: () -> Unit,
    onRevertSelected: () -> Unit,
    onToggleViewMode: () -> Unit,
    onExpandAll: () -> Unit,
    onCollapseAll: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(palette.toolWindowHeader)
                .padding(start = Spacing.md.dp, end = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Commit",
            color = palette.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onRefresh,
            enabled = !isBusy,
            modifier = Modifier.size(Dimensions.gitToolWindowButtonSize.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Refresh Git status",
                tint = if (isBusy) palette.textDisabled else palette.iconDefault,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
        }
        IconButton(
            onClick = onRevertSelected,
            enabled = canRevertSelected,
            modifier = Modifier.size(Dimensions.gitToolWindowButtonSize.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Undo,
                contentDescription = "Revert",
                tint = if (canRevertSelected) palette.iconDefault else palette.textDisabled,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
        }
        IconButton(
            onClick = onToggleViewMode,
            modifier = Modifier.size(Dimensions.gitToolWindowButtonSize.dp),
        ) {
            Icon(
                imageVector =
                    if (viewMode == GitChangesViewMode.FLAT) {
                        Icons.Default.AccountTree
                    } else {
                        Icons.AutoMirrored.Filled.ViewList
                    },
                contentDescription =
                    if (viewMode == GitChangesViewMode.FLAT) {
                        "Group changes by directory"
                    } else {
                        "Show changes as a flat list"
                    },
                tint = palette.iconDefault,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
        }
        if (viewMode == GitChangesViewMode.DIRECTORY_TREE && hasDirectories) {
            IconButton(
                onClick = onExpandAll,
                modifier = Modifier.size(Dimensions.gitToolWindowButtonSize.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.UnfoldMore,
                    contentDescription = "Expand all directories",
                    tint = palette.iconDefault,
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
            }
            IconButton(
                onClick = onCollapseAll,
                modifier = Modifier.size(Dimensions.gitToolWindowButtonSize.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.UnfoldLess,
                    contentDescription = "Collapse all directories",
                    tint = palette.iconDefault,
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
            }
        }
    }
}

@Composable
private fun ChangesHeader(
    fileCount: Int,
    stagedCount: Int,
    stageSelection: StageSelection,
    isBusy: Boolean,
    onToggleAll: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.gitChangesHeaderHeight.dp)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        StageCheckbox(
            selection = stageSelection,
            enabled = fileCount > 0 && !isBusy,
            contentDescription =
                if (stageSelection == StageSelection.CHECKED) {
                    "Unstage all changes"
                } else {
                    "Stage all changes"
                },
            onToggle = onToggleAll,
        )
        Text(
            text = "Changes",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "$stagedCount staged · $fileCount total",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun ChangeSectionHeader(
    title: String,
    count: Int,
    staged: Boolean,
    isExpanded: Boolean,
    isBusy: Boolean,
    checkboxDescription: String,
    titleColor: Color = LocalIntelliJColors.current.textSecondary,
    onToggleExpanded: () -> Unit,
    onToggleStageSection: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.gitChangeRowHeight.dp)
                .background(palette.surface)
                .clickable(onClick = onToggleExpanded)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Icon(
            imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
            contentDescription = if (isExpanded) "Collapse $title" else "Expand $title",
            tint = palette.iconDefault,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )
        StageCheckbox(
            selection = if (staged) StageSelection.CHECKED else StageSelection.UNCHECKED,
            enabled = count > 0 && !isBusy,
            contentDescription = checkboxDescription,
            onToggle = onToggleStageSection,
        )
        Text(
            text = title,
            color = titleColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = count.toString(),
            color = palette.textMuted,
            fontSize = 11.sp,
        )
    }
}

internal enum class StageSelection {
    UNCHECKED,
    CHECKED,
    INDETERMINATE,
}

private data class GitChangeKey(
    val path: String,
    val staged: Boolean,
)

private fun GitChange.selectionKey(): GitChangeKey = GitChangeKey(path, staged)

internal fun List<GitChange>.stageSelection(): StageSelection =
    when {
        isEmpty() || none { it.staged } -> StageSelection.UNCHECKED
        all { it.staged } -> StageSelection.CHECKED
        else -> StageSelection.INDETERMINATE
    }

@Composable
private fun StageCheckbox(
    selection: StageSelection,
    enabled: Boolean,
    contentDescription: String,
    onToggle: () -> Unit,
) {
    val isSelected = selection != StageSelection.UNCHECKED
    val toggleableState =
        when (selection) {
            StageSelection.UNCHECKED -> ToggleableState.Off
            StageSelection.CHECKED -> ToggleableState.On
            StageSelection.INDETERMINATE -> ToggleableState.Indeterminate
        }
    Box(
        modifier =
            Modifier
                .size(Dimensions.gitStageCheckboxSize.dp)
                .clip(RoundedCornerShape(Dimensions.gitStageCheckboxCornerRadius.dp))
                .background(if (isSelected) LocalIntelliJColors.current.accent else Color.Transparent)
                .border(
                    Dimensions.gitStageCheckboxBorderWidth.dp,
                    if (enabled) LocalIntelliJColors.current.accent else LocalIntelliJColors.current.border,
                    RoundedCornerShape(Dimensions.gitStageCheckboxCornerRadius.dp),
                ).semantics { this.contentDescription = contentDescription }
                .triStateToggleable(
                    state = toggleableState,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onClick = onToggle,
                ),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            Icon(
                imageVector =
                    if (selection == StageSelection.CHECKED) {
                        Icons.Default.Check
                    } else {
                        Icons.Default.Remove
                    },
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(Dimensions.gitStageCheckboxIconSize.dp),
            )
        }
    }
}

@Composable
private fun EmptyChanges() {
    Text(
        text = "No changes",
        color = LocalIntelliJColors.current.textMuted,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth().padding(Spacing.md.dp),
    )
}

@Composable
@Suppress("LongParameterList", "LongMethod")
private fun ChangeRow(
    change: GitChange,
    isSelected: Boolean,
    depth: Int = 0,
    showParentPath: Boolean,
    onToggle: () -> Unit,
    onClick: (toggle: Boolean, extend: Boolean) -> Unit,
    onRollback: () -> Unit,
    onIgnore: () -> Unit,
    onOpenFile: (() -> Unit)?,
    canRevert: Boolean,
    canStage: Boolean,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var clickModifiers by remember { mutableStateOf(PointerKeyboardModifiers()) }
    var menuOffset by remember { mutableStateOf<IntOffset?>(null) }
    val isUntracked = change.type == GitChangeType.UNTRACKED && !change.staged
    val backgroundColor =
        when {
            isSelected -> LocalIntelliJColors.current.treeSelectionBackground
            isHovered -> LocalIntelliJColors.current.treeHoverBackground
            else -> Color.Transparent
        }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.gitChangeRowHeight.dp)
                    .background(backgroundColor)
                    .semantics { selected = isSelected }
                    .hoverable(interactionSource)
                    .pointerInput(change) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press) {
                                    if (event.buttons.isSecondaryPressed) {
                                        val position = event.changes.first().position
                                        menuOffset = IntOffset(position.x.toInt(), position.y.toInt())
                                    } else {
                                        clickModifiers = event.keyboardModifiers
                                    }
                                }
                            }
                        }
                    }.clickable {
                        val modifiers = clickModifiers
                        clickModifiers = PointerKeyboardModifiers()
                        onClick(modifiers.isCtrlPressed || modifiers.isMetaPressed, modifiers.isShiftPressed)
                    }.padding(start = (Spacing.md + depth * Spacing.lg).dp, end = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            StageCheckbox(
                selection = if (change.staged) StageSelection.CHECKED else StageSelection.UNCHECKED,
                enabled = canStage,
                contentDescription = if (change.staged) "Unstage ${change.path}" else "Stage ${change.path}",
                onToggle = onToggle,
            )
            FileBadge(fileName = change.fileName())
            Text(
                text = change.fileName(),
                color = if (isSelected) LocalIntelliJColors.current.textPrimary else change.type.statusColor(),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showParentPath) {
                Text(
                    text = change.parentPath(),
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Box(modifier = Modifier.weight(1f))
            }
            Box(modifier = Modifier.size(Dimensions.iconLg.dp)) {
                if (isHovered || isSelected) {
                    IconButton(
                        onClick = onRollback,
                        enabled = canRevert,
                        modifier = Modifier.size(Dimensions.iconLg.dp),
                    ) {
                        Icon(
                            imageVector =
                                if (isUntracked) {
                                    Icons.Default.DeleteOutline
                                } else {
                                    Icons.AutoMirrored.Filled.Undo
                                },
                            contentDescription =
                                if (isUntracked) {
                                    "Delete unversioned file ${change.path}"
                                } else {
                                    "Revert uncommitted changes in ${change.path}"
                                },
                            tint = LocalIntelliJColors.current.textSecondary,
                            modifier = Modifier.size(Dimensions.iconSm.dp),
                        )
                    }
                }
            }
            Text(
                text = change.type.statusLabel(),
                color = change.type.statusColor(),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
        menuOffset?.let { offset ->
            IdeContextMenu(
                offset = offset,
                entries =
                    buildChangeRowMenu(
                        change = change,
                        canStage = canStage,
                        canRevert = canRevert,
                        onToggle = onToggle,
                        onIgnore = onIgnore,
                        onOpenFile = onOpenFile,
                        onRollback = onRollback,
                    ),
                onDismiss = { menuOffset = null },
            )
        }
        if (isSelected) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(Dimensions.selectionAccentWidth.dp)
                        .height(Dimensions.gitChangeRowHeight.dp)
                        .background(LocalIntelliJColors.current.accent),
            )
        }
    }
}

@Suppress("LongParameterList")
private fun buildChangeRowMenu(
    change: GitChange,
    canStage: Boolean,
    canRevert: Boolean,
    onToggle: () -> Unit,
    onIgnore: () -> Unit,
    onOpenFile: (() -> Unit)?,
    onRollback: () -> Unit,
): List<IdeContextMenuItem> {
    val isUntracked = change.type == GitChangeType.UNTRACKED && !change.staged
    return buildList {
        add(
            IdeContextMenuItem(
                label =
                    when {
                        change.staged -> "Unstage"
                        isUntracked -> "Add to Git"
                        else -> "Stage"
                    },
                onClick = onToggle,
                enabled = canStage,
            ),
        )
        if (isUntracked) {
            add(
                IdeContextMenuItem(
                    label = "Add to .gitignore",
                    onClick = onIgnore,
                    enabled = canStage,
                ),
            )
        }
        if (onOpenFile != null && change.type != GitChangeType.DELETED) {
            add(
                IdeContextMenuItem(
                    label = "Open File",
                    onClick = onOpenFile,
                    startsGroup = true,
                ),
            )
        }
        add(
            IdeContextMenuItem(
                label = if (isUntracked) "Delete…" else "Revert…",
                onClick = onRollback,
                enabled = canRevert,
                isDestructive = true,
                startsGroup = true,
            ),
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun DirectoryRow(
    directory: GitChangeTreeItem.Directory,
    isExpanded: Boolean,
    canStage: Boolean,
    canRevert: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleStage: () -> Unit,
    onIgnore: () -> Unit,
    onRollback: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var menuOffset by remember { mutableStateOf<IntOffset?>(null) }
    val fileCount = directory.changes.distinctBy { it.path }.size

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.gitChangeRowHeight.dp)
                    .background(if (isHovered) LocalIntelliJColors.current.treeHoverBackground else Color.Transparent)
                    .hoverable(interactionSource)
                    .pointerInput(directory.path) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                    val position = event.changes.first().position
                                    menuOffset = IntOffset(position.x.toInt(), position.y.toInt())
                                }
                            }
                        }
                    }.clickable(onClick = onToggleExpanded)
                    .padding(start = (Spacing.xs + directory.depth * Spacing.lg).dp, end = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = if (isExpanded) "Collapse ${directory.name}" else "Expand ${directory.name}",
                tint = LocalIntelliJColors.current.iconDefault,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            val selection = directory.changes.stageSelection()
            StageCheckbox(
                selection = selection,
                enabled = directory.changes.isNotEmpty() && canStage,
                contentDescription =
                    if (selection == StageSelection.CHECKED) {
                        "Unstage changes in ${directory.path}"
                    } else {
                        "Stage changes in ${directory.path}"
                    },
                onToggle = onToggleStage,
            )
            Icon(
                imageVector = if (isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                contentDescription = null,
                tint = LocalIntelliJColors.current.iconDefault,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
            Text(
                text = directory.name,
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = fileCount.toString(),
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 12.sp,
            )
        }
        menuOffset?.let { offset ->
            IdeContextMenu(
                offset = offset,
                entries =
                    buildDirectoryRowMenu(
                        directory = directory,
                        canStage = canStage,
                        canRevert = canRevert,
                        onToggleStage = onToggleStage,
                        onIgnore = onIgnore,
                        onRollback = onRollback,
                    ),
                onDismiss = { menuOffset = null },
            )
        }
    }
}

@Suppress("LongParameterList")
internal fun buildDirectoryRowMenu(
    directory: GitChangeTreeItem.Directory,
    canStage: Boolean,
    canRevert: Boolean,
    onToggleStage: () -> Unit,
    onIgnore: () -> Unit,
    onRollback: () -> Unit,
): List<IdeContextMenuItem> {
    val allUntracked =
        directory.changes.isNotEmpty() &&
            directory.changes.all { it.type == GitChangeType.UNTRACKED && !it.staged }
    val allStaged =
        directory.changes.isNotEmpty() &&
            directory.changes.all { it.staged }
    return buildList {
        add(
            IdeContextMenuItem(
                label =
                    when {
                        allStaged -> "Unstage"
                        allUntracked -> "Add to Git"
                        else -> "Stage"
                    },
                onClick = onToggleStage,
                enabled = canStage && directory.changes.isNotEmpty(),
            ),
        )
        if (allUntracked) {
            add(
                IdeContextMenuItem(
                    label = "Add to .gitignore",
                    onClick = onIgnore,
                    enabled = canStage,
                ),
            )
        }
        add(
            IdeContextMenuItem(
                label = if (allUntracked) "Delete…" else "Revert…",
                onClick = onRollback,
                enabled = canRevert && directory.changes.isNotEmpty(),
                isDestructive = true,
                startsGroup = true,
            ),
        )
    }
}

@Composable
@Suppress("LongParameterList")
internal fun CommitArea(
    commitMessage: String,
    amendMode: Boolean,
    isBusy: Boolean,
    hasStagedChanges: Boolean,
    onCommitMessageChange: (String) -> Unit,
    onAmendModeChange: (Boolean) -> Unit,
    onCommit: () -> Unit,
    onCommitAndPush: () -> Unit,
    modifier: Modifier = Modifier,
    canAmend: Boolean = true,
) {
    val canCommit = !isBusy && (hasStagedChanges || amendMode) && commitMessage.isNotBlank()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(LocalIntelliJColors.current.toolWindowHeader)
                .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        if (canAmend || amendMode) {
            IntelliJCheckbox(
                checked = amendMode,
                onCheckedChange = onAmendModeChange,
                label = "Amend previous commit",
                enabled = !isBusy,
            )
        }
        OutlinedTextField(
            value = commitMessage,
            onValueChange = onCommitMessageChange,
            placeholder = { Text("Commit message") },
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedTextColor = LocalIntelliJColors.current.textPrimary,
                    unfocusedTextColor = LocalIntelliJColors.current.textPrimary,
                    focusedContainerColor = LocalIntelliJColors.current.inputBackground,
                    unfocusedContainerColor = LocalIntelliJColors.current.inputBackground,
                    focusedBorderColor = LocalIntelliJColors.current.inputBorderFocused,
                    unfocusedBorderColor = LocalIntelliJColors.current.inputBorder,
                    focusedPlaceholderColor = LocalIntelliJColors.current.inputPlaceholder,
                    unfocusedPlaceholderColor = LocalIntelliJColors.current.inputPlaceholder,
                ),
            textStyle =
                MaterialTheme.typography.bodySmall.copy(
                    color = LocalIntelliJColors.current.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                ),
            minLines = 2,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            event.key == Key.Enter &&
                            (event.isCtrlPressed || event.isMetaPressed) &&
                            canCommit
                        ) {
                            onCommit()
                            true
                        } else {
                            false
                        }
                    },
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val horizontal = maxWidth >= Dimensions.gitCommitButtonMinHorizontalWidth.dp
            if (horizontal) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IntelliJButton(
                        text = "Commit",
                        onClick = onCommit,
                        style = ButtonStyle.PRIMARY,
                        enabled = canCommit,
                    )
                    IntelliJButton(
                        text = "Commit and Push",
                        onClick = onCommitAndPush,
                        style = ButtonStyle.SECONDARY,
                        enabled = canCommit,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp), modifier = Modifier.fillMaxWidth()) {
                    IntelliJButton(
                        text = "Commit",
                        onClick = onCommit,
                        style = ButtonStyle.PRIMARY,
                        enabled = canCommit,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    IntelliJButton(
                        text = "Commit and Push",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onCommitAndPush,
                        style = ButtonStyle.SECONDARY,
                        enabled = canCommit,
                    )
                }
            }
        }
    }
}
