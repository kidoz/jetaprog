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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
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
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.ProjectTreeActions
import su.kidoz.jetaprog.app.project.FileActionResult
import su.kidoz.jetaprog.app.project.ProjectFileActions
import su.kidoz.jetaprog.app.project.projectGitignoreMatcher
import su.kidoz.jetaprog.app.ui.agent.projectFileDrag
import su.kidoz.jetaprog.app.ui.components.FileIcon
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.opensContextMenu
import su.kidoz.jetaprog.app.ui.dialogs.LocalModalFocus
import su.kidoz.jetaprog.app.ui.dialogs.projectfile.DeleteTarget
import su.kidoz.jetaprog.app.ui.dialogs.projectfile.ProjectFileDeleteDialog
import su.kidoz.jetaprog.app.ui.dialogs.projectfile.ProjectFileNameDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.vcs.GitChangeType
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
 * @param onInitializeRepository Opens repository setup for a directory in the project tree.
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
    revealRequest: Int = 0,
    onRevealHandled: () -> Unit = {},
    onInitializeRepository: ((String) -> Unit)? = null,
    dialogHost: ProjectFileDialogHost? = null,
) {
    val ownedExpandedDirs = remember(projectPath) { mutableStateMapOf<String, Boolean>() }
    val expandedDirs = expandedDirs ?: ownedExpandedDirs
    val tree = rememberLazyListState()
    val horizontal = rememberScrollState()
    val viewport = with(LocalDensity.current) { horizontal.viewportSize.toDp() }
    val root = remember(projectPath) { File(projectPath).absoluteFile.normalize() }
    val activeFile =
        remember(root, activePath) {
            activePath?.let { File(it).absoluteFile.normalize() }?.takeIf { it.startsWith(root) && it != root }
        }
    val project = remember(root, expandedDirs) { ProjectTree(root, expandedDirs) }
    var filter by remember(root) { mutableStateOf<String?>(null) }
    val filterFocus = remember { FocusRequester() }
    val entries = project.rows
    val rows = remember(entries, filter) { entries.filterProjectEntries(filter.orEmpty()) }
    var focusPath by remember(root) { mutableStateOf<String?>(null) }
    var lastFocus by remember(root) { mutableStateOf<String?>(null) }
    var revealPath by remember(root, activeFile) { mutableStateOf<String?>(null) }
    var pendingAction by remember(root) { mutableStateOf<ProjectFileAction?>(null) }
    var renamingPath by remember(root) { mutableStateOf<String?>(null) }
    // Until the user selects rows, follow the active editor.
    var selection by remember(root) { mutableStateOf<ProjectTreeSelection?>(null) }
    val activeRow =
        remember(rows, activeFile) {
            activeFile?.absolutePath?.takeIf { path -> rows.any { it.path == path } }
        }
    val selected = selection ?: ProjectTreeSelection(activeRow)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val keymap = LocalKeymapManager.current ?: remember { KeymapManager() }
    val bindings by keymap.bindings.collectAsState()

    LaunchedEffect(activeFile) {
        if (activeFile?.absolutePath !in selected.paths) selection = null
    }
    LaunchedEffect(rows) {
        selection = selection?.retainVisible(rows)
    }

    // Ignore rules are cached per matcher, so a new instance is how the tree
    // picks up an edited .gitignore. Bumping the epoch replaces it.
    var gitignoreEpoch by remember(projectPath) { mutableStateOf(0) }
    val gitignore =
        remember(projectPath, gitignoreEpoch, gitignoreVersion) {
            projectGitignoreMatcher(projectPath)
        }
    val invalidateGitignore: () -> Unit = { gitignoreEpoch++ }

    project.Observe(fileSystem, invalidateGitignore)

    fun revealActiveFile() {
        val file = activeFile ?: return
        generateSequence(file.parentFile) { it.parentFile }
            .takeWhile { it != root }
            .forEach { expandedDirs[it.absolutePath] = true }
        project.rootExpanded = true
        filter = null
        selection = null
        revealPath = file.absolutePath
    }

    LaunchedEffect(revealRequest) {
        if (revealRequest == 0) return@LaunchedEffect
        if (activeFile != null) {
            revealActiveFile()
        } else {
            onMessage("The active file is outside this project.")
        }
        onRevealHandled()
    }

    // Expansion may take several asynchronous listings before the target exists.
    LaunchedEffect(revealPath, rows, project.loading) {
        val path = revealPath ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.path == path }
        if (index >= 0) {
            horizontal.scrollTo(0)
            tree.scrollToItem(index)
            focusPath = path
            revealPath = null
        } else if (!project.loading) {
            onMessage("The active file is missing or excluded from the Project tree.")
            revealPath = null
        }
    }

    LaunchedEffect(focusPath, rows) {
        val path = focusPath ?: return@LaunchedEffect
        val layout = tree.layoutInfo
        if (layout.visibleItemsInfo.any { it.key == path }) return@LaunchedEffect
        val index = rows.indexOfFirst { it.path == path }
        if (index < 0) {
            focusPath = null
        } else {
            // Moving down one row should keep the preceding lines in view.
            val last = layout.visibleItemsInfo.lastOrNull()
            val offset =
                if (last != null && index == last.index + 1) {
                    (last.size - layout.viewportEndOffset).coerceAtMost(0)
                } else {
                    0
                }
            tree.scrollToItem(index, offset)
        }
    }

    val closeFilter: () -> Unit = {
        filter = null
        focusPath = lastFocus?.takeIf { path -> entries.any { it.path == path } }
            ?: activeFile?.absolutePath?.takeIf { path -> entries.any { it.path == path } }
            ?: root.absolutePath
    }

    val runAction: (suspend () -> FileActionResult) -> Unit = { operation ->
        scope.launch {
            when (val result = operation()) {
                is FileActionResult.Success -> {
                    // The watcher refreshes too, but this keeps the tree instant.
                    File(result.path).parentFile?.absolutePath?.let(project::reload)
                }

                is FileActionResult.Failure -> {
                    onMessage(result.reason)
                }
            }
        }
    }

    fun copyFiles(file: File) {
        val files =
            if (file.absolutePath in selected.paths) {
                rows.selectedRoots(selected.paths).map { it.file }
            } else {
                listOf(file)
            }
        scope.launch { clipboard.copyProjectFiles(files, onMessage) }
    }

    fun pasteFiles(directory: File) {
        val actions = fileActions ?: return
        scope.launch {
            val files = clipboard.projectFiles(onMessage)
            val failures = mutableListOf<String>()
            for (file in files) {
                when (val result = actions.paste(root, directory, file)) {
                    is FileActionResult.Success -> Unit
                    is FileActionResult.Failure -> failures.add(result.reason)
                }
            }
            if (files.size > failures.size) {
                if (directory == root) project.rootExpanded = true else expandedDirs[directory.absolutePath] = true
                project.reload(directory.absolutePath)
                invalidateGitignore()
            }
            if (failures.isNotEmpty()) onMessage(failures.joinToString("\n"))
        }
    }

    val menuItemsFor: (File) -> List<ProjectTreeMenuItem> = { file ->
        val deleteSelection =
            if (file.absolutePath in selected.paths && selected.paths.size > 1) {
                ProjectFileAction.Delete(rows.selectedRoots(selected.paths))
            } else {
                null
            }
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
            isRoot = file == root,
            deleteSelection = deleteSelection,
            trashName = fileActions?.trashName,
            isIgnored = isIgnored,
            gitStatus = gitStatus,
            hasChangedChild = hasChangedChild,
            enabled = fileActions != null,
            clipboardItems =
                buildList {
                    if (file != root) {
                        add(
                            ProjectTreeMenuItem(
                                "Copy",
                                { copyFiles(file) },
                                startsGroup = true,
                                shortcut = bindings.label(ProjectTreeActions.COPY),
                            ),
                        )
                    }
                    if (deleteSelection == null) {
                        val directory = if (file.isDirectory) file else file.parentFile
                        add(
                            ProjectTreeMenuItem(
                                "Paste",
                                { pasteFiles(directory) },
                                startsGroup = file == root,
                                shortcut = bindings.label(ProjectTreeActions.PASTE),
                            ),
                        )
                    }
                },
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
            onInitializeRepository = onInitializeRepository,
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
                icon = Icons.Default.Search,
                contentDescription = "Filter project tree",
                tint =
                    if (filter !=
                        null
                    ) {
                        LocalIntelliJColors.current.accent
                    } else {
                        LocalIntelliJColors.current.iconDefault
                    },
                onClick = { if (filter == null) filter = "" else closeFilter() },
            )
            ToolWindowButton(
                icon = Icons.Default.MyLocation,
                contentDescription = "Reveal active file",
                enabled = activeFile != null,
                onClick = { revealActiveFile() },
            )
            ToolWindowButton(
                icon = Icons.Default.Refresh,
                onClick = {
                    project.refreshAll()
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

        filter?.let { query ->
            ProjectTreeFilter(
                focus = filterFocus,
                query = query,
                onChange = {
                    filter = it
                    tree.requestScrollToItem(0)
                },
                onClose = closeFilter,
                onNavigate = {
                    val text = query.trim()
                    focusPath = rows.firstOrNull { it.file.name.contains(text, ignoreCase = true) }?.path
                    selection = ProjectTreeSelection(focusPath)
                },
            )
            if (rows.isEmpty() && !project.loading) {
                Text(
                    "No matches in expanded folders",
                    color = LocalIntelliJColors.current.textSecondary,
                    modifier = Modifier.padding(Spacing.md.dp),
                )
            }
        }

        LazyColumn(
            state = tree,
            modifier =
                Modifier
                    .fillMaxSize()
                    .horizontalScroll(horizontal)
                    .padding(vertical = Spacing.xs.dp),
        ) {
            itemsIndexed(rows, key = { _, entry -> entry.path }) { index, entry ->
                val path = entry.path
                val isRoot = entry.depth == 0
                val ignored = remember(entry, gitignore) { !isRoot && gitignore.isIgnored(path, entry.directory) }
                val relativePath = remember(entry, root) { entry.file.relativeTo(root).invariantSeparatorsPath }
                val expanded = project.isExpanded(entry)
                ProjectTreeNode(
                    file = entry.file,
                    isDirectory = entry.directory,
                    viewport = viewport,
                    displayName = entry.file.name,
                    isRoot = isRoot,
                    isExpanded = expanded,
                    indent = entry.depth,
                    isSelected = path in selected.paths,
                    isIgnored = ignored,
                    gitStatus = if (entry.directory) null else gitStatuses[relativePath],
                    onClick = { toggle, extend ->
                        if (toggle || extend) {
                            selection = selected.select(rows, entry, toggle, extend, filter.orEmpty())
                        } else {
                            selection =
                                if (entry.directory && !expanded && activeFile?.startsWith(entry.file) == true) {
                                    null
                                } else {
                                    ProjectTreeSelection(path)
                                }
                            if (entry.directory) project.toggle(entry) else onFileOpen(path)
                        }
                    },
                    onContext = { if (path !in selected.paths) selection = ProjectTreeSelection(path) },
                    onToggleExpand = { project.toggle(entry) },
                    requestFocus = focusPath == path,
                    onFocused = {
                        lastFocus = path
                        if (focusPath == path) focusPath = null
                    },
                    onNavigate = { event ->
                        val action = keymap.findAction(event)
                        when {
                            action == ProjectTreeActions.COPY && !isRoot && fileActions != null -> {
                                copyFiles(entry.file)
                                true
                            }

                            action == ProjectTreeActions.PASTE && fileActions != null -> {
                                pasteFiles(if (entry.directory) entry.file else entry.file.parentFile)
                                true
                            }

                            event.opensTreeFilter() -> {
                                if (filter == null) filter = "" else filterFocus.requestFocus()
                                true
                            }

                            event.key == Key.Escape && filter != null -> {
                                closeFilter()
                                true
                            }

                            event.key == Key.Escape && selection != null -> {
                                selection = null
                                true
                            }

                            event.key == Key.A && (event.isCtrlPressed || event.isMetaPressed) -> {
                                val paths = rows.selectablePaths(filter.orEmpty())
                                selection = ProjectTreeSelection(paths, path)
                                true
                            }

                            event.key == Key.Delete || (event.key == Key.Backspace && event.isMetaPressed) -> {
                                if (fileActions != null) {
                                    val paths = selection?.paths ?: setOf(path)
                                    val targets = rows.selectedRoots(paths)
                                    if (targets.isNotEmpty()) {
                                        if (selection == null) selection = ProjectTreeSelection(path)
                                        val trash = fileActions.trashName.takeUnless { event.isShiftPressed }
                                        pendingAction = ProjectFileAction.Delete(targets, trash)
                                    }
                                }
                                true
                            }

                            else -> {
                                val target = rows.navigationTarget(index, event.key)
                                if (target != null) {
                                    focusPath = target.path
                                    val start = selection ?: ProjectTreeSelection(path)
                                    selection =
                                        start.select(
                                            rows,
                                            target,
                                            toggle = false,
                                            extend = event.isShiftPressed,
                                            filter = filter.orEmpty(),
                                        )
                                }
                                target != null
                            }
                        }
                    },
                    menuItems = menuItemsFor,
                    isRenaming = path == renamingPath,
                    onRenameCommit = { name -> commitRename(path, name) },
                    onRenameCancel = { renamingPath = null },
                )
            }
        }
    }

    if (pendingAction == null) return
    ProjectDialog(dialogHost) {
        ProjectFileActionDialogs(
            action = pendingAction,
            root = root,
            onDismiss = {
                pendingAction = null
                focusPath = lastFocus
            },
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
            onDelete = { deletion ->
                pendingAction = null
                focusPath = lastFocus
                fileActions?.let { actions ->
                    scope.launch {
                        val failures = mutableListOf<String>()
                        val removed = mutableSetOf<File>()
                        for (entry in deletion.targets) {
                            val result =
                                if (deletion.trashName != null) {
                                    actions.trash(entry.path)
                                } else {
                                    actions.delete(entry.path)
                                }
                            when (result) {
                                is FileActionResult.Success -> {
                                    removed.add(entry.file)
                                    onPathRemoved(result.path)
                                }

                                is FileActionResult.Failure -> {
                                    failures.add(result.reason)
                                }
                            }
                        }
                        removed.mapNotNull { it.parent }.distinct().forEach(project::reload)
                        lastFocus?.let { path ->
                            removed.firstOrNull { File(path).startsWith(it) }?.let { focusPath = it.parent }
                        }
                        if (failures.isNotEmpty()) onMessage(failures.joinToString("\n"))
                    }
                }
            },
        )
    }
}

/** Mount the tree's modal above the entire workspace, outside the sidebar layout. */
public class ProjectFileDialogHost {
    internal var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    internal val isOpen: Boolean get() = content != null

    @Composable
    public fun Render() {
        content?.invoke()
    }
}

@Composable
private fun ProjectDialog(
    host: ProjectFileDialogHost?,
    content: @Composable () -> Unit,
) {
    if (host == null) {
        content()
    } else {
        val current by rememberUpdatedState(content)
        DisposableEffect(host) {
            host.content = { current() }
            onDispose { host.content = null }
        }
    }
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
    deleteSelection: ProjectFileAction.Delete? = null,
    trashName: String? = null,
    onInitializeRepository: ((String) -> Unit)? = null,
    clipboardItems: List<ProjectTreeMenuItem> = emptyList(),
): List<ProjectTreeMenuItem> {
    if (!enabled) return emptyList()
    val path = file.absolutePath
    val targets = deleteSelection?.targets ?: listOf(ProjectEntry(file, file.isDirectory, depth = 1))
    val count = targets.size
    val delete =
        buildList {
            if (trashName != null) {
                add(
                    ProjectTreeMenuItem(
                        label = "Move to $trashName…",
                        onClick = { onAction(ProjectFileAction.Delete(targets, trashName)) },
                    ),
                )
            }
            val label = if (count > 1) "Delete $count items" else "Delete"
            add(
                ProjectTreeMenuItem(
                    label = if (trashName == null) "$label…" else "$label permanently…",
                    onClick = { onAction(ProjectFileAction.Delete(targets)) },
                    isDestructive = true,
                ),
            )
        }
    if (!isRoot && deleteSelection != null) return clipboardItems + delete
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
            if (onInitializeRepository != null) {
                add(
                    ProjectTreeMenuItem(
                        label = "Initialize Repository…",
                        onClick = { onInitializeRepository(path) },
                        startsGroup = true,
                    ),
                )
            }
        }
        addAll(clipboardItems)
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
            addAll(delete)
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
        val targets: List<ProjectEntry>,
        val trashName: String? = null,
    ) : ProjectFileAction
}

@Composable
private fun ProjectFileActionDialogs(
    action: ProjectFileAction?,
    root: File,
    onDismiss: () -> Unit,
    onCreateFile: (String, String) -> Unit,
    onCreateFolder: (String, String) -> Unit,
    onDelete: (ProjectFileAction.Delete) -> Unit,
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
                targets =
                    remember(action, root) {
                        action.targets.map {
                            DeleteTarget(it.file.relativeTo(root).invariantSeparatorsPath, it.directory)
                        }
                    },
                trashName = action.trashName,
                onConfirm = { onDelete(action) },
                onDismiss = onDismiss,
            )
        }
    }
}

internal fun KeyEvent.opensTreeFilter(): Boolean {
    if (isAltPressed || isShiftPressed) return false
    val shortcut = isMetaPressed || isCtrlPressed
    return if (shortcut) key == Key.F else key == Key.Slash
}

private fun List<ProjectEntry>.navigationTarget(
    index: Int,
    key: Key,
): ProjectEntry? =
    when (key) {
        Key.DirectionUp -> getOrNull(index - 1)
        Key.DirectionDown -> getOrNull(index + 1)
        Key.MoveHome -> firstOrNull()
        Key.MoveEnd -> lastOrNull()
        Key.DirectionLeft -> subList(0, index).lastOrNull { it.depth < this[index].depth }
        Key.DirectionRight -> getOrNull(index + 1)?.takeIf { it.depth > this[index].depth }
        else -> null
    }

@Composable
internal fun ProjectTreeFilter(
    focus: FocusRequester,
    query: String,
    onChange: (String) -> Unit,
    onClose: () -> Unit,
    onNavigate: () -> Unit,
    placeholder: String = "Filter expanded folders",
) {
    LaunchedEffect(focus) { focus.requestFocus() }
    IntelliJTextField(
        value = query,
        onValueChange = onChange,
        placeholder = placeholder,
        modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        inputModifier =
            Modifier
                .focusRequester(focus)
                .semantics { contentDescription = "Filter by name" }
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (it.key) {
                        Key.Escape -> onClose()
                        Key.DirectionDown, Key.Enter -> onNavigate()
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
        trailingContent = {
            ToolWindowButton(icon = Icons.Default.Close, contentDescription = "Close tree filter", onClick = onClose)
        },
    )
}

@Composable
@Suppress("LongParameterList")
private fun ProjectTreeNode(
    file: File,
    viewport: Dp,
    isDirectory: Boolean,
    requestFocus: Boolean,
    onFocused: () -> Unit,
    onNavigate: (KeyEvent) -> Boolean,
    displayName: String,
    isRoot: Boolean,
    isExpanded: Boolean,
    indent: Int,
    isSelected: Boolean,
    isIgnored: Boolean,
    gitStatus: GitChangeType?,
    onClick: (toggle: Boolean, extend: Boolean) -> Unit,
    onContext: () -> Unit,
    onToggleExpand: () -> Unit,
    menuItems: (File) -> List<ProjectTreeMenuItem>,
    isRenaming: Boolean,
    onRenameCommit: (String) -> Unit,
    onRenameCancel: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val focus = remember { FocusRequester() }
    val selectForMenu by rememberUpdatedState(onContext)
    var clickModifiers by remember { mutableStateOf(PointerKeyboardModifiers()) }
    var menuOffset by remember(file) { mutableStateOf<IntOffset?>(null) }
    val rowHeight = treeRowHeight()
    val anchor = with(LocalDensity.current) { IntOffset(Spacing.lg.dp.roundToPx(), rowHeight.roundToPx()) }

    val backgroundColor =
        when {
            isSelected -> LocalIntelliJColors.current.treeSelectionBackground
            isHovered -> LocalIntelliJColors.current.treeHoverBackground
            else -> Color.Transparent
        }

    if (requestFocus) {
        val modalFocus = LocalModalFocus.current
        LaunchedEffect(Unit) {
            // The window restores its focus group first, then the tree can restore the exact row.
            snapshotFlow { modalFocus?.returnTo }.first { it == null }
            if (focus.requestFocus()) onFocused()
        }
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .widthIn(min = viewport)
                    .focusRequester(focus)
                    .onFocusChanged { if (it.isFocused) onFocused() }
                    .heightIn(min = treeRowHeight())
                    .background(backgroundColor)
                    .hoverable(interactionSource)
                    .focusOutline()
                    .semantics {
                        selected = isSelected
                        if (isDirectory) {
                            stateDescription = if (isExpanded) "Expanded" else "Collapsed"
                        } else {
                            fileStatusDescription(gitStatus, isIgnored)?.let { stateDescription = it }
                        }
                    }.onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || isRenaming) return@onPreviewKeyEvent false
                        if (it.opensContextMenu()) {
                            selectForMenu()
                            menuOffset = anchor
                            return@onPreviewKeyEvent true
                        }
                        val toggleKey = if (isExpanded) Key.DirectionLeft else Key.DirectionRight
                        when {
                            isDirectory && it.key == toggleKey -> {
                                onToggleExpand()
                                true
                            }

                            else -> {
                                onNavigate(it)
                            }
                        }
                    }.pointerInput(file) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type != PointerEventType.Press) continue
                                if (event.buttons.isSecondaryPressed) {
                                    focus.requestFocus()
                                    selectForMenu()
                                    val position = event.changes.first().position
                                    menuOffset = IntOffset(position.x.toInt(), position.y.toInt())
                                } else {
                                    clickModifiers = event.keyboardModifiers
                                }
                            }
                        }
                    }.clickable {
                        focus.requestFocus()
                        val modifiers = clickModifiers
                        clickModifiers = PointerKeyboardModifiers()
                        onClick(modifiers.isCtrlPressed || modifiers.isMetaPressed, modifiers.isShiftPressed)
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
                    modifier = Modifier.projectFileDrag(file).size(Dimensions.iconLg.dp).padding(end = Spacing.xs.dp),
                )
            } else {
                FileIcon(
                    fileName = file.name,
                    isIgnored = isIgnored,
                    modifier = Modifier.projectFileDrag(file).padding(end = Spacing.xs.dp),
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
                            isSelected -> LocalIntelliJColors.current.textPrimary
                            isIgnored -> LocalIntelliJColors.current.treeForegroundIgnored
                            gitStatus != null -> gitStatus.statusColor()
                            isRoot -> LocalIntelliJColors.current.textPrimary
                            else -> LocalIntelliJColors.current.treeForeground
                        },
                    fontSize = 13.sp,
                    fontWeight = if (isRoot) FontWeight.SemiBold else FontWeight.Normal,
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
    // Compose reports the initial unfocused state before the focus request runs.
    var cancelOnFocusLoss by remember(initialName) { mutableStateOf(false) }

    LaunchedEffect(initialName) {
        focusRequester.requestFocus()
    }

    @Suppress("DEPRECATION")
    BasicTextField(
        value = name,
        onValueChange = { name = it },
        singleLine = true,
        textStyle =
            MaterialTheme.typography.bodyLarge.copy(color = LocalIntelliJColors.current.textPrimary),
        cursorBrush = SolidColor(LocalIntelliJColors.current.accent),
        modifier =
            Modifier
                .widthIn(min = 120.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(LocalIntelliJColors.current.inputBackground)
                .padding(horizontal = Spacing.xs.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    if (focusState.isFocused) {
                        cancelOnFocusLoss = true
                    } else if (cancelOnFocusLoss) {
                        cancelOnFocusLoss = false
                        onCancel()
                    }
                }.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) {
                        false
                    } else {
                        when (event.key) {
                            Key.Enter -> {
                                cancelOnFocusLoss = false
                                onCommit(name.trim())
                                true
                            }

                            Key.Escape -> {
                                cancelOnFocusLoss = false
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
