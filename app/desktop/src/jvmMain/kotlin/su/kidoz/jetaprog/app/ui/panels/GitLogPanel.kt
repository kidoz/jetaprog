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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import su.kidoz.jetaprog.vcs.GitCommit
import su.kidoz.jetaprog.vcs.GitCommitDetails
import su.kidoz.jetaprog.vcs.GitCommitFile

/** Filters commits by subject, author, hash/shortHash, or attached refs (case-insensitive). */
internal fun filterGitCommits(
    commits: List<GitCommit>,
    query: String,
): List<GitCommit> {
    val needle = query.trim()
    if (needle.isEmpty()) return commits
    return commits.filter { commit ->
        commit.message.contains(needle, ignoreCase = true) ||
            commit.author.contains(needle, ignoreCase = true) ||
            commit.hash.contains(needle, ignoreCase = true) ||
            commit.shortHash.contains(needle, ignoreCase = true) ||
            commit.refs.any { it.contains(needle, ignoreCase = true) }
    }
}

@Composable
@Suppress("LongParameterList")
internal fun GitLogTable(
    commits: List<GitCommit>,
    expanded: Boolean,
    expandedHeight: Dp,
    onHeightChange: (Dp) -> Unit,
    onToggleExpanded: () -> Unit,
    selectedCommit: GitCommit?,
    commitDetails: GitCommitDetails?,
    isCommitDetailsLoading: Boolean,
    selectedCommitFile: GitCommitFile?,
    onSelectCommit: (GitCommit?) -> Unit,
    onSelectCommitFile: (GitCommit, GitCommitFile) -> Unit,
    onCopyHash: ((String) -> Unit)? = null,
) {
    var searchQuery by remember { mutableStateOf("") }
    val visibleCommits = remember(commits, searchQuery) { filterGitCommits(commits, searchQuery) }
    val minHeight = Dimensions.gitLogMinHeight.dp
    val maxHeight = Dimensions.gitLogMaxHeight.dp

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(if (expanded) expandedHeight else Dimensions.gitLogCollapsedHeight.dp)
                .background(LocalIntelliJColors.current.background),
    ) {
        if (expanded) {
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
            totalCount = commits.size,
            visibleCount = visibleCommits.size,
            expanded = expanded,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            onToggleExpanded = onToggleExpanded,
        )
        if (expanded) {
            Row(modifier = Modifier.fillMaxSize()) {
                GitLogRows(
                    commits = visibleCommits,
                    selectedCommit = selectedCommit,
                    onSelectCommit = onSelectCommit,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                if (selectedCommit != null) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxHeight()
                                .width(Dimensions.splitterThickness.dp)
                                .background(LocalIntelliJColors.current.divider),
                    )
                    CommitInspectorPane(
                        commit = selectedCommit,
                        details = commitDetails?.takeIf { it.hash == selectedCommit.hash },
                        isLoading = isCommitDetailsLoading,
                        selectedFile = selectedCommitFile,
                        onSelectFile = { file -> onSelectCommitFile(selectedCommit, file) },
                        onClose = { onSelectCommit(null) },
                        onCopyHash = onCopyHash,
                        modifier = Modifier.width(Dimensions.gitLogInspectorWidth.dp).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun LogHeaderStrip(
    totalCount: Int,
    visibleCount: Int,
    expanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleExpanded: () -> Unit,
) {
    val countLabel =
        when {
            searchQuery.isNotBlank() -> "$visibleCount / $totalCount ${if (totalCount == 1) "commit" else "commits"}"
            totalCount == 1 -> "1 commit"
            else -> "$totalCount commits"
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
        LogTab(icon = Icons.Filled.AccountTree, label = "Log", selected = true)
        Text(
            text = countLabel,
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.weight(1f))
        if (expanded) {
            LogSearchField(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
            )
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
private fun LogSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val palette = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .width(Dimensions.gitLogSearchWidth.dp)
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
                    text = "Filter commits…",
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
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Clear commit filter",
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
    commits: List<GitCommit>,
    selectedCommit: GitCommit?,
    onSelectCommit: (GitCommit?) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val showAuthor = maxWidth >= Dimensions.gitLogShowAuthorBreakpoint.dp
        val showDate = maxWidth >= Dimensions.gitLogShowDateBreakpoint.dp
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
            if (commits.isEmpty()) {
                Text(
                    text = "No matching commits",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(Spacing.md.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(commits, key = { _, commit -> commit.hash }) { index, commit ->
                        LogRow(
                            commit = commit,
                            isSelected = selectedCommit?.hash == commit.hash,
                            connectTop = index > 0,
                            connectBottom = index < commits.lastIndex,
                            showAuthor = showAuthor,
                            showDate = showDate,
                            onClick = { onSelectCommit(commit) },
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
    commit: GitCommit,
    isSelected: Boolean,
    connectTop: Boolean,
    connectBottom: Boolean,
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
    val shownRefs = displayRefs.take(MAX_INLINE_REFS)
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
            CommitGraphCell(
                color = palette.accent,
                connectTop = connectTop,
                connectBottom = connectBottom,
            )
            shownRefs.forEach { ref ->
                CommitRefBadge(ref = ref)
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
private fun CommitGraphCell(
    color: Color,
    connectTop: Boolean,
    connectBottom: Boolean,
) {
    Box(
        modifier =
            Modifier
                .width(Dimensions.gitLogGraphLaneWidth.dp)
                .fillMaxHeight(),
        contentAlignment = Alignment.Center,
    ) {
        if (connectTop) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .width(Dimensions.gitLogGraphLineWidth.dp)
                        .fillMaxHeight(GRAPH_HALF_HEIGHT)
                        .background(color.copy(alpha = GRAPH_RAIL_ALPHA)),
            )
        }
        if (connectBottom) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .width(Dimensions.gitLogGraphLineWidth.dp)
                        .fillMaxHeight(GRAPH_HALF_HEIGHT)
                        .background(color.copy(alpha = GRAPH_RAIL_ALPHA)),
            )
        }
        Box(
            modifier =
                Modifier
                    .size(Dimensions.gitLogCommitDotSize.dp)
                    .clip(CircleShape)
                    .background(color),
        )
    }
}

@Composable
private fun CommitRefBadge(ref: String) {
    val palette = LocalIntelliJColors.current
    val isRemote = ref.contains('/')
    val bgColor = if (isRemote) palette.surfaceElevated else palette.successMuted
    val fgColor = if (isRemote) palette.info else palette.success
    Row(
        modifier =
            Modifier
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
        Text(text = ref, color = fgColor, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
@Suppress("LongParameterList")
private fun CommitInspectorPane(
    commit: GitCommit,
    details: GitCommitDetails?,
    isLoading: Boolean,
    selectedFile: GitCommitFile?,
    onSelectFile: (GitCommitFile) -> Unit,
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
    files: List<GitCommitFile>,
    isLoading: Boolean,
    selectedFile: GitCommitFile?,
    onSelectFile: (GitCommitFile) -> Unit,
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
private const val GRAPH_HALF_HEIGHT = 0.5f
private const val GRAPH_RAIL_ALPHA = 0.55f
private const val COMMIT_MESSAGE_WEIGHT = 0.42f
private const val COMMIT_FILES_WEIGHT = 0.58f
