package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.project.FileActionResult
import su.kidoz.jetaprog.app.project.ProjectFileActions
import su.kidoz.jetaprog.app.project.projectGitignoreMatcher
import su.kidoz.jetaprog.app.ui.components.FileIcon
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.opensContextMenu
import su.kidoz.jetaprog.app.ui.dialogs.projectfile.ProjectFileDeleteDialog
import su.kidoz.jetaprog.app.ui.dialogs.projectfile.ProjectFileNameDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.ProjectTextSearcher
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.vcs.GitChangeType
import su.kidoz.jetaprog.vcs.ignore.GitignoreMatcher
import java.io.File

/**
 * Modern flat-styled Project panel (file tree).
 *
 * Features:
 * - Uses background difference instead of border
 * - More tree node spacing (28dp)
 * - Better icon alignment
 * - Smooth hover states
 *
 * @param expandedDirs Optional externally-owned expansion state; when given,
 *   the panel reads and writes it so the host can persist tree expansion.
 * @param gitStatuses Optional map of repository-relative file paths (using `/`)
 *   to their current Git change type, used to tint modified/added/untracked nodes.
 * @param gitignoreVersion Optional external counter incremented when `.gitignore` changes outside the tree.
 * @param onAddToGit Optional callback to stage a repository-relative path (`git add`).
 * @param onAddToGitignore Optional callback to add a repository-relative path to `.gitignore`.
 * @param onShowGitDiff Optional callback to open a repository-relative file in the Git diff viewer.
 * @param onFileCreated Optional callback invoked with the absolute path of a newly created file.
 */
@Composable
@Suppress("LongParameterList")
public fun ProjectPanel(
    projectPath: String,
    onFileOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    fileSystem: FileSystem? = null,
    fileActions: ProjectFileActions? = null,
    onMessage: (String) -> Unit = {},
    onPathRemoved: (String) -> Unit = {},
    expandedDirs: SnapshotStateMap<String, Boolean>? = null,
    gitStatuses: Map<String, GitChangeType> = emptyMap(),
    gitignoreVersion: Int = 0,
    onAddToGit: ((String) -> Unit)? = null,
    onAddToGitignore: ((String) -> Unit)? = null,
    onShowGitDiff: ((String) -> Unit)? = null,
    onFileCreated: ((String) -> Unit)? = null,
    activePath: String? = null,
) {
    val projectName = remember(projectPath) { File(projectPath).name }
    var rootFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    val ownedExpandedDirs = remember { mutableStateMapOf<String, Boolean>() }
    val expandedDirs = expandedDirs ?: ownedExpandedDirs
    val childrenCache = remember { mutableStateMapOf<String, List<File>>() }
    val selectedPath = activePath
    val tree = rememberLazyListState()
    val horizontal = rememberScrollState()
    val viewport = with(LocalDensity.current) { horizontal.viewportSize.toDp() }
    var rootExpanded by remember(projectPath) { mutableStateOf(true) }
    val root = remember(projectPath) { File(projectPath).normalize() }
    val activeFile =
        remember(root, activePath) {
            activePath?.let { File(it).normalize() }?.takeIf { it.startsWith(root) && it != root }
        }
    val reveal = remember(activePath) { mutableStateOf<BringIntoViewRequester?>(null) }
    var pendingAction by remember { mutableStateOf<ProjectFileAction?>(null) }
    var renamingPath by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Ignore rules are cached per matcher, so a new instance is how the tree
    // picks up an edited .gitignore. Bumping the epoch replaces it.
    var gitignoreEpoch by remember(projectPath) { mutableStateOf(0) }
    val gitignore =
        remember(projectPath, gitignoreEpoch, gitignoreVersion) {
            projectGitignoreMatcher(projectPath)
        }
    val invalidateGitignore: () -> Unit = { gitignoreEpoch++ }

    // Reloads a directory listing after the tree or disk changes.
    val reloadDirectory: (String) -> Unit = { path ->
        val children = listDirectory(path)
        if (path == projectPath) rootFiles = children else childrenCache[path] = children
    }

    LaunchedEffect(projectPath) {
        rootFiles = listDirectory(projectPath)
    }

    // Keep the root in sync with disk; expanded directories watch themselves.
    WatchDirectory(fileSystem, projectPath) {
        reloadDirectory(projectPath)
        invalidateGitignore()
    }

    val runAction: (suspend () -> FileActionResult) -> Unit = { operation ->
        scope.launch {
            when (val result = operation()) {
                is FileActionResult.Success -> {
                    // The watcher refreshes too, but this keeps the tree instant.
                    File(result.path).parentFile?.path?.let(reloadDirectory)
                }

                is FileActionResult.Failure -> {
                    onMessage(result.reason)
                }
            }
        }
    }

    val menuItemsFor: (File) -> List<ProjectTreeMenuItem> = { file ->
        val normalizedRoot = projectPath.trimEnd('/', '\\').replace('\\', '/')
        val normalizedPath = file.absolutePath.replace('\\', '/')
        val relativePath =
            if (normalizedPath.startsWith("$normalizedRoot/")) {
                normalizedPath.removePrefix("$normalizedRoot/")
            } else {
                ""
            }
        val isIgnored = gitignore.isIgnored(file.absolutePath, file.isDirectory)
        val gitStatus = if (file.isDirectory || relativePath.isEmpty()) null else gitStatuses[relativePath]
        val hasChangedChild =
            file.isDirectory &&
                relativePath.isNotEmpty() &&
                gitStatuses.keys.any { path -> path.startsWith("$relativePath/") }
        buildProjectTreeMenu(
            file = file,
            relativePath = relativePath,
            isRoot = file.absolutePath == projectPath,
            isIgnored = isIgnored,
            gitStatus = gitStatus,
            hasChangedChild = hasChangedChild,
            enabled = fileActions != null,
            onAction = { action -> pendingAction = action },
            // Renaming is edited in the row itself rather than in a dialog.
            onRename = { path -> renamingPath = path },
            onAddToGit = onAddToGit,
            onAddToGitignore =
                onAddToGitignore?.let { ignore ->
                    { rel ->
                        ignore(rel)
                        invalidateGitignore()
                    }
                },
            onShowGitDiff = onShowGitDiff,
        )
    }

    val commitRename: (String, String) -> Unit = { path, newName ->
        renamingPath = null
        if (newName != File(path).name) {
            fileActions?.let { actions ->
                runAction {
                    actions.rename(path, newName).also { result ->
                        if (result is FileActionResult.Success) onPathRemoved(path)
                    }
                }
            }
        }
    }

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .background(LocalIntelliJColors.current.treeBackground),
    ) {
        ToolWindowHeader("Project") {
            ToolWindowButton(
                icon = Icons.Default.MyLocation,
                contentDescription = "Reveal active file",
                enabled = activeFile != null,
                onClick = {
                    if (activeFile != null) {
                        val ancestors =
                            generateSequence(activeFile.parentFile) { it.parentFile }
                                .takeWhile { it != root }
                        ancestors.forEach { expandedDirs[it.absolutePath] = true }
                        rootExpanded = true
                        val first = activeFile.relativeTo(root).path.substringBefore(File.separatorChar)
                        val index = rootFiles.indexOfFirst { it.name == first }
                        if (index >= 0) {
                            reveal.value = BringIntoViewRequester()
                            scope.launch {
                                horizontal.scrollTo(0)
                                tree.scrollToItem(index + 1)
                            }
                        }
                    }
                },
            )
            ToolWindowButton(
                icon = Icons.Default.Refresh,
                onClick = {
                    // Drop cached listings so expanded directories reload from disk.
                    childrenCache.keys.toList().forEach { path -> childrenCache[path] = listDirectory(path) }
                    rootFiles = listDirectory(projectPath)
                    invalidateGitignore()
                },
                contentDescription = "Refresh",
            )
            ToolWindowButton(
                icon = Icons.Default.UnfoldLess,
                contentDescription = "Collapse all folders",
                enabled = expandedDirs.values.any { it },
                onClick = {
                    expandedDirs.clear()
                    scope.launch {
                        horizontal.scrollTo(0)
                        tree.scrollToItem(0)
                    }
                },
            )
        }

        // Project tree
        LazyColumn(
            state = tree,
            modifier =
                Modifier
                    .fillMaxSize()
                    .horizontalScroll(horizontal)
                    .padding(vertical = Spacing.xs.dp),
        ) {
            // Project root
            item {
                ProjectTreeNode(
                    file = File(projectPath),
                    viewport = viewport,
                    displayName = projectName,
                    isRoot = true,
                    isExpanded = rootExpanded,
                    indent = 0,
                    isSelected = false,
                    isIgnored = false,
                    gitStatus = null,
                    onFileClick = { }, // Root is always a directory, so no file click action
                    onToggleExpand = { rootExpanded = !rootExpanded },
                    menuItems = menuItemsFor,
                    isRenaming = false,
                    onRenameCommit = { },
                    onRenameCancel = { },
                )
            }

            // Root files
            items(if (rootExpanded) rootFiles else emptyList(), key = { it.absolutePath }) { file ->
                FileTreeNode(
                    viewport = viewport,
                    reveal = reveal,
                    file = file,
                    projectRoot = projectPath,
                    indent = 1,
                    expandedDirs = expandedDirs,
                    childrenCache = childrenCache,
                    selectedPath = selectedPath,
                    onFileClick = onFileOpen,
                    fileSystem = fileSystem,
                    gitignore = gitignore,
                    gitStatuses = gitStatuses,
                    onGitignoreInvalidate = invalidateGitignore,
                    menuItems = menuItemsFor,
                    renamingPath = renamingPath,
                    onRenameCommit = commitRename,
                    onRenameCancel = { renamingPath = null },
                )
            }
        }
    }

    ProjectFileActionDialogs(
        action = pendingAction,
        onDismiss = { pendingAction = null },
        onCreateFile = { parent, name ->
            pendingAction = null
            fileActions?.let { actions ->
                runAction {
                    actions.createFile(parent, name).also { result ->
                        if (result is FileActionResult.Success) {
                            onFileOpen(result.path)
                            onFileCreated?.invoke(result.path)
                        }
                    }
                }
            }
        },
        onCreateFolder = { parent, name ->
            pendingAction = null
            fileActions?.let { actions -> runAction { actions.createDirectory(parent, name) } }
        },
        onDelete = { path ->
            pendingAction = null
            fileActions?.let { actions ->
                runAction {
                    actions.delete(path).also { result ->
                        if (result is FileActionResult.Success) onPathRemoved(path)
                    }
                }
            }
        },
    )
}

/** Menu entries for a tree row; directories can also receive new children, and Git files/directories expose VCS actions. */
@Suppress("LongParameterList", "CyclomaticComplexMethod")
internal fun buildProjectTreeMenu(
    file: File,
    relativePath: String,
    isRoot: Boolean,
    isIgnored: Boolean,
    gitStatus: GitChangeType?,
    hasChangedChild: Boolean,
    enabled: Boolean,
    onAction: (ProjectFileAction) -> Unit,
    onRename: (String) -> Unit,
    onAddToGit: ((String) -> Unit)?,
    onAddToGitignore: ((String) -> Unit)?,
    onShowGitDiff: ((String) -> Unit)?,
): List<ProjectTreeMenuItem> {
    if (!enabled) return emptyList()
    val path = file.absolutePath
    return buildList {
        if (file.isDirectory) {
            add(
                ProjectTreeMenuItem(
                    label = "New File…",
                    onClick = { onAction(ProjectFileAction.NewFile(path)) },
                ),
            )
            add(
                ProjectTreeMenuItem(
                    label = "New Folder…",
                    onClick = { onAction(ProjectFileAction.NewFolder(path)) },
                ),
            )
        }
        if (!isRoot && !isIgnored && relativePath.isNotEmpty()) {
            var startedGitGroup = false
            val canAdd =
                onAddToGit != null &&
                    ((!file.isDirectory && gitStatus == GitChangeType.UNTRACKED) || hasChangedChild)
            if (canAdd) {
                add(
                    ProjectTreeMenuItem(
                        label = "Add to Git",
                        onClick = { onAddToGit(relativePath) },
                        startsGroup = true,
                    ),
                )
                startedGitGroup = true
            }
            val canIgnore =
                onAddToGitignore != null &&
                    (file.isDirectory || gitStatus == GitChangeType.UNTRACKED)
            if (canIgnore) {
                val ignoreTarget = if (file.isDirectory) "$relativePath/" else relativePath
                add(
                    ProjectTreeMenuItem(
                        label = "Add to .gitignore",
                        onClick = { onAddToGitignore(ignoreTarget) },
                        startsGroup = !startedGitGroup,
                    ),
                )
                startedGitGroup = true
            }
            if (!file.isDirectory && gitStatus != null && onShowGitDiff != null) {
                add(
                    ProjectTreeMenuItem(
                        label = "Show Diff",
                        onClick = { onShowGitDiff(relativePath) },
                        startsGroup = !startedGitGroup,
                    ),
                )
            }
        }
        if (!isRoot) {
            add(
                ProjectTreeMenuItem(
                    label = "Rename",
                    onClick = { onRename(path) },
                    startsGroup = true,
                ),
            )
            add(
                ProjectTreeMenuItem(
                    label = "Delete…",
                    onClick = { onAction(ProjectFileAction.Delete(path, file.name, file.isDirectory)) },
                    isDestructive = true,
                ),
            )
        }
    }
}

/** A file operation awaiting confirmation in a dialog. Rename is edited inline instead. */
internal sealed interface ProjectFileAction {
    data class NewFile(
        val parentDirectory: String,
    ) : ProjectFileAction

    data class NewFolder(
        val parentDirectory: String,
    ) : ProjectFileAction

    data class Delete(
        val path: String,
        val name: String,
        val isDirectory: Boolean,
    ) : ProjectFileAction
}

@Composable
private fun ProjectFileActionDialogs(
    action: ProjectFileAction?,
    onDismiss: () -> Unit,
    onCreateFile: (String, String) -> Unit,
    onCreateFolder: (String, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    if (action == null) return

    when (action) {
        is ProjectFileAction.NewFile -> {
            ProjectFileNameDialog(
                title = "New File",
                confirmLabel = "Create",
                initialName = "",
                onConfirm = { name -> onCreateFile(action.parentDirectory, name) },
                onDismiss = onDismiss,
            )
        }

        is ProjectFileAction.NewFolder -> {
            ProjectFileNameDialog(
                title = "New Folder",
                confirmLabel = "Create",
                initialName = "",
                onConfirm = { name -> onCreateFolder(action.parentDirectory, name) },
                onDismiss = onDismiss,
            )
        }

        is ProjectFileAction.Delete -> {
            ProjectFileDeleteDialog(
                name = action.name,
                isDirectory = action.isDirectory,
                onConfirm = { onDelete(action.path) },
                onDismiss = onDismiss,
            )
        }
    }
}

/**
 * Reloads a directory whenever its contents change on disk.
 *
 * Watching is non-recursive and scoped to the composable's lifetime, so only
 * directories actually visible in the tree are watched — a recursive watch of
 * the project root would register every build output directory.
 */
@Composable
private fun WatchDirectory(
    fileSystem: FileSystem?,
    path: String,
    onChanged: () -> Unit,
) {
    if (fileSystem == null) return
    LaunchedEffect(path) {
        runCatching {
            fileSystem
                .watch(path, recursive = false)
                .conflate()
                .collectLatest {
                    // Coalesce bursts (a save can emit several events).
                    delay(WATCH_DEBOUNCE_MS)
                    onChanged()
                }
        }
    }
}

/**
 * Lists visible children of [path], directories first.
 *
 * Build output and tooling directories are hidden — they are churn-heavy noise
 * and expanding them would start file watchers on them. The exclusion set is
 * shared with project-wide search so both views hide the same things. Other
 * dot-files (`.gitignore`, `.editorconfig`, `.github`) stay visible, as they do
 * in IntelliJ and VS Code.
 */
private fun listDirectory(path: String): List<File> =
    File(path)
        .listFiles()
        ?.filterNot { it.isDirectory && it.name in ProjectTextSearcher.DEFAULT_EXCLUDED_DIRECTORIES }
        ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        ?: emptyList()

/** Delay used to coalesce bursts of file-system events. */
private const val WATCH_DEBOUNCE_MS = 150L

@Composable
@Suppress("LongParameterList")
private fun FileTreeNode(
    file: File,
    viewport: Dp,
    reveal: MutableState<BringIntoViewRequester?>,
    projectRoot: String,
    indent: Int,
    expandedDirs: MutableMap<String, Boolean>,
    childrenCache: MutableMap<String, List<File>>,
    selectedPath: String?,
    onFileClick: (String) -> Unit,
    fileSystem: FileSystem?,
    gitignore: GitignoreMatcher,
    gitStatuses: Map<String, GitChangeType>,
    onGitignoreInvalidate: () -> Unit,
    menuItems: (File) -> List<ProjectTreeMenuItem>,
    renamingPath: String?,
    onRenameCommit: (String, String) -> Unit,
    onRenameCancel: () -> Unit,
) {
    val isDirectory = file.isDirectory
    val path = file.absolutePath
    val isExpanded = expandedDirs[path] == true
    // Matching walks the whole ancestor chain, so cache it per row and matcher.
    val isIgnored = remember(path, isDirectory, gitignore) { gitignore.isIgnored(path, isDirectory) }
    val relativePath =
        remember(path, projectRoot) {
            val root = projectRoot.trimEnd('/', '\\').replace('\\', '/')
            val normalized = path.replace('\\', '/')
            if (normalized.startsWith("$root/")) normalized.removePrefix("$root/") else normalized
        }
    val gitStatus = if (isDirectory) null else gitStatuses[relativePath]

    // Load children when expanded
    LaunchedEffect(isExpanded) {
        if (isDirectory && isExpanded && !childrenCache.containsKey(path)) {
            childrenCache[path] = listDirectory(path)
        }
    }

    // Only expanded directories are watched, so the watcher set matches what is visible.
    if (isDirectory && isExpanded) {
        WatchDirectory(fileSystem, path) {
            childrenCache[path] = listDirectory(path)
            onGitignoreInvalidate()
        }
    }

    Column {
        ProjectTreeNode(
            viewport = viewport,
            reveal = reveal.takeIf { path == selectedPath },
            file = file,
            displayName = file.name,
            isRoot = false,
            isExpanded = isExpanded,
            indent = indent,
            isSelected = !isDirectory && path == selectedPath,
            isIgnored = isIgnored,
            gitStatus = gitStatus,
            onFileClick = { onFileClick(path) },
            onToggleExpand = {
                if (isDirectory) {
                    expandedDirs[path] = !isExpanded
                }
            },
            menuItems = menuItems,
            isRenaming = path == renamingPath,
            onRenameCommit = { newName -> onRenameCommit(path, newName) },
            onRenameCancel = onRenameCancel,
        )

        // Children
        if (isExpanded) {
            childrenCache[path]?.forEach { child ->
                FileTreeNode(
                    viewport = viewport,
                    reveal = reveal,
                    file = child,
                    projectRoot = projectRoot,
                    indent = indent + 1,
                    expandedDirs = expandedDirs,
                    childrenCache = childrenCache,
                    selectedPath = selectedPath,
                    onFileClick = onFileClick,
                    fileSystem = fileSystem,
                    gitignore = gitignore,
                    gitStatuses = gitStatuses,
                    onGitignoreInvalidate = onGitignoreInvalidate,
                    menuItems = menuItems,
                    renamingPath = renamingPath,
                    onRenameCommit = onRenameCommit,
                    onRenameCancel = onRenameCancel,
                )
            }
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun ProjectTreeNode(
    file: File,
    viewport: Dp,
    reveal: MutableState<BringIntoViewRequester?>? = null,
    displayName: String,
    isRoot: Boolean,
    isExpanded: Boolean,
    indent: Int,
    isSelected: Boolean,
    isIgnored: Boolean,
    gitStatus: GitChangeType?,
    onFileClick: () -> Unit,
    onToggleExpand: () -> Unit,
    menuItems: (File) -> List<ProjectTreeMenuItem>,
    isRenaming: Boolean,
    onRenameCommit: (String) -> Unit,
    onRenameCancel: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isDirectory = file.isDirectory
    val focusManager = LocalFocusManager.current
    var menuOffset by remember(file) { mutableStateOf<IntOffset?>(null) }
    val rowHeight = treeRowHeight()
    val anchor = with(LocalDensity.current) { IntOffset(Spacing.lg.dp.roundToPx(), rowHeight.roundToPx()) }

    val backgroundColor =
        when {
            isSelected -> LocalIntelliJColors.current.treeSelectionBackground
            isHovered -> LocalIntelliJColors.current.treeHoverBackground
            else -> Color.Transparent
        }

    val request = reveal?.value
    if (request != null) {
        LaunchedEffect(request) {
            request.bringIntoView()
            if (reveal.value === request) reveal.value = null
        }
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .widthIn(min = viewport)
                    .then(if (request != null) Modifier.bringIntoViewRequester(request) else Modifier)
                    .heightIn(min = treeRowHeight())
                    .background(backgroundColor)
                    .hoverable(interactionSource)
                    .focusOutline()
                    .semantics {
                        selected = isSelected
                        if (isDirectory) stateDescription = if (isExpanded) "Expanded" else "Collapsed"
                    }.onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || isRenaming) return@onPreviewKeyEvent false
                        if (it.opensContextMenu()) {
                            menuOffset = anchor
                            return@onPreviewKeyEvent true
                        }
                        when (it.key) {
                            Key.DirectionUp -> {
                                focusManager.moveFocus(FocusDirection.Up)
                            }

                            Key.DirectionDown -> {
                                focusManager.moveFocus(FocusDirection.Down)
                            }

                            Key.DirectionLeft, Key.DirectionRight -> {
                                if (isDirectory && isExpanded == (it.key == Key.DirectionLeft)) onToggleExpand()
                                isDirectory
                            }

                            else -> {
                                false
                            }
                        }
                    }.clickable { if (isDirectory) onToggleExpand() else onFileClick() }
                    .pointerInput(file) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Press &&
                                    event.buttons.isSecondaryPressed
                                ) {
                                    val position = event.changes.first().position
                                    menuOffset = IntOffset(position.x.toInt(), position.y.toInt())
                                }
                            }
                        }
                    }.padding(start = Spacing.xs.dp, end = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Indent guides — one vertical line per depth level.
            repeat(indent) {
                IndentGuide()
            }
            // Expand/Collapse icon
            if (isDirectory) {
                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.textSecondary,
                    modifier = Modifier.size(Dimensions.toolbarIcon.dp),
                )
            } else {
                Box(modifier = Modifier.width(Dimensions.toolbarIcon.dp))
            }

            // File/Folder icon
            if (isDirectory) {
                Icon(
                    imageVector = if (isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                    contentDescription = null,
                    tint =
                        if (isIgnored) {
                            LocalIntelliJColors.current.treeForegroundIgnored
                        } else {
                            LocalIntelliJColors.current.iconFolder
                        },
                    modifier = Modifier.size(Dimensions.iconLg.dp).padding(end = Spacing.xs.dp),
                )
            } else {
                FileIcon(
                    fileName = file.name,
                    isIgnored = isIgnored,
                    modifier = Modifier.padding(end = Spacing.xs.dp),
                )
            }

            // Name — replaced by an inline editor while renaming.
            if (isRenaming) {
                InlineNameEditor(
                    initialName = displayName,
                    onCommit = onRenameCommit,
                    onCancel = onRenameCancel,
                )
            } else {
                Text(
                    text = displayName,
                    color =
                        when {
                            // Excluded by .gitignore — dimmed, the way IntelliJ and VS Code show it.
                            isIgnored -> LocalIntelliJColors.current.treeForegroundIgnored

                            isSelected -> LocalIntelliJColors.current.textPrimary

                            gitStatus != null -> gitStatus.statusColor()

                            isRoot -> LocalIntelliJColors.current.textPrimary

                            else -> LocalIntelliJColors.current.treeForeground
                        },
                    fontSize = 13.sp,
                    fontWeight = if (isRoot) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        menuOffset?.let { offset ->
            val items = menuItems(file)
            if (items.isEmpty()) {
                menuOffset = null
            } else {
                ProjectTreeContextMenu(
                    offset = offset,
                    items = items,
                    onDismiss = { menuOffset = null },
                )
            }
        }

        // Left accent bar on the selected row.
        if (isSelected) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(Dimensions.selectionAccentWidth.dp)
                        .height(treeRowHeight())
                        .background(LocalIntelliJColors.current.treeSelectionAccent),
            )
        }
    }
}

/**
 * In-place name editor shown in a tree row during rename.
 *
 * Enter commits, Escape cancels, and losing focus cancels — clicking elsewhere
 * should never silently rename a file.
 */
@Composable
private fun InlineNameEditor(
    initialName: String,
    onCommit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    val focusRequester = remember { FocusRequester() }
    // Guards against the focus-loss cancel firing after a commit.
    var isFinished by remember(initialName) { mutableStateOf(false) }

    LaunchedEffect(initialName) {
        focusRequester.requestFocus()
    }

    BasicTextField(
        value = name,
        onValueChange = { name = it },
        singleLine = true,
        textStyle =
            TextStyle(
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 13.sp,
            ),
        cursorBrush = SolidColor(LocalIntelliJColors.current.accent),
        modifier =
            Modifier
                .widthIn(min = 120.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(LocalIntelliJColors.current.inputBackground)
                .padding(horizontal = Spacing.xs.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    if (!focusState.isFocused && !isFinished) {
                        isFinished = true
                        onCancel()
                    }
                }.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) {
                        false
                    } else {
                        when (event.key) {
                            Key.Enter -> {
                                isFinished = true
                                onCommit(name.trim())
                                true
                            }

                            Key.Escape -> {
                                isFinished = true
                                onCancel()
                                true
                            }

                            else -> {
                                false
                            }
                        }
                    }
                },
    )
}

/** A single tree indent guide: a 16dp-wide cell with a 1px vertical line on its left. */
@Composable
private fun IndentGuide() {
    Box(
        modifier =
            Modifier
                .width(Spacing.lg.dp)
                .height(treeRowHeight()),
    ) {
        Box(
            modifier =
                Modifier
                    .align(Alignment.CenterStart)
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(LocalIntelliJColors.current.treeIndentGuide),
        )
    }
}

@Composable
private fun treeRowHeight() =
    if (LocalAppearance.current.compactMode) Dimensions.compactActionSize.dp else Dimensions.treeNodeHeight.dp
