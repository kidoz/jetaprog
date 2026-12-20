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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.coerceInDp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.vcs.VcsRevision
import su.kidoz.jetaprog.vcs.VcsRevisionDetails
import su.kidoz.jetaprog.vcs.VcsRevisionFile

@Composable
internal fun GitLogTable(
    state: VcsState,
    viewModel: VcsReviewModel,
    expanded: Boolean,
    expandedHeight: Dp?,
    onHeightChange: (Dp) -> Unit,
    onToggleExpanded: () -> Unit,
    prepare: suspend () -> Boolean,
    onCopyHash: ((String) -> Unit)? = null,
) {
    var searchQuery by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    var resultLimit by remember(searchQuery, regex, state.historyBranch) { mutableStateOf(RESULT_PAGE) }
    val matches = revisionMatches(state, viewModel, searchQuery, regex, resultLimit)
    val loadMore: (() -> Unit)? =
        when {
            !matches.more || matches.searching || matches.error != null -> null
            searchQuery.isBlank() -> viewModel::loadMoreHistory
            else -> ({ resultLimit = matches.items.size + RESULT_PAGE })
        }
    val selectedCommit = state.selectedCommit
    val minHeight = Dimensions.gitLogMinHeight.dp
    val maxHeight = Dimensions.gitLogMaxHeight.dp

    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    when {
                        !expanded -> Modifier.height(Dimensions.gitLogCollapsedHeight.dp)
                        expandedHeight == null -> Modifier.fillMaxHeight()
                        else -> Modifier.height(expandedHeight)
                    },
                ).background(LocalIntelliJColors.current.background),
    ) {
        val branchWidth = Dimensions.gitLogSearchWidth.dp + Spacing.xxl.dp
        val inspectorWidth = Dimensions.gitLogInspectorWidth.dp
        val compact = maxWidth < branchWidth + Dimensions.gitLogShowAuthorBreakpoint.dp
        val showInspector = selectedCommit != null && matches.items.any { it.hash == selectedCommit.hash }
        val tableWidth = if (showInspector) maxWidth - inspectorWidth else maxWidth
        val canFitBranches = tableWidth >= branchWidth + Dimensions.gitLogShowAuthorBreakpoint.dp
        var showBranches by remember(canFitBranches, state.branches.isEmpty()) {
            mutableStateOf(canFitBranches && state.branches.isNotEmpty())
        }
        val branchesOnly = showBranches && !canFitBranches
        val inspectorOnly = showInspector && tableWidth < Dimensions.toolWindowMinWidth.dp
        val remoteNames = remember(state.remoteBranches) { state.remoteBranches.mapTo(hashSetOf()) { it.name } }
        Column(Modifier.fillMaxSize()) {
            if (expanded && expandedHeight != null) {
                HorizontalDragHandle(
                    onDelta = { delta ->
                        onHeightChange((expandedHeight - delta).coerceInDp(minHeight, maxHeight))
                    },
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(Dimensions.splitterThickness.dp)
                            .background(LocalIntelliJColors.current.divider),
                )
            }
            LogHeaderStrip(
                branch = state.historyBranch?.name,
                hasMore = matches.more,
                totalCount = matches.scanned,
                visibleCount = matches.items.size,
                compact = compact,
                showBranches = showBranches,
                onToggleBranches = { showBranches = !showBranches },
                regex = regex,
                onToggleRegex = { regex = !regex },
                expanded = expanded,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onToggleExpanded = onToggleExpanded,
            )
            if (expanded) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (showBranches) {
                        GitHistoryBranches(
                            state,
                            viewModel,
                            prepare,
                            if (branchesOnly) Modifier.fillMaxSize() else Modifier.width(branchWidth).fillMaxHeight(),
                        )
                        if (!branchesOnly) LogDivider()
                    }
                    if (!branchesOnly) {
                        if (!inspectorOnly) {
                            GitLogRows(
                                commits = matches.items,
                                remoteNames = remoteNames,
                                emptyMessage = "No matching commits",
                                status = if (matches.searching) "Searching…" else matches.error,
                                selectedCommit = selectedCommit,
                                onSelectCommit = viewModel::selectCommit,
                                onLoadMore = loadMore,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                        if (selectedCommit != null && showInspector) {
                            if (!inspectorOnly) LogDivider()
                            CommitInspectorPane(
                                commit = selectedCommit,
                                details = state.commitDetails?.takeIf { it.hash == selectedCommit.hash },
                                isLoading = state.isCommitDetailsLoading,
                                selectedFile = state.selectedCommitFile,
                                onSelectFile = { file -> viewModel.selectCommitFile(selectedCommit, file) },
                                onClose = { viewModel.selectCommit(null) },
                                onCopyHash = onCopyHash,
                                modifier =
                                    if (inspectorOnly) {
                                        Modifier.fillMaxSize()
                                    } else {
                                        Modifier.width(inspectorWidth).fillMaxHeight()
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogDivider() {
    Box(Modifier.fillMaxHeight().width(Dimensions.splitterThickness.dp).background(LocalIntelliJColors.current.divider))
}

@Composable
private fun LogHeaderStrip(
    branch: String?,
    hasMore: Boolean,
    compact: Boolean,
    showBranches: Boolean,
    onToggleBranches: () -> Unit,
    regex: Boolean,
    onToggleRegex: () -> Unit,
    totalCount: Int,
    visibleCount: Int,
    expanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleExpanded: () -> Unit,
) {
    val total = if (hasMore) "$totalCount+" else totalCount.toString()
    val countLabel =
        when {
            searchQuery.isNotBlank() -> "$visibleCount / $total ${if (totalCount == 1) "commit" else "commits"}"
            totalCount == 1 -> "1 commit"
            else -> "$total commits"
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.gitLogTabStripHeight.dp)
                .background(LocalIntelliJColors.current.surface)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        if (expanded) {
            Icon(
                Icons.Filled.AccountTree,
                if (showBranches) "Hide branches" else "Show branches",
                tint = if (showBranches) LocalIntelliJColors.current.accent else LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(Dimensions.iconLg.dp).clickable(onClick = onToggleBranches),
            )
        } else {
            LogTab(icon = Icons.Filled.AccountTree, label = "Log", selected = true)
        }
        if (branch != null && expanded && (!compact || !showBranches)) {
            Text(
                text = branch,
                color = LocalIntelliJColors.current.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                modifier = Modifier.widthIn(max = Dimensions.gitLogAuthorColumnWidth.dp),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact || !expanded) {
            Text(
                text = countLabel,
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        if (expanded) {
            LogSearchField(searchQuery, onSearchQueryChange, "Message, author, ref or hash", Modifier.weight(1f))
            SearchOptionToggle(".*", "Commit regular expression", regex, onToggleRegex)
        } else {
            Spacer(Modifier.weight(1f))
        }
        Icon(
            imageVector = if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
            contentDescription = if (expanded) "Collapse log" else "Expand log",
            tint = LocalIntelliJColors.current.textSecondary,
            modifier =
                Modifier
                    .size(Dimensions.iconMd.dp)
                    .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                    .clickable(onClick = onToggleExpanded),
        )
    }
}

@Composable
internal fun LogSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier,
) {
    val palette = LocalIntelliJColors.current
    Row(
        modifier =
            modifier
                .height(Dimensions.gitDiffHunkHeight.dp)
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
            modifier = Modifier.size(Dimensions.iconXs.dp),
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    color = palette.inputPlaceholder,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle =
                    TextStyle(
                        color = palette.textPrimary,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.codeFont,
                    ),
                cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Clear $placeholder",
                tint = palette.textMuted,
                modifier =
                    Modifier
                        .size(Dimensions.iconXs.dp)
                        .clickable { onQueryChange("") },
            )
        }
    }
}

@Composable
private fun GitLogRows(
    remoteNames: Set<String>,
    commits: List<VcsRevision>,
    emptyMessage: String,
    status: String?,
    onLoadMore: (() -> Unit)?,
    selectedCommit: VcsRevision?,
    onSelectCommit: (VcsRevision?) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val graph = remember(commits) { gitGraph(commits) }
        val lanes = remember(graph) { graph.maxOfOrNull { maxOf(it.node + 1, it.incoming.size) } ?: 1 }
        val showAuthor = maxWidth >= Dimensions.gitLogShowDateBreakpoint.dp
        val inlineRefs =
            when {
                maxWidth < Dimensions.toolWindowMinWidth.dp + Dimensions.gitLogDateColumnWidth.dp -> 0
                maxWidth < Dimensions.gitLogShowDateBreakpoint.dp -> 1
                else -> MAX_INLINE_REFS
            }
        val showDate = maxWidth >= (Dimensions.gitLogShowDateBreakpoint + Dimensions.gitLogDateColumnWidth).dp
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.gitLogColumnHeaderHeight.dp)
                        .padding(start = Spacing.md.dp + Spacing.xs.dp, end = Spacing.md.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Branch / Commit",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                if (showAuthor) {
                    Text(
                        text = "Author",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.width(Dimensions.gitLogAuthorColumnWidth.dp),
                    )
                }
                if (showDate) {
                    Text(
                        text = "Date",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.width(Dimensions.gitLogDateColumnWidth.dp),
                    )
                }
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (commits.isEmpty() && status == null) {
                    item {
                        Text(
                            text = emptyMessage,
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(Spacing.md.dp),
                        )
                    }
                }
                itemsIndexed(commits, key = { _, commit -> commit.hash }) { index, commit ->
                    LogRow(
                        commit = commit,
                        isSelected = selectedCommit?.hash == commit.hash,
                        graph = graph[index],
                        remoteNames = remoteNames,
                        inlineRefs = inlineRefs,
                        lanes = lanes,
                        showAuthor = showAuthor,
                        showDate = showDate,
                        onClick = { onSelectCommit(commit) },
                    )
                }
                if (status != null) {
                    item {
                        Text(
                            status,
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(Spacing.sm.dp),
                        )
                    }
                }
                if (onLoadMore != null) {
                    item {
                        Text(
                            "Load older commits",
                            color = LocalIntelliJColors.current.accent,
                            fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth().clickable(onClick = onLoadMore).padding(Spacing.sm.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
) {
    // Wrap content so the selected underline does not stretch siblings down to zero width.
    Box(
        modifier =
            Modifier
                .height(Dimensions.gitLogTabStripHeight.dp)
                .width(IntrinsicSize.Max),
    ) {
        Row(
            modifier = Modifier.height(Dimensions.gitLogTabStripHeight.dp).padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimensions.gitLogRefHorizontalPadding.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint =
                    if (selected) {
                        LocalIntelliJColors.current.textPrimary
                    } else {
                        LocalIntelliJColors.current.textSecondary
                    },
                modifier = Modifier.size(Dimensions.gitLogIconSize.dp),
            )
            Text(
                text = label,
                color =
                    if (selected) {
                        LocalIntelliJColors.current.textPrimary
                    } else {
                        LocalIntelliJColors.current.textSecondary
                    },
                fontSize = 12.sp,
            )
        }
        if (selected) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(Dimensions.selectionAccentWidth.dp)
                        .background(LocalIntelliJColors.current.accent),
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun LogRow(
    remoteNames: Set<String>,
    inlineRefs: Int,
    commit: VcsRevision,
    isSelected: Boolean,
    graph: GraphRow,
    lanes: Int,
    showAuthor: Boolean,
    showDate: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val backgroundColor =
        when {
            isSelected -> palette.treeSelectionBackground
            isHovered -> palette.treeHoverBackground
            else -> Color.Transparent
        }
    val displayRefs = remember(commit.refs) { displayableRefs(commit.refs) }
    val shownRefs = displayRefs.take(inlineRefs)
    val overflowRefCount = (displayRefs.size - shownRefs.size).coerceAtLeast(0)

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.gitLogRowHeight.dp)
                    .background(backgroundColor)
                    .semantics { selected = isSelected }
                    .hoverable(interactionSource)
                    .clickable(onClick = onClick)
                    .padding(start = Spacing.sm.dp, end = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            CommitGraphCell(graph, lanes)
            Text(
                commit.shortHash,
                color = palette.textMuted,
                fontFamily = JetaProgFonts.codeFont,
                fontSize = 11.sp,
                maxLines = 1,
            )
            shownRefs.forEach { ref ->
                CommitRefBadge(ref, ref in remoteNames)
            }
            if (overflowRefCount > 0) {
                Text(
                    text = "+$overflowRefCount",
                    color = palette.textMuted,
                    fontSize = 10.sp,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                            .background(palette.surfaceElevated)
                            .padding(
                                horizontal = Spacing.xs.dp,
                                vertical = Dimensions.gitLogRefVerticalPadding.dp,
                            ),
                )
            }
            Text(
                text = commit.message,
                color = palette.textPrimary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (showAuthor) {
                Row(
                    modifier = Modifier.width(Dimensions.gitLogAuthorColumnWidth.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimensions.gitLogAvatarSpacing.dp),
                ) {
                    Avatar(author = commit.author)
                    Text(
                        text = commit.author,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showDate) {
                Text(
                    text = commit.relativeDate,
                    color = palette.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(Dimensions.gitLogDateColumnWidth.dp),
                )
            }
        }
        if (isSelected) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(Dimensions.selectionAccentWidth.dp)
                        .height(Dimensions.gitLogRowHeight.dp)
                        .background(palette.accent),
            )
        }
    }
}

/** Strips redundant symbolic remote HEAD refs (e.g. `origin/HEAD`) so branch labels stay scannable. */
internal fun displayableRefs(refs: List<String>): List<String> = refs.filterNot { it.endsWith("/HEAD") }

@Composable
private fun CommitRefBadge(
    ref: String,
    isRemote: Boolean,
) {
    val palette = LocalIntelliJColors.current
    val bgColor = if (isRemote) palette.surfaceElevated else palette.successMuted
    val fgColor = if (isRemote) palette.info else palette.success
    Row(
        modifier =
            Modifier
                .widthIn(max = Dimensions.gitLogAuthorColumnWidth.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(bgColor)
                .padding(
                    horizontal = Dimensions.gitLogRefHorizontalPadding.dp,
                    vertical = Dimensions.gitLogRefVerticalPadding.dp,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.AccountTree,
            contentDescription = null,
            tint = fgColor,
            modifier = Modifier.size(Dimensions.iconXs.dp),
        )
        Text(text = ref, color = fgColor, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
@Suppress("LongParameterList")
private fun CommitInspectorPane(
    commit: VcsRevision,
    details: VcsRevisionDetails?,
    isLoading: Boolean,
    selectedFile: VcsRevisionFile?,
    onSelectFile: (VcsRevisionFile) -> Unit,
    onClose: () -> Unit,
    onCopyHash: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalIntelliJColors.current
    Column(
        modifier = modifier.background(palette.toolWindowBackground),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.gitLogColumnHeaderHeight.dp)
                    .background(palette.toolWindowHeader)
                    .padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Text(
                text = commit.shortHash,
                color = palette.accent,
                fontSize = 11.sp,
                fontFamily = JetaProgFonts.codeFont,
                fontWeight = FontWeight.Medium,
            )
            if (onCopyHash != null) {
                IconButton(
                    onClick = { onCopyHash(commit.hash) },
                    modifier = Modifier.size(Dimensions.gitBranchActionSize.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "Copy commit hash",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(Dimensions.iconXs.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(Dimensions.gitBranchActionSize.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Close commit details",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(COMMIT_MESSAGE_WEIGHT)
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Text(
                text = details?.fullMessage?.ifBlank { commit.message } ?: commit.message,
                color = palette.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "${commit.author} · ${commit.relativeDate}",
                color = palette.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.splitterThickness.dp)
                    .background(palette.divider),
        )
        CommitChangedFilesList(
            files = details?.files.orEmpty(),
            isLoading = isLoading,
            selectedFile = selectedFile,
            onSelectFile = onSelectFile,
            modifier = Modifier.fillMaxWidth().weight(COMMIT_FILES_WEIGHT),
        )
    }
}

@Composable
private fun CommitChangedFilesList(
    files: List<VcsRevisionFile>,
    isLoading: Boolean,
    selectedFile: VcsRevisionFile?,
    onSelectFile: (VcsRevisionFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalIntelliJColors.current
    Column(modifier = modifier) {
        Text(
            text =
                when {
                    isLoading -> "Loading changed files…"
                    files.size == 1 -> "1 changed file"
                    else -> "${files.size} changed files"
                },
            color = palette.textMuted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(files, key = { it.path }) { file ->
                val isSelected = selectedFile?.path == file.path
                val fileName = file.path.substringAfterLast('/')
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(Dimensions.gitChangeRowHeight.dp)
                            .background(if (isSelected) palette.treeSelectionBackground else Color.Transparent)
                            .clickable { onSelectFile(file) }
                            .padding(horizontal = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    FileBadge(fileName = fileName)
                    Text(
                        text = fileName,
                        color = file.type.statusColor(),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = file.type.statusLabel(),
                        color = file.type.statusColor(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = JetaProgFonts.codeFont,
                    )
                }
            }
        }
    }
}

private const val MAX_INLINE_REFS = 2
private const val COMMIT_MESSAGE_WEIGHT = 0.42f
private const val COMMIT_FILES_WEIGHT = 0.58f
