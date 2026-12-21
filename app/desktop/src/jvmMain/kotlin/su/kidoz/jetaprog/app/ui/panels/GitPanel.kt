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
import androidx.compose.material.icons.filled.History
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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.components.ToolWindowPath
import su.kidoz.jetaprog.app.ui.components.coerceInDp
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.opensContextMenu
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.GitChangesViewMode
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType

/**
 * The Git commit sidebar shows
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
    onPreview: () -> Unit = {},
    onShowHistory: (() -> Unit)? = null,
    onInitialize: (() -> Unit)? = null,
) {
    val snapshot = viewModel.state.collectAsState()
    // Typing in the commit editor and loading patch text need no changes tree update.
    val state by remember(snapshot) {
        derivedStateOf(structuralEqualityPolicy()) { snapshot.value.copy(commitMessage = "", diff = "") }
    }

    if (!state.isRepository) {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(LocalIntelliJColors.current.toolWindowBackground)
                    .padding(Spacing.md.dp),
        ) {
            Text(
                text = "No repository found",
                color = LocalIntelliJColors.current.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            onInitialize?.let {
                IntelliJButton("Initialize Repository…", it, Modifier.padding(top = Spacing.md.dp))
            }
        }
        return
    }

    val trackedUnstaged = remember(state.unstaged) { state.unstaged.filter { it.type != GitChangeType.UNTRACKED } }
    val untracked = remember(state.unstaged) { state.unstaged.filter { it.type == GitChangeType.UNTRACKED } }
    val trackedChanges = remember(state.staged, trackedUnstaged) { state.staged + trackedUnstaged }
    val changes = remember(trackedChanges, untracked) { trackedChanges + untracked }
    val headerStageTargets = if (trackedChanges.isNotEmpty()) trackedChanges else untracked
    val headerStageSelection = remember(headerStageTargets) { headerStageTargets.stageSelection() }
    val files = remember(changes) { changes.distinctBy { it.path } }
    val duplicateNames =
        remember(files) {
            files
                .groupingBy { it.fileName() }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        }

    var stagedExpanded by remember { mutableStateOf(true) }
    var unstagedExpanded by remember { mutableStateOf(true) }
    var unversionedExpanded by remember { mutableStateOf(true) }
    var collapsedDirectories by remember { mutableStateOf(emptySet<String>()) }
    var pendingRollback by remember { mutableStateOf<List<GitChange>?>(null) }
    var selectedKeys by remember { mutableStateOf(setOfNotNull(state.selected?.selectionKey())) }
    var selectionAnchor by remember { mutableStateOf(state.selected?.selectionKey()) }
    var preferredCommitHeight by remember { mutableStateOf<Dp?>(null) }
    val currentKeys = remember(changes) { changes.mapTo(mutableSetOf()) { it.selectionKey() } }
    LaunchedEffect(currentKeys) {
        fun retained(key: GitChangeKey): GitChangeKey? =
            if (key in currentKeys) key else key.copy(staged = !key.staged).takeIf { it in currentKeys }
        selectedKeys = selectedKeys.mapNotNullTo(mutableSetOf(), ::retained)
        selectionAnchor = selectionAnchor?.let(::retained)
    }

    LaunchedEffect(state.selected) {
        val key = state.selected?.selectionKey()
        if (key != null && selectionAnchor == null && selectedKeys.isEmpty()) {
            selectionAnchor = key
            selectedKeys = setOf(key)
        }
    }
    val grouped = state.changesViewMode == GitChangesViewMode.DIRECTORY_TREE
    val stagedTree = rememberChangeTree(state.staged, grouped, collapsedDirectories)
    val unstagedTree = rememberChangeTree(trackedUnstaged, grouped, collapsedDirectories)
    val unversionedTree = rememberChangeTree(untracked, grouped, collapsedDirectories)
    val allDirectoryPaths =
        remember(grouped, changes) {
            if (!grouped) {
                emptySet()
            } else {
                buildSet {
                    changes.forEach { change ->
                        var parent = change.path.replace('\\', '/').substringBeforeLast('/', "")
                        while (parent.isNotEmpty() && add(parent)) parent = parent.substringBeforeLast('/', "")
                    }
                }
            }
        }
    // Include collapsed paths so expanding a folder doesn't shift other rows sideways.
    val maxDepth =
        remember(allDirectoryPaths) {
            allDirectoryPaths.maxOfOrNull { path -> 1 + path.count { it == '/' } } ?: 1
        }
    val showTrackedUnstagedHeader =
        trackedUnstaged.isNotEmpty() && (state.staged.isNotEmpty() || untracked.isNotEmpty())

    fun visibleSelectionKeys() =
        buildList {
            if (stagedExpanded) addAll(sectionVisibleKeys(state.staged, stagedTree, state.changesViewMode))
            if (!showTrackedUnstagedHeader || unstagedExpanded) {
                addAll(sectionVisibleKeys(trackedUnstaged, unstagedTree, state.changesViewMode))
            }
            if (unversionedExpanded) addAll(sectionVisibleKeys(untracked, unversionedTree, state.changesViewMode))
        }
    val selectFile: (GitChange, Boolean, Boolean) -> Unit = { change, toggle, extend ->
        val key = change.selectionKey()
        val visibleKeys = if (extend) visibleSelectionKeys() else emptyList()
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
        if (!toggle && !extend) onPreview()
    }
    val selection = remember(changes, selectedKeys) { GitChangeSelection(selectedKeys, changes, duplicateNames) }
    val requestRollback: (List<GitChange>) -> Unit = { targets ->
        if (!state.isBusy && targets.isNotEmpty()) pendingRollback = targets
    }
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
    BoxWithConstraints(modifier.fillMaxSize().background(LocalIntelliJColors.current.toolWindowBackground)) {
        // Allow one full indent at minimum width, then share extra space with the filename.
        val indentBudget = Spacing.lg.dp + (maxWidth - Dimensions.toolWindowMinWidth.dp) / 2
        val indentStep = (indentBudget / maxDepth).coerceIn(Spacing.none.dp, Spacing.lg.dp)
        val stacked = maxWidth < (Dimensions.gitCommitButtonMinHorizontalWidth + Spacing.sm * 2).dp
        val editorMinimum = if (stacked) Dimensions.gitCommitAreaMinHeight.dp else Dimensions.gitCommitCompactHeight.dp
        val headerHeight = (Dimensions.panelHeaderHeight + Dimensions.gitChangesHeaderHeight).dp
        val minimumReview = headerHeight + Dimensions.gitChangeRowHeight.dp * 3
        val compact = maxHeight < minimumReview + editorMinimum
        var composing by remember(compact, state.integration) { mutableStateOf(false) }
        val reviewHeight = headerHeight + Dimensions.gitChangeRowHeight.dp * 7
        val automatic = minOf(Dimensions.gitCommitAreaDefaultHeight.dp, maxHeight - reviewHeight)
        val maximum =
            minOf(
                Dimensions.gitCommitAreaMaxHeight.dp,
                maxHeight - minimumReview,
            ).coerceAtLeast(editorMinimum)
        val commitHeight = (preferredCommitHeight ?: automatic).coerceInDp(editorMinimum, maximum)
        Column(Modifier.fillMaxSize()) {
            if (!compact || !composing) {
                CommitHeader(
                    isBusy = state.isBusy,
                    canRevertSelected = !state.isBusy && selection.files.isNotEmpty(),
                    viewMode = state.changesViewMode,
                    hasDirectories = allDirectoryPaths.isNotEmpty(),
                    onRefresh = viewModel::refresh,
                    onShowHistory = onShowHistory,
                    onRevertSelected = { requestRollback(selection.files) },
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
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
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
                    fileCount = files.size,
                    stagingMessage = state.stagingMessage,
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
                                    indentStep = indentStep,
                                    viewMode = state.changesViewMode,
                                    selection = selection,
                                    collapsedDirectories = collapsedDirectories,
                                    isBusy = state.isBusy,
                                    onToggleStage = viewModel::toggleStage,
                                    onStageDirectory = { dir ->
                                        val selection = dir.changes.stageSelection()
                                        viewModel.setStaged(dir.changes, selection != StageSelection.CHECKED)
                                    },
                                    onToggleDirectory = toggleDirectory,
                                    onSelectFile = selectFile,
                                    onRollback = requestRollback,
                                    onIgnore = ignoreChange,
                                    onIgnoreDirectory = ignoreDirectory,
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
                                    indentStep = indentStep,
                                    viewMode = state.changesViewMode,
                                    selection = selection,
                                    collapsedDirectories = collapsedDirectories,
                                    isBusy = state.isBusy,
                                    onToggleStage = viewModel::toggleStage,
                                    onStageDirectory = { dir ->
                                        val selection = dir.changes.stageSelection()
                                        viewModel.setStaged(dir.changes, selection != StageSelection.CHECKED)
                                    },
                                    onToggleDirectory = toggleDirectory,
                                    onSelectFile = selectFile,
                                    onRollback = requestRollback,
                                    onIgnore = ignoreChange,
                                    onIgnoreDirectory = ignoreDirectory,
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
                                    indentStep = indentStep,
                                    viewMode = state.changesViewMode,
                                    selection = selection,
                                    collapsedDirectories = collapsedDirectories,
                                    isBusy = state.isBusy,
                                    onToggleStage = viewModel::toggleStage,
                                    onStageDirectory = { dir ->
                                        val selection = dir.changes.stageSelection()
                                        viewModel.setStaged(dir.changes, selection != StageSelection.CHECKED)
                                    },
                                    onToggleDirectory = toggleDirectory,
                                    onSelectFile = selectFile,
                                    onRollback = requestRollback,
                                    onIgnore = ignoreChange,
                                    onIgnoreDirectory = ignoreDirectory,
                                    onOpenFile = onOpenFile,
                                )
                            }
                        }
                    }
                }
            }
            if (state.integration != null) {
                IntegrationRecovery(state, viewModel, onSaveOpenDocuments)
            } else if (compact) {
                IntelliJButton(
                    text =
                        if (composing) {
                            "Back to changes (${state.staged.size} staged)"
                        } else {
                            "Commit… (${state.staged.size} staged)"
                        },
                    onClick = { composing = !composing },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                HorizontalDragHandle(
                    onDelta = { delta ->
                        preferredCommitHeight = (commitHeight - delta).coerceInDp(editorMinimum, maximum)
                    },
                )
            }
            if (state.integration == null && (!compact || composing)) {
                CommitEditor(
                    snapshot,
                    viewModel,
                    onSaveOpenDocuments,
                    modifier =
                        if (compact) {
                            Modifier.weight(1f)
                        } else {
                            Modifier.height(commitHeight)
                        },
                )
            }
        }
    }

    state.conflict?.let { conflict ->
        ConflictEditor(conflict, state, viewModel::dismissReview) { viewModel.applyResolution(conflict, it) }
    }

    pendingRollback?.let { rollbackTargets ->
        val untrackedOnly = rollbackTargets.all { it.type == GitChangeType.UNTRACKED && !it.staged }
        val message =
            if (untrackedOnly) deleteUnversionedMessage(rollbackTargets) else revertChangesMessage(rollbackTargets)
        ConfirmationDialog(
            title = if (untrackedOnly) "Delete unversioned file(s)?" else "Revert uncommitted changes?",
            message = "$message\n\n${state.repositoryPath}".trimEnd(),
            confirmLabel = if (untrackedOnly) "Delete" else "Revert changes",
            onConfirm = {
                viewModel.discardChanges(rollbackTargets.distinctBy { it.path })
                pendingRollback = null
            },
            onDismiss = { pendingRollback = null },
        )
    }
}

@Composable
private fun CommitEditor(
    snapshot: State<GitState>,
    viewModel: GitViewModel,
    onSaveOpenDocuments: suspend () -> Boolean,
    modifier: Modifier,
) {
    val state = snapshot.value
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
        modifier = modifier,
    )
}

@Composable
private fun rememberChangeTree(
    changes: List<GitChange>,
    grouped: Boolean,
    collapsed: Set<String>,
): List<GitChangeTreeItem> =
    remember(changes, grouped, collapsed) {
        if (grouped) buildGitChangeTreeItems(changes, collapsed) else emptyList()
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
    indentStep: Dp,
    viewMode: GitChangesViewMode,
    selection: GitChangeSelection,
    collapsedDirectories: Set<String>,
    isBusy: Boolean,
    onToggleStage: (GitChange) -> Unit,
    onStageDirectory: (GitChangeTreeItem.Directory) -> Unit,
    onToggleDirectory: (String) -> Unit,
    onSelectFile: (GitChange, Boolean, Boolean) -> Unit,
    onRollback: (List<GitChange>) -> Unit,
    onIgnore: (GitChange) -> Unit,
    onIgnoreDirectory: (GitChangeTreeItem.Directory) -> Unit,
    onOpenFile: ((String) -> Unit)?,
) {
    if (viewMode == GitChangesViewMode.FLAT) {
        items(changes, key = { "$sectionPrefix:${it.staged}:${it.path}" }) { change ->
            ChangeRow(
                change = change,
                selection = selection,
                showParentPath = true,
                onToggle = { onToggleStage(change) },
                onClick = { toggle, extend -> onSelectFile(change, toggle, extend) },
                onRollback = onRollback,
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
                        indent = indentStep * item.depth,
                        isExpanded = item.path !in collapsedDirectories,
                        canStage = !isBusy,
                        canRevert = !isBusy,
                        onToggleExpanded = { onToggleDirectory(item.path) },
                        onToggleStage = { onStageDirectory(item) },
                        onIgnore = { onIgnoreDirectory(item) },
                        onRollback = { onRollback(item.changes) },
                    )
                }

                is GitChangeTreeItem.File -> {
                    ChangeRow(
                        change = item.change,
                        selection = selection,
                        indent = indentStep * item.depth,
                        showParentPath = false,
                        onToggle = { onToggleStage(item.change) },
                        onClick = { toggle, extend -> onSelectFile(item.change, toggle, extend) },
                        onRollback = onRollback,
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
    onShowHistory: (() -> Unit)?,
    onRevertSelected: () -> Unit,
    onToggleViewMode: () -> Unit,
    onExpandAll: () -> Unit,
    onCollapseAll: () -> Unit,
) {
    val flat = viewMode == GitChangesViewMode.FLAT
    ToolWindowHeader("Commit") {
        onShowHistory?.let { ToolWindowButton(Icons.Default.History, it, "Show history") }
        ToolWindowButton(Icons.Default.Refresh, onRefresh, "Refresh Git status", enabled = !isBusy)
        ToolWindowButton(Icons.AutoMirrored.Filled.Undo, onRevertSelected, "Revert", enabled = canRevertSelected)
        ToolWindowButton(
            icon = if (flat) Icons.Default.AccountTree else Icons.AutoMirrored.Filled.ViewList,
            onClick = onToggleViewMode,
            contentDescription = if (flat) "Group changes by directory" else "Show changes as a flat list",
        )
        if (!flat && hasDirectories) {
            ToolWindowButton(Icons.Default.UnfoldMore, onExpandAll, "Expand all directories")
            ToolWindowButton(Icons.Default.UnfoldLess, onCollapseAll, "Collapse all directories")
        }
    }
}

@Composable
private fun ChangesHeader(
    stagingMessage: String?,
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
            text = stagingMessage ?: "$stagedCount staged · $fileCount total",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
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
                .focusOutline()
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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

/** Staged and unstaged rows are selected separately, but a revert restores the whole path. */
private class GitChangeSelection(
    val keys: Set<GitChangeKey>,
    changes: List<GitChange>,
    val duplicateNames: Set<String>,
) {
    val files = changes.filter { it.selectionKey() in keys }.distinctBy { it.path }
    val deleteOnly = files.all { it.type == GitChangeType.UNTRACKED && !it.staged }
}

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
    val colors = LocalIntelliJColors.current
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
                .background(if (isSelected) colors.accent else Color.Transparent)
                .border(
                    Dimensions.gitStageCheckboxBorderWidth.dp,
                    when {
                        !enabled -> colors.border
                        isSelected -> colors.accent
                        else -> colors.iconDefault
                    },
                    RoundedCornerShape(Dimensions.gitStageCheckboxCornerRadius.dp),
                ).semantics { this.contentDescription = contentDescription }
                .focusOutline(
                    color = if (isSelected) colors.buttonPrimaryForeground else colors.inputBorderFocused,
                    shape = RoundedCornerShape(Dimensions.gitStageCheckboxCornerRadius.dp),
                ).triStateToggleable(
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
                tint = colors.buttonPrimaryForeground,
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
    selection: GitChangeSelection,
    indent: Dp = Spacing.none.dp,
    showParentPath: Boolean,
    onToggle: () -> Unit,
    onClick: (toggle: Boolean, extend: Boolean) -> Unit,
    onRollback: (List<GitChange>) -> Unit,
    onIgnore: () -> Unit,
    onOpenFile: (() -> Unit)?,
    canRevert: Boolean,
    canStage: Boolean,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var clickModifiers by remember { mutableStateOf(PointerKeyboardModifiers()) }
    var menuOffset by remember { mutableStateOf<IntOffset?>(null) }
    val menuAnchor =
        with(LocalDensity.current) {
            IntOffset(Spacing.lg.dp.roundToPx(), Dimensions.gitChangeRowHeight.dp.roundToPx())
        }
    val showDirectory = showParentPath && change.fileName() in selection.duplicateNames
    val rowHeight = Dimensions.gitChangeRowHeight.dp + if (showDirectory) Spacing.lg.dp else Spacing.none.dp
    val isSelected = change.selectionKey() in selection.keys
    val isUntracked = change.type == GitChangeType.UNTRACKED && !change.staged
    val deleteOnly = if (isSelected) selection.deleteOnly else isUntracked
    val verb = if (deleteOnly) "Delete" else "Revert"
    val multiple = isSelected && selection.files.size > 1
    val actionLabel = if (multiple) "$verb ${selection.files.size} selected files" else verb
    val rollback = { onRollback(if (isSelected) selection.files else listOf(change)) }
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
                    .height(rowHeight)
                    .background(backgroundColor)
                    .focusOutline()
                    .semantics { selected = isSelected }
                    .hoverable(interactionSource)
                    .onPreviewKeyEvent { event ->
                        if (!event.opensContextMenu()) return@onPreviewKeyEvent false
                        menuOffset = menuAnchor
                        true
                    }.pointerInput(change) {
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
                    }.clickable(onClickLabel = "Preview changes to ${change.path}") {
                        val modifiers = clickModifiers
                        clickModifiers = PointerKeyboardModifiers()
                        onClick(modifiers.isCtrlPressed || modifiers.isMetaPressed, modifiers.isShiftPressed)
                    }.padding(start = Spacing.md.dp + indent, end = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            StageCheckbox(
                selection = if (change.staged) StageSelection.CHECKED else StageSelection.UNCHECKED,
                enabled = canStage,
                contentDescription = if (change.staged) "Unstage ${change.path}" else "Stage ${change.path}",
                onToggle = onToggle,
            )
            FileBadge(fileName = change.fileName())
            Column(Modifier.weight(1f)) {
                ToolWindowPath(
                    path = change.path,
                    parent = if (showParentPath && !showDirectory) change.parentPath() else "",
                    color =
                        if (isSelected || isUntracked) {
                            LocalIntelliJColors.current.textPrimary
                        } else {
                            change.type.statusColor()
                        },
                    fontSize = 13.sp,
                )
                if (showDirectory) {
                    Text(
                        change.parentPath().ifEmpty { "." },
                        color = LocalIntelliJColors.current.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(modifier = Modifier.size(Dimensions.iconLg.dp)) {
                if (isHovered || isSelected) {
                    IconButton(
                        onClick = rollback,
                        enabled = canRevert,
                        modifier = Modifier.size(Dimensions.iconLg.dp),
                    ) {
                        Icon(
                            imageVector =
                                if (deleteOnly) {
                                    Icons.Default.DeleteOutline
                                } else {
                                    Icons.AutoMirrored.Filled.Undo
                                },
                            contentDescription =
                                when {
                                    multiple -> actionLabel
                                    deleteOnly -> "Delete unversioned file ${change.path}"
                                    else -> "Revert uncommitted changes in ${change.path}"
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
                        rollbackLabel = actionLabel,
                        onRollback = rollback,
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
                        .height(rowHeight)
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
    rollbackLabel: String,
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
                label = "$rollbackLabel…",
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
    indent: Dp,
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
                    .padding(start = Spacing.xs.dp + indent, end = Spacing.sm.dp),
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
