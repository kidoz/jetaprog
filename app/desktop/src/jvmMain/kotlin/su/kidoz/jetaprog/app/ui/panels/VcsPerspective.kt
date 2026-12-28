package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.image.imageComparison
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.editor.ComparisonCode
import su.kidoz.jetaprog.app.ui.editor.DiskComparisonScroll
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.ligatureFeatures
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

/** The bottom History tab remains searchable while a file is being reviewed in the editor. */
@Composable
internal fun VcsHistoryPanel(
    viewModel: VcsReviewModel,
    modifier: Modifier = Modifier,
    onCopyHash: ((String) -> Unit)? = null,
    onPreview: () -> Unit = {},
    onOpenProject: (() -> Unit)? = null,
    onSaveOpenDocuments: suspend () -> Boolean = { true },
    onInitialize: (() -> Unit)? = null,
    repositoryPicker: (@Composable () -> Unit)? = null,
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
        }
        return
    }
    if (viewModel is GitViewModel) {
        state.rebasePlan?.let { plan ->
            RebaseEditor(plan, state, viewModel::dismissReview) { viewModel.applyRebase(it, onSaveOpenDocuments) }
        }
    }
    Column(modifier.fillMaxSize()) {
        repositoryPicker?.invoke()
        GitLogTable(state, viewModel, onSaveOpenDocuments, onPreview, onCopyHash)
    }
}

/** A file occupies the editor slot independently of the visible bottom tab. */
@Composable
public fun VcsMainArea(
    viewModel: VcsReviewModel,
    modifier: Modifier = Modifier,
    onOpenFile: ((String) -> Unit)? = null,
    onReturnToEditor: (() -> Unit)? = null,
    rootLabel: String = "",
    diffEditor: DiffEditor? = null,
) {
    val state by viewModel.state.collectAsState()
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
    val viewports = rememberWorkspaceViewports()
    val revision = if (state.selected == null) state.selectedCommit?.hash else null
    val diffKey = target?.let { WorkspaceViewports.DiffKey(it.path, state.selected?.staged, revision, rootLabel) }
    val prepared = rememberDiffReview(if (target != null) state.diff else "")
    val image = state.imageComparison()
    val editing =
        diffEditor?.takeIf {
            if (image != null) return@takeIf false
            val change = state.selected ?: return@takeIf false
            if (change.staged || change.type == VcsChangeType.DELETED || change.path != it.relativePath) {
                return@takeIf false
            }
            if (it.draft != null) return@takeIf true
            if (!state.isDiffLoaded || prepared == null) return@takeIf false
            prepared.new.isNotEmpty() || (target?.isNewFile == true && !state.diff.contains("Binary files"))
        }
    val review = editing?.draft?.review ?: prepared ?: emptyReview
    val singlePaneNewFile = target?.isNewFile == true && !review.hasOriginal
    val unified = viewports.unifiedDiff && !singlePaneNewFile
    val viewMode = if (unified) DiffViewMode.UNIFIED else DiffViewMode.SIDE_BY_SIDE
    val listState = rememberReviewPosition(viewports, diffKey, review, unified)
    val blocks = if (unified) review.unifiedBlocks else review.blocks
    val navigation = remember(diffKey, review, unified) { DiffNavigation(listState, blocks) }
    val scope = rememberCoroutineScope()
    val extension = target?.path?.substringAfterLast('.', "") ?: ""

    Column(modifier = modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
        DiffHeader(
            editActions = {
                if (editing != null) {
                    DiffEditActions(editing) {
                        val row = review.blocks.getOrNull(navigation.current) ?: 0
                        val line =
                            review.new
                                .asSequence()
                                .drop(row)
                                .firstNotNullOfOrNull { it.number }
                        editing.begin(review, line ?: review.new.lastOrNull { it.number != null }?.number ?: 1)
                    }
                }
            },
            onReturn = onReturnToEditor,
            rootLabel = rootLabel,
            target = target,
            additions = review.additions,
            deletions = review.deletions,
            diffCount = blocks.size,
            currentDiff = navigation.current + 1,
            viewMode = viewMode,
            showViewModeToggle = !singlePaneNewFile && image?.sides?.size != 1,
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
        editing?.error?.let {
            Text(it, color = LocalIntelliJColors.current.error, modifier = Modifier.padding(Spacing.sm.dp))
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (image != null) {
                ImageDiff(image, state.imageRevision, unified)
                return@Box
            }
            ProvideTextStyle(TextStyle(fontFeatureSettings = LocalAppearance.current.ligatureFeatures)) {
                DiffBody(
                    editing = editing,
                    review = review,
                    target = target,
                    cleanTree = state.staged.isEmpty() && state.unstaged.isEmpty(),
                    isDiffLoading = state.isDiffLoading || prepared == null,
                    isDiffLoaded = state.isDiffLoaded && prepared != null,
                    rawDiff = state.diff,
                    extension = extension,
                    viewMode = viewMode,
                    singlePaneNewFile = singlePaneNewFile,
                    listState = listState,
                )
            }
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
    review: DiffReview,
    editing: DiffEditor?,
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
    } else if (review.new.isEmpty()) {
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
            review = review,
            editing = editing,
            extension = extension,
            headerTitle = "New file — ${target.afterTitle.removePrefix("After — ")}",
            listState = listState,
        )
    } else if (viewMode == DiffViewMode.SIDE_BY_SIDE) {
        SideBySideDiffColumns(
            review = review,
            editing = editing,
            extension = extension,
            beforeTitle = target.beforeTitle,
            afterTitle = target.afterTitle,
            listState = listState,
        )
    } else {
        UnifiedDiffColumn(
            review = review,
            editing = editing,
            extension = extension,
            headerTitle = "${target.beforeTitle} → ${target.afterTitle}",
            listState = listState,
        )
    }
}

@Composable
private fun NewFileDiffColumn(
    review: DiffReview,
    editing: DiffEditor?,
    extension: String,
    headerTitle: String,
    listState: LazyListState,
) {
    val palette = LocalIntelliJColors.current
    val scroll = remember(review) { DiskComparisonScroll() }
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
            items(review.new.size) { index ->
                val line = review.new[index]
                if (line.kind == DiffKind.HUNK) {
                    HunkSeparatorRow(label = line.text)
                } else {
                    DiffRow(
                        line = line,
                        editing = editing,
                        review = review,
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
    editActions: @Composable () -> Unit,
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
        editActions()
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
internal fun SideBySideDiffColumns(
    review: DiffReview,
    editing: DiffEditor?,
    extension: String,
    beforeTitle: String,
    afterTitle: String,
    listState: LazyListState,
) {
    val palette = LocalIntelliJColors.current
    val oldLines = review.old
    val newLines = review.new
    val oldScroll = remember(review) { DiskComparisonScroll() }
    val newScroll = remember(review) { DiskComparisonScroll() }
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
                    Row(modifier = Modifier.fillMaxWidth()) {
                        DiffRow(
                            line = old,
                            review = review,
                            counterpartText = old.counterpart?.let { newLines[it].text },
                            extension = extension,
                            horizontalScroll = oldScroll,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .width(Dimensions.splitterThickness.dp)
                                    .height(Dimensions.lineHeightCode.dp)
                                    .background(palette.divider),
                        )
                        DiffRow(
                            line = new,
                            editing = editing,
                            review = review,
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
    review: DiffReview,
    editing: DiffEditor?,
    extension: String,
    headerTitle: String,
    listState: LazyListState,
) {
    val palette = LocalIntelliJColors.current
    val scroll = remember(review) { DiskComparisonScroll() }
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
            items(review.unified.size) { index ->
                val row = review.unified[index]
                if (row.line.kind == DiffKind.HUNK) {
                    HunkSeparatorRow(label = row.line.text)
                } else {
                    UnifiedDiffLineRow(row, extension, scroll, editing, review)
                }
            }
        }
    }
}

@Composable
private fun UnifiedDiffLineRow(
    row: UnifiedDiffRow,
    extension: String,
    horizontalScroll: DiskComparisonScroll,
    editing: DiffEditor?,
    review: DiffReview,
) {
    val palette = LocalIntelliJColors.current
    val theme = if (palette.isDark) DarkSyntaxTheme else LightSyntaxTheme
    val line = row.line
    val background = diffLineBackground(line.kind, palette)
    val annotated =
        remember(line.text, extension, palette.isDark, review) {
            highlightDiffLine(line.text, extension, theme, review)
        }

    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = Dimensions.lineHeightCode.dp).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineNumberCell(number = row.oldNumber)
        LineNumberCell(number = row.newNumber)
        Box(
            modifier =
                Modifier
                    .width(Dimensions.splitterThickness.dp)
                    .height(Dimensions.lineHeightCode.dp)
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
        DiffLineText(line, annotated, horizontalScroll, editing, review, Modifier.weight(1f))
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
    horizontalScroll: DiskComparisonScroll,
    modifier: Modifier = Modifier,
    editing: DiffEditor? = null,
    review: DiffReview,
) {
    val palette = LocalIntelliJColors.current
    val isDark = palette.isDark
    val theme = if (isDark) DarkSyntaxTheme else LightSyntaxTheme
    val background = diffLineBackground(line.kind, palette)
    val annotated =
        remember(line.text, extension, isDark, review) { highlightDiffLine(line.text, extension, theme, review) }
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
        modifier = modifier.fillMaxWidth().heightIn(min = Dimensions.lineHeightCode.dp).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineNumberCell(number = line.number)
        Box(
            modifier =
                Modifier
                    .width(Dimensions.splitterThickness.dp)
                    .height(Dimensions.lineHeightCode.dp)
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
        DiffLineText(line, styled, horizontalScroll, editing, review, Modifier.weight(1f))
    }
}

@Composable
private fun DiffLineText(
    line: DiffLine,
    text: AnnotatedString,
    scroll: DiskComparisonScroll,
    editing: DiffEditor?,
    review: DiffReview?,
    modifier: Modifier,
) {
    val number = line.number
    val editable = editing != null && review != null && number != null && line.kind != DiffKind.DELETE
    if (editable && editing.draft != null) {
        DiffLineField(editing, line, text, modifier)
        return
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val action =
        if (editable) {
            var column by remember(line) { mutableStateOf(0) }
            Modifier
                .pointerHoverIcon(PointerIcon.Text)
                .pointerInput(line, scroll) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val point = down.position.copy(x = down.position.x + scroll.offsetPx)
                        column = layout?.getOffsetForPosition(point) ?: 0
                    }
                }.clickable(onClickLabel = "Edit working tree line $number") {
                    editing.begin(review, number, column)
                }
        } else {
            Modifier
        }
    ComparisonCode(
        code = text.ifEmpty { AnnotatedString(" ") },
        scroll = scroll,
        index = number ?: 0,
        change = null,
        target = null,
        color = diffTextColor(line.kind, LocalIntelliJColors.current),
        fontSize = 14.sp,
        onTextLayout = { if (editable) layout = it },
        modifier =
            modifier
                .then(action)
                .then(scroll.input())
                .semantics { horizontalScrollAxisRange = scroll.axisRange }
                .padding(end = Spacing.sm.dp),
    )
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
