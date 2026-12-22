package su.kidoz.jetaprog.app.ui.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.vcs.GitBranch

/**
 * Searchable tree of local and remote-tracking branches for the toolbar and status bar.
 * [onCheckoutRemote] creates a tracking branch with the local name confirmed by the user.
 * [onOverwriteBranch] runs only when the user explicitly chooses to reset an existing local branch.
 *
 * Styled to match IntelliJ IDEA's branch widget in the main toolbar.
 */
@Composable
@Suppress("LongMethod")
public fun BranchSelector(
    branchName: String,
    branches: List<GitBranch>,
    onCheckoutBranch: (String) -> Unit,
    onCheckoutRemote: (GitBranch, String) -> Unit,
    onCreateBranch: (String) -> Unit,
    onOverwriteBranch: (GitBranch) -> Unit,
    onDeleteBranch: (String) -> Unit,
    onRenameBranch: (oldName: String, newName: String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    opensUp: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var tracking by remember { mutableStateOf<GitBranch?>(null) }
    var isCreating by remember { mutableStateOf(false) }
    var renamingBranch by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<String?>(null) }

    val closeMenu = {
        expanded = false
        searchQuery = ""
        tracking = null
        isCreating = false
        renamingBranch = null
        renameValue = ""
    }
    LaunchedEffect(enabled) {
        if (!enabled) closeMenu()
    }

    var anchorHeightPx by remember { mutableStateOf(0) }
    Box(modifier = modifier.onSizeChanged { anchorHeightPx = it.height }) {
        Row(
            modifier =
                Modifier
                    .height(Dimensions.chipHeight.dp)
                    .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                    .background(LocalIntelliJColors.current.surfaceElevated)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Branch: $branchName"
                    }.clickable(enabled = enabled, role = Role.DropdownList) { expanded = !expanded }
                    .padding(horizontal = Dimensions.toolbarChipHorizontalPadding.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimensions.toolbarChipSpacing.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.AccountTree,
                contentDescription = null,
                tint = LocalIntelliJColors.current.success,
                modifier = Modifier.size(Dimensions.gitLogIconSize.dp),
            )
            Text(
                text = branchName,
                color = LocalIntelliJColors.current.textPrimary,
                style = if (opensUp) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
        }

        if (expanded) {
            Popup(
                alignment = if (opensUp) Alignment.BottomStart else Alignment.TopStart,
                offset = IntOffset(0, if (opensUp) -anchorHeightPx else anchorHeightPx),
                onDismissRequest = closeMenu,
                properties = PopupProperties(focusable = true),
            ) {
                Column(
                    modifier =
                        Modifier
                            .width(Dimensions.gitBranchPopupWidth.dp)
                            .popupChrome(Dimensions.cornerRadius.dp)
                            .padding(vertical = Spacing.xs.dp),
                ) {
                    val remote = tracking
                    when {
                        remote != null -> {
                            TrackingBranchForm(
                                remote,
                                branches,
                                onConfirm = { name ->
                                    onCheckoutRemote(remote, name)
                                    closeMenu()
                                },
                                onCancel = { tracking = null },
                            )
                        }

                        isCreating -> {
                            NewBranchForm(
                                branchName,
                                branches,
                                onCreate = { name ->
                                    onCreateBranch(name)
                                    closeMenu()
                                },
                                onOverwrite = { target ->
                                    onOverwriteBranch(target)
                                    closeMenu()
                                },
                                onCancel = { isCreating = false },
                            )
                        }

                        renamingBranch != null -> {
                            BranchNameField(
                                name = renameValue,
                                placeholder = "Rename branch",
                                onNameChange = { renameValue = it },
                                onConfirm = {
                                    if (renameValue.isNotBlank()) {
                                        onRenameBranch(renamingBranch.orEmpty(), renameValue.trim())
                                        closeMenu()
                                    }
                                },
                                onCancel = {
                                    renamingBranch = null
                                    renameValue = ""
                                },
                            )
                        }

                        else -> {
                            BranchSearchField(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                onDismiss = closeMenu,
                            )
                            HorizontalDivider(color = LocalIntelliJColors.current.border)
                            NewBranchAction(onClick = { isCreating = true })
                            HorizontalDivider(color = LocalIntelliJColors.current.border)
                            BranchTree(
                                branches,
                                searchQuery,
                                onSelect = { branch ->
                                    if (branch.isRemote) {
                                        tracking = branch
                                    } else {
                                        if (!branch.isCurrent) onCheckoutBranch(branch.name)
                                        closeMenu()
                                    }
                                },
                                onRename = { branch ->
                                    renamingBranch = branch.name
                                    renameValue = branch.name
                                },
                                onDelete = { branch ->
                                    pendingDelete = branch.name
                                    closeMenu()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { targetBranch ->
        ConfirmationDialog(
            title = "Delete branch?",
            message =
                "Delete local branch \"$targetBranch\"? " +
                    "Git refuses to delete branches that are not fully merged.",
            confirmLabel = "Delete",
            onConfirm = {
                onDeleteBranch(targetBranch)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

/** Filters [branches] by case-insensitive substring match, keeping the current branch first. */
internal fun filterBranches(
    branches: List<GitBranch>,
    query: String,
): List<GitBranch> {
    val needle = query.trim()
    val matching =
        if (needle.isEmpty()) {
            branches
        } else {
            branches.filter { it.name.contains(needle, ignoreCase = true) }
        }
    return matching.sortedWith(compareByDescending<GitBranch> { it.isCurrent }.thenBy { it.name.lowercase() })
}

@Composable
private fun BranchSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)
                .height(Dimensions.chipHeight.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(palette.inputBackground)
                .border(
                    width = Dimensions.dividerThickness.dp,
                    color = palette.inputBorder,
                    shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                ).padding(horizontal = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = "Search branches…",
                    color = palette.inputPlaceholder,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            @Suppress("DEPRECATION")
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle =
                    TextStyle(
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontFamily = JetaProgFonts.uiFont,
                    ),
                cursorBrush = SolidColor(palette.accent),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                onDismiss()
                                true
                            } else {
                                false
                            }
                        },
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Clear branch filter",
                tint = palette.textMuted,
                modifier =
                    Modifier
                        .size(Dimensions.iconSm.dp)
                        .clickable { onQueryChange("") },
            )
        }
    }
}

private data class BranchRow(
    val key: String,
    val label: String,
    val depth: Int,
    val branch: GitBranch? = null,
    val expanded: Boolean = false,
)

private fun branchRows(
    matches: List<GitBranch>,
    searching: Boolean,
    toggled: Set<String>,
): List<BranchRow> =
    buildList {
        fun folder(
            label: String,
            prefix: String,
            depth: Int,
            branches: List<GitBranch>,
        ) {
            if (branches.isEmpty()) return
            val base = if (branches.first().isRemote) "refs/remotes/" else "refs/heads/"
            val key = base + prefix
            val open = searching || key == "refs/heads/" || branches.any { it.isCurrent }
            val expanded = open != (key in toggled)
            add(BranchRow(key, label, depth, expanded = expanded))
            if (!expanded) return
            val children = branches.groupBy { it.name.substring(prefix.length).substringBefore('/') }
            for ((name, refs) in children) {
                val branch = refs.first()
                if (branch.name == prefix + name) {
                    add(BranchRow(branch.fullRef, name, depth + 1, branch))
                } else {
                    folder(name, "$prefix$name/", depth + 1, refs)
                }
            }
        }
        val (remote, local) = matches.partition { it.isRemote }
        folder("Local", "", 0, local)
        folder("Remote", "", 0, remote)
    }

@Composable
private fun BranchTree(
    branches: List<GitBranch>,
    query: String,
    onSelect: (GitBranch) -> Unit,
    onRename: (GitBranch) -> Unit,
    onDelete: (GitBranch) -> Unit,
) {
    val matches = remember(branches, query) { filterBranches(branches, query) }
    val searching = query.isNotBlank()
    val normal = remember { mutableStateOf(emptySet<String>()) }
    val search = remember(query) { mutableStateOf(emptySet<String>()) }
    var toggled by if (searching) search else normal
    val rows = remember(matches, searching, toggled) { branchRows(matches, searching, toggled) }
    if (rows.isEmpty()) {
        Text(
            text = "No matching branches",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        )
        return
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = Dimensions.gitBranchPopupMaxHeight.dp)) {
        items(rows, key = { it.key }) { row ->
            val branch = row.branch
            if (branch == null) {
                BranchFolder(row) {
                    toggled = if (row.key in toggled) toggled - row.key else toggled + row.key
                }
            } else {
                BranchMenuItem(
                    branch,
                    row.depth,
                    onClick = { onSelect(branch) },
                    onRename = { onRename(branch) },
                    onDelete = { onDelete(branch) },
                )
            }
        }
    }
}

@Composable
private fun BranchFolder(
    row: BranchRow,
    onClick: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    PopupListRow(
        selected = false,
        onClick = onClick,
        modifier = Modifier.semantics { stateDescription = if (row.expanded) "Expanded" else "Collapsed" },
    ) {
        Spacer(Modifier.width(Spacing.lg.dp * row.depth.coerceAtMost(MAX_INDENT)))
        Icon(
            if (row.expanded) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight,
            null,
            tint = palette.textSecondary,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        Spacer(Modifier.width(Spacing.xs.dp))
        if (row.depth > 0) {
            Icon(Icons.Filled.Folder, null, tint = palette.iconFolder, modifier = Modifier.size(Dimensions.iconMd.dp))
            Spacer(Modifier.width(Spacing.sm.dp))
        }
        Text(
            row.label,
            color = palette.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (row.depth == 0) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val MAX_INDENT = 6

@Composable
private fun BranchMenuItem(
    branch: GitBranch,
    depth: Int,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    PopupListRow(
        selected = branch.isCurrent,
        onClick = onClick,
        modifier = Modifier.hoverable(interactionSource).semantics { contentDescription = branch.name },
    ) {
        val indent = Spacing.lg.dp * depth.coerceAtMost(MAX_INDENT)
        Spacer(Modifier.width(indent + Dimensions.iconMd.dp + Spacing.xs.dp))
        Icon(
            imageVector = if (branch.isCurrent) Icons.Filled.Check else Icons.Filled.AccountTree,
            contentDescription = null,
            tint = if (branch.isCurrent) palette.success else palette.textSecondary,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        Spacer(Modifier.width(Spacing.sm.dp))
        Box(Modifier.weight(1f)) {
            ToolWindowTooltip(branch.name) {
                Text(
                    text = branch.name.substringAfterLast('/'),
                    color = palette.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = if (branch.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!branch.isRemote && (isHovered || branch.isCurrent)) {
            IconButton(onClick = onRename, modifier = Modifier.size(Dimensions.gitBranchActionSize.dp)) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = "Rename branch ${branch.name}",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(Dimensions.gitBranchActionIconSize.dp),
                )
            }
        }
        if (!branch.isRemote && isHovered && !branch.isCurrent) {
            IconButton(onClick = onDelete, modifier = Modifier.size(Dimensions.gitBranchActionSize.dp)) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete branch ${branch.name}",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(Dimensions.gitBranchActionIconSize.dp),
                )
            }
        }
    }
}

@Composable
private fun NewBranchForm(
    currentBranch: String,
    branches: List<GitBranch>,
    onCreate: (String) -> Unit,
    onOverwrite: (GitBranch) -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val local = name.trim()
    val existing = branches.firstOrNull { !it.isRemote && it.name == local }
    val current = local == currentBranch || existing?.isCurrent == true
    val canCreate = local.isNotEmpty() && !current && existing == null
    val create = { if (canCreate) onCreate(local) }
    val palette = LocalIntelliJColors.current
    Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        BranchNameField(name, "New branch name", { name = it }, create, onCancel)
        if (current) {
            Text(
                "This branch is already checked out.",
                color = palette.error,
                style = MaterialTheme.typography.bodySmall,
            )
        } else if (existing != null) {
            Text(
                "This local branch already exists. Overwriting resets it to the current commit and checks it out. " +
                    "Commits unique to the branch may be lost.",
                color = palette.warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
            IntelliJButton("Cancel", onCancel)
            if (existing != null && !current) {
                IntelliJButton("Overwrite", { onOverwrite(existing) }, style = ButtonStyle.DANGER)
            } else {
                IntelliJButton("Create", create, enabled = canCreate)
            }
        }
    }
}

@Composable
private fun TrackingBranchForm(
    remote: GitBranch,
    branches: List<GitBranch>,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember(remote.name) { mutableStateOf(remote.name.substringAfter('/')) }
    val local = name.trim()
    val exists = branches.any { !it.isRemote && it.name == local }
    val valid = local.isNotEmpty() && !exists
    val palette = LocalIntelliJColors.current
    Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text("Track ${remote.name}", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
        BranchNameField(name, "Local branch name", { name = it }, { if (valid) onConfirm(local) }, onCancel)
        if (exists) {
            Text("Local branch already exists. Choose another name.", color = palette.error, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
            IntelliJButton("Cancel", onCancel)
            IntelliJButton("Check out", { onConfirm(local) }, enabled = valid)
        }
    }
}

@Composable
private fun NewBranchAction(onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    if (isHovered) LocalIntelliJColors.current.buttonBackgroundHover else Color.Transparent,
                ).hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = Dimensions.gitBranchMenuItemVerticalPadding.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = null,
            tint = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        Spacer(modifier = Modifier.width(Spacing.sm.dp))
        Text(
            text = "New Branch...",
            color = LocalIntelliJColors.current.textLink,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun BranchNameField(
    name: String,
    placeholder: String,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        placeholder = { Text(placeholder) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onConfirm() }),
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
        textStyle = MaterialTheme.typography.bodySmall.copy(color = LocalIntelliJColors.current.textPrimary),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onCancel()
                        true
                    } else {
                        false
                    }
                },
    )
}
