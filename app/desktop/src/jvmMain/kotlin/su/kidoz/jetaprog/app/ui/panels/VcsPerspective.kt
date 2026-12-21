package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.LightSyntaxTheme
import su.kidoz.jetaprog.vcs.VcsChangeType
import su.kidoz.jetaprog.vcs.VcsSystem

/** Display mode for the VCS diff viewer. */
internal enum class DiffViewMode {
    SIDE_BY_SIDE,
    UNIFIED,
}

private data class DiffTarget(
    val path: String,
    val beforeTitle: String,
    val afterTitle: String,
    val badgeTag: String? = null,
    val isNewFile: Boolean = false,
)

/**
 * Shows the diff of the selected change or historical file above the resizable
 * commit log and inspector in the Version Control tab.
 *
 * @param viewModel the selected repository’s review model.
 * @param modifier the layout modifier.
 * @param onOpenFile optional callback to jump to the selected repository-relative file in the editor.
 * @param onCopyHash optional callback to copy a commit hash to the clipboard.
 */
@Composable
public fun VcsMainArea(
    viewModel: VcsReviewModel,
    modifier: Modifier = Modifier,
    onOpenFile: ((String) -> Unit)? = null,
    onCopyHash: ((String) -> Unit)? = null,
    onReturnToEditor: (() -> Unit)? = null,
    onShowChanges: (() -> Unit)? = null,
    onOpenProject: (() -> Unit)? = null,
    onSaveOpenDocuments: suspend () -> Boolean = { true },
    rootLabel: String = "",
    onInitialize: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsState()
    if (!state.isRepository) {
        Column(modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text(
                "This project is not under version control.",
                color = LocalIntelliJColors.current.textSecondary,
            )
            onInitialize?.let { IntelliJButton("Initialize Repository…", it, style = ButtonStyle.PRIMARY) }
            onOpenProject?.let { IntelliJButton("Open project…", onClick = it) }
            onReturnToEditor?.let { IntelliJButton("Return to editor", onClick = it) }
        }
        return
    }
    if (viewModel is GitViewModel) {
        state.rebasePlan?.let { plan ->
            RebaseEditor(plan, state, viewModel::dismissReview) { viewModel.applyRebase(it, onSaveOpenDocuments) }
        }
    }
    val target =
        remember(state.selected, state.selectedCommit, state.selectedCommitFile) {
            when {
                state.selected != null -> {
                    val change = state.selected!!
                    DiffTarget(
                        path = change.path,
                        beforeTitle =
                            when {
                                state.system == VcsSystem.MERCURIAL -> "Before — Parent"
                                change.staged -> "Before — HEAD"
                                else -> "Before — Index"
                            },
                        afterTitle = if (change.staged) "After — Index" else "After — Working tree",
                        isNewFile =
                            change.type == VcsChangeType.UNTRACKED ||
                                change.type == VcsChangeType.ADDED,
                    )
                }

                state.selectedCommit != null && state.selectedCommitFile != null -> {
                    val commit = state.selectedCommit!!
                    val file = state.selectedCommitFile!!
                    DiffTarget(
                        path = file.path,
                        beforeTitle = "Before — ${commit.shortHash}^",
                        afterTitle = "After — ${commit.shortHash}",
                        badgeTag = commit.shortHash,
                        isNewFile = file.type == VcsChangeType.ADDED,
                    )
                }

                else -> {
                    null
                }
            }
        }
    var logOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val isLogExpanded =
        logOverride ?: ((target == null || state.selectedCommitFile != null) && state.branches.isNotEmpty())
    val historyOnly = isLogExpanded && target == null
    var logHeightDp by remember { mutableStateOf(Dimensions.gitLogExpandedHeight.dp) }
    val viewports = rememberWorkspaceViewports()
    val revision = if (state.selected == null) state.selectedCommit?.hash else null
    val diffKey = target?.let { WorkspaceViewports.DiffKey(it.path, state.selected?.staged, revision, rootLabel) }
    val prepared = rememberDiffReview(if (target != null) state.diff else "")
    val review = prepared ?: emptyReview
    val singlePaneNewFile = target?.isNewFile == true && !review.hasOriginal
    val unified = viewports.unifiedDiff && !singlePaneNewFile
    val viewMode = if (unified) DiffViewMode.UNIFIED else DiffViewMode.SIDE_BY_SIDE
    val listState = rememberReviewPosition(viewports, diffKey, review, unified)
    val blocks = if (unified) review.unifiedBlocks else review.blocks
    val navigation = remember(diffKey, review, unified) { DiffNavigation(listState, blocks) }
    val scope = rememberCoroutineScope()
    val extension = target?.path?.substringAfterLast('.', "") ?: ""

    Column(modifier = modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
        if (onShowChanges != null) {
            IntelliJButton("Back to changes", onClick = onShowChanges)
        }
        DiffHeader(
            onReturn = onReturnToEditor,
            rootLabel = rootLabel,
            target = target,
            additions = review.additions,
            deletions = review.deletions,
            diffCount = blocks.size,
            currentDiff = navigation.current + 1,
            viewMode = viewMode,
            showViewModeToggle = !singlePaneNewFile,
            onPrevDiff = { scope.launch { navigation.move(-1) } },
            onNextDiff = { scope.launch { navigation.move(1) } },
            onToggleViewMode = { viewports.unifiedDiff = !unified },
            onOpenFile = target?.let { t -> onOpenFile?.let { open -> { open(t.path) } } },
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.splitterThickness.dp)
                    .background(LocalIntelliJColors.current.divider),
        )
        if (!historyOnly) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                DiffBody(
                    target = target,
                    cleanTree = state.staged.isEmpty() && state.unstaged.isEmpty(),
                    isDiffLoading = state.isDiffLoading || prepared == null,
                    isDiffLoaded = state.isDiffLoaded && prepared != null,
                    rawDiff = state.diff,
                    oldLines = review.old,
                    newLines = review.new,
                    unifiedRows = review.unified,
                    extension = extension,
                    viewMode = viewMode,
                    singlePaneNewFile = singlePaneNewFile,
                    listState = listState,
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Reserve room for the diff even when the panel was resized for another tool.
            val limit = (maxHeight - Dimensions.gitLogMinHeight.dp).coerceAtLeast(Dimensions.gitLogMinHeight.dp)
            GitLogTable(
                state = state,
                viewModel = viewModel,
                expanded = isLogExpanded,
                expandedHeight = if (historyOnly) null else minOf(logHeightDp, limit),
                onHeightChange = { logHeightDp = it },
                onToggleExpanded = { logOverride = !isLogExpanded },
                prepare = onSaveOpenDocuments,
                onCopyHash = onCopyHash,
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun DiffBody(
    target: DiffTarget?,
    cleanTree: Boolean,
    isDiffLoading: Boolean,
    isDiffLoaded: Boolean,
    rawDiff: String,
    oldLines: List<DiffLine>,
    newLines: List<DiffLine>,
    unifiedRows: List<UnifiedDiffRow>,
    extension: String,
    viewMode: DiffViewMode,
    singlePaneNewFile: Boolean,
    listState: LazyListState,
) {
    if (target == null) {
        Box(modifier = Modifier.fillMaxSize().padding(Spacing.lg.dp)) {
            Text(
                text = if (cleanTree) "No local changes." else "Select a changed file to view its diff.",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 13.sp,
            )
        }
    } else if (oldLines.isEmpty() && newLines.isEmpty()) {
        Text(
            text =
                when {
                    isDiffLoading && !isDiffLoaded -> "Loading diff…"
                    rawDiff.contains("Binary files") -> "Binary files differ; text preview is unavailable."
                    target.isNewFile -> "New empty file (0 bytes)."
                    else -> "No text changes to display."
                },
            color = LocalIntelliJColors.current.textMuted,
            modifier = Modifier.padding(Spacing.lg.dp),
        )
    } else if (singlePaneNewFile) {
        NewFileDiffColumn(
            lines = newLines,
            extension = extension,
            headerTitle = "New file — ${target.afterTitle.removePrefix("After — ")}",
            listState = listState,
        )
    } else if (viewMode == DiffViewMode.SIDE_BY_SIDE) {
        SideBySideDiffColumns(
            oldLines = oldLines,
            newLines = newLines,
            extension = extension,
            beforeTitle = target.beforeTitle,
            afterTitle = target.afterTitle,
            listState = listState,
        )
    } else {
        UnifiedDiffColumn(
            rows = unifiedRows,
            extension = extension,
            headerTitle = "${target.beforeTitle} → ${target.afterTitle}",
            listState = listState,
        )
    }
}

@Composable
private fun NewFileDiffColumn(
    lines: List<DiffLine>,
    extension: String,
    headerTitle: String,
    listState: LazyListState,
) {
    val palette = LocalIntelliJColors.current
    val scroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = headerTitle,
            color = palette.textMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(palette.surface)
                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.splitterThickness.dp)
                    .background(palette.divider),
        )
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(lines.size) { index ->
                val line = lines[index]
                if (line.kind == DiffKind.HUNK) {
                    HunkSeparatorRow(label = line.text)
                } else {
                    DiffRow(
                        line = line,
                        counterpartText = null,
                        extension = extension,
                        horizontalScroll = scroll,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun DiffHeader(
    rootLabel: String,
    onReturn: (() -> Unit)?,
    target: DiffTarget?,
    additions: Int,
    deletions: Int,
    diffCount: Int,
    currentDiff: Int,
    viewMode: DiffViewMode,
    showViewModeToggle: Boolean,
    onPrevDiff: () -> Unit,
    onNextDiff: () -> Unit,
    onToggleViewMode: () -> Unit,
    onOpenFile: (() -> Unit)?,
) {
    val palette = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(palette.toolWindowHeader)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        onReturn?.let {
            su.kidoz.jetaprog.app.ui.components.ToolWindowButton(
                androidx.compose.material.icons.Icons.Default.ChevronLeft,
                it,
                "Return to editor",
            )
        }
        if (target == null) {
            Text(
                text = rootLabel.ifEmpty { "Version Control" },
                color = palette.textSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            return@Row
        }
        val fileName = target.path.substringAfterLast('/')
        val parentPath = target.path.substringBeforeLast('/', missingDelimiterValue = "")
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            FileBadge(fileName = fileName)
            Text(
                text = fileName,
                color = palette.textPrimary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            target.badgeTag?.let { hash ->
                Text(
                    text = hash,
                    color = palette.accent,
                    fontSize = 11.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                            .background(palette.surfaceElevated)
                            .padding(horizontal = Spacing.xs.dp, vertical = Spacing.xxs.dp),
                )
            }
            Text(
                text = parentPath,
                color = palette.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        DiffStat(symbol = "+", count = additions, color = palette.success)
        DiffStat(symbol = "−", count = deletions, color = palette.diffRemovedText)
        if (diffCount > 0) {
            Text(
                text =
                    when {
                        currentDiff > 0 -> "$currentDiff of $diffCount"
                        diffCount == 1 -> "1 change"
                        else -> "$diffCount changes"
                    },
                color = palette.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
            )
            IconButton(
                onClick = onPrevDiff,
                modifier = Modifier.size(Dimensions.gitBranchActionSize.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = "Previous difference",
                    tint = palette.iconDefault,
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
            }
            IconButton(
                onClick = onNextDiff,
                modifier = Modifier.size(Dimensions.gitBranchActionSize.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = "Next difference",
                    tint = palette.iconDefault,
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
            }
        }
        if (showViewModeToggle) {
            IconButton(
                onClick = onToggleViewMode,
                modifier = Modifier.size(Dimensions.gitBranchActionSize.dp),
            ) {
                Icon(
                    imageVector =
                        if (viewMode == DiffViewMode.SIDE_BY_SIDE) {
                            Icons.AutoMirrored.Filled.ViewList
                        } else {
                            Icons.Filled.ViewColumn
                        },
                    contentDescription =
                        if (viewMode == DiffViewMode.SIDE_BY_SIDE) {
                            "Switch to unified diff"
                        } else {
                            "Switch to side-by-side diff"
                        },
                    tint = palette.iconDefault,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
        }
        if (onOpenFile != null) {
            IconButton(
                onClick = onOpenFile,
                modifier = Modifier.size(Dimensions.gitBranchActionSize.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = "Open file in editor",
                    tint = palette.iconDefault,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
        }
    }
}

@Composable
private fun DiffStat(
    symbol: String,
    count: Int,
    color: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Box(
            modifier =
                Modifier
                    .size(Spacing.sm.dp)
                    .clip(RoundedCornerShape(Dimensions.gitDiffStatCornerRadius.dp))
                    .background(color),
        )
        Text(text = "$symbol$count", color = LocalIntelliJColors.current.textSecondary, fontSize = 12.sp)
    }
}

@Composable
@Suppress("LongParameterList")
private fun SideBySideDiffColumns(
    oldLines: List<DiffLine>,
    newLines: List<DiffLine>,
    extension: String,
    beforeTitle: String,
    afterTitle: String,
    listState: LazyListState,
) {
    val palette = LocalIntelliJColors.current
    val oldScroll = rememberScrollState()
    val newScroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(palette.surface),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = beforeTitle,
                color = palette.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
            Box(
                modifier =
                    Modifier
                        .width(Dimensions.splitterThickness.dp)
                        .height(Dimensions.gitDiffHunkHeight.dp)
                        .background(palette.divider),
            )
            Text(
                text = afterTitle,
                color = palette.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.splitterThickness.dp)
                    .background(palette.divider),
        )
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(oldLines.size) { index ->
                val old = oldLines[index]
                val new = newLines[index]
                if (old.kind == DiffKind.HUNK) {
                    HunkSeparatorRow(label = old.text)
                } else {
                    Row(modifier = Modifier.fillMaxWidth().height(Dimensions.lineHeightCode.dp)) {
                        DiffRow(
                            line = old,
                            counterpartText = old.counterpart?.let { newLines[it].text },
                            extension = extension,
                            horizontalScroll = oldScroll,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .width(Dimensions.splitterThickness.dp)
                                    .fillMaxHeight()
                                    .background(palette.divider),
                        )
                        DiffRow(
                            line = new,
                            counterpartText = new.counterpart?.let { oldLines[it].text },
                            extension = extension,
                            horizontalScroll = newScroll,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedDiffColumn(
    rows: List<UnifiedDiffRow>,
    extension: String,
    headerTitle: String,
    listState: LazyListState,
) {
    val palette = LocalIntelliJColors.current
    val scroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = headerTitle,
            color = palette.textMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(palette.surface)
                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.splitterThickness.dp)
                    .background(palette.divider),
        )
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(rows.size) { index ->
                val row = rows[index]
                if (row.line.kind == DiffKind.HUNK) {
                    HunkSeparatorRow(label = row.line.text)
                } else {
                    UnifiedDiffLineRow(row = row, extension = extension, horizontalScroll = scroll)
                }
            }
        }
    }
}

@Composable
private fun UnifiedDiffLineRow(
    row: UnifiedDiffRow,
    extension: String,
    horizontalScroll: androidx.compose.foundation.ScrollState,
) {
    val palette = LocalIntelliJColors.current
    val theme = if (palette.isDark) DarkSyntaxTheme else LightSyntaxTheme
    val line = row.line
    val background = diffLineBackground(line.kind, palette)
    val annotated = remember(line.text, extension, palette.isDark) { highlightDiffLine(line.text, extension, theme) }

    Row(
        modifier = Modifier.fillMaxWidth().height(Dimensions.lineHeightCode.dp).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineNumberCell(number = row.oldNumber)
        LineNumberCell(number = row.newNumber)
        Box(
            modifier =
                Modifier
                    .width(Dimensions.splitterThickness.dp)
                    .fillMaxHeight()
                    .background(palette.divider.copy(alpha = GUTTER_DIVIDER_ALPHA)),
        )
        Spacer(modifier = Modifier.width(Spacing.xs.dp))
        Text(
            text = line.sign.toString().trim(),
            color = diffSignColor(line.kind, palette),
            fontSize = 14.sp,
            fontFamily = JetaProgFonts.codeFont,
            modifier = Modifier.width(Dimensions.gitDiffSignWidth.dp),
            maxLines = 1,
        )
        Text(
            text = annotated.ifEmpty { AnnotatedString(" ") },
            color = diffTextColor(line.kind, palette),
            fontSize = 14.sp,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 1,
            modifier = Modifier.weight(1f).horizontalScroll(horizontalScroll).padding(end = Spacing.sm.dp),
        )
    }
}

@Composable
private fun HunkSeparatorRow(label: String) {
    val palette = LocalIntelliJColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.splitterThickness.dp)
                    .background(palette.divider),
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.gitDiffHunkHeight.dp)
                    .background(palette.surface)
                    .padding(horizontal = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = palette.textMuted,
                fontSize = 11.sp,
                fontFamily = JetaProgFonts.codeFont,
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
    }
}

@Composable
private fun LineNumberCell(number: Int?) {
    Text(
        text = number?.toString().orEmpty(),
        color = LocalIntelliJColors.current.lineNumberForeground,
        fontSize = 11.sp,
        fontFamily = JetaProgFonts.codeFont,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier =
            Modifier
                .width(Dimensions.gitDiffLineNumberWidth.dp)
                .padding(start = Spacing.xs.dp, end = Spacing.sm.dp),
    )
}

@Composable
private fun DiffRow(
    line: DiffLine,
    counterpartText: String?,
    extension: String,
    horizontalScroll: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
) {
    val palette = LocalIntelliJColors.current
    val isDark = palette.isDark
    val theme = if (isDark) DarkSyntaxTheme else LightSyntaxTheme
    val background = diffLineBackground(line.kind, palette)
    val annotated =
        remember(line.text, extension, isDark) { highlightDiffLine(line.text, extension, theme) }
    // Word-level highlight inside changed lines (IntelliJ's intraline diff).
    val intraline =
        remember(line.text, counterpartText) {
            counterpartText?.let { counterpart ->
                when (line.kind) {
                    DiffKind.ADD -> intralineChangeRanges(counterpart, line.text)?.changedRanges
                    DiffKind.DELETE -> intralineChangeRanges(line.text, counterpart)?.baseRanges
                    DiffKind.CONTEXT, DiffKind.HUNK -> null
                }
            }
        }
    val intralineBackground =
        when (line.kind) {
            DiffKind.ADD -> palette.diffAddedGutter.copy(alpha = INTRALINE_ALPHA)
            DiffKind.DELETE -> palette.diffRemovedText.copy(alpha = INTRALINE_ALPHA)
            DiffKind.CONTEXT, DiffKind.HUNK -> Color.Transparent
        }
    val styled =
        remember(annotated, intraline, intralineBackground) {
            if (intraline.isNullOrEmpty()) {
                annotated
            } else {
                buildAnnotatedString {
                    append(annotated)
                    for (range in intraline) {
                        addStyle(SpanStyle(background = intralineBackground), range.first, range.last + 1)
                    }
                }
            }
        }
    Row(
        modifier = modifier.fillMaxWidth().height(Dimensions.lineHeightCode.dp).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineNumberCell(number = line.number)
        Box(
            modifier =
                Modifier
                    .width(Dimensions.splitterThickness.dp)
                    .fillMaxHeight()
                    .background(palette.divider.copy(alpha = GUTTER_DIVIDER_ALPHA)),
        )
        Spacer(modifier = Modifier.width(Spacing.xs.dp))
        Text(
            text = line.sign.toString().trim(),
            color = diffSignColor(line.kind, palette),
            fontSize = 14.sp,
            fontFamily = JetaProgFonts.codeFont,
            modifier = Modifier.width(Dimensions.gitDiffSignWidth.dp),
            maxLines = 1,
        )
        Text(
            text = styled.ifEmpty { AnnotatedString(" ") },
            color = diffTextColor(line.kind, palette),
            fontSize = 14.sp,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 1,
            modifier = Modifier.weight(1f).horizontalScroll(horizontalScroll).padding(end = Spacing.sm.dp),
        )
    }
}

private fun diffLineBackground(
    kind: DiffKind,
    palette: su.kidoz.jetaprog.app.ui.theme.IntelliJPalette,
): Color =
    when (kind) {
        DiffKind.ADD -> palette.diffAddedBackground
        DiffKind.DELETE -> palette.diffRemovedBackground
        DiffKind.CONTEXT, DiffKind.HUNK -> Color.Transparent
    }

private fun diffSignColor(
    kind: DiffKind,
    palette: su.kidoz.jetaprog.app.ui.theme.IntelliJPalette,
): Color =
    when (kind) {
        DiffKind.ADD -> palette.diffAddedGutter
        DiffKind.DELETE -> palette.diffRemovedText
        DiffKind.CONTEXT, DiffKind.HUNK -> palette.textMuted
    }

private fun diffTextColor(
    kind: DiffKind,
    palette: su.kidoz.jetaprog.app.ui.theme.IntelliJPalette,
): Color =
    when (kind) {
        DiffKind.ADD -> palette.diffAddedText
        DiffKind.DELETE -> palette.diffRemovedText
        DiffKind.CONTEXT, DiffKind.HUNK -> palette.textPrimary
    }

/** Word-highlight opacity over the line background for intraline changes. */
private const val INTRALINE_ALPHA = 0.35f
private const val GUTTER_DIVIDER_ALPHA = 0.5f
