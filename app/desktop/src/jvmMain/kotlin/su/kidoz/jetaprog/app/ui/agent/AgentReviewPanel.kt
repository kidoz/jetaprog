package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.agent.WorkspaceChange
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_FINDINGS
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.panels.FileBadge
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Review scopes keep recorded agent decisions separate from read-only Git inspection. */
@Composable
internal fun AgentReviewPanel(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    files: List<ReviewFile>,
    checks: List<AgentCheck>,
    pendingAnnotation: ReviewAnnotationTarget? = null,
    modifier: Modifier = Modifier,
    switcher: AgentWorkspaceSwitcherState? = null,
    actions: AgentWorkspaceSwitcherActions? = null,
    startInDiff: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    Column(
        modifier.fillMaxWidth().padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ReviewScopeSegmentedBar(
                selectedScope = state.reviewScope,
                onSelect = { dispatch(AgentIntent.SetReviewScope(it)) },
                modifier = Modifier.weight(1f, fill = false).padding(end = Spacing.sm.dp),
            )
            IconActionButton(
                icon = Icons.Default.Close,
                label = "Close review",
                onClick = { dispatch(AgentIntent.HideReview) },
            )
        }
        var inspect by remember(state.workspacePath, state.activeRecordId) { mutableStateOf(startInDiff) }
        val focused = inspect && files.isNotEmpty()
        if (state.reviewScope == ReviewScope.AGENT) {
            ReviewToolbar(files, inspect, { inspect = it }, switcher, actions, state.workspacePath)
        }
        if (state.reviewScope == ReviewScope.AGENT && state.javaReviewWarnings.isNotEmpty()) {
            JavaReviewWarnings(state, dispatch)
        }
        AgentReviewFeedback(
            state = state,
            paths =
                if (state.reviewScope == ReviewScope.AGENT) {
                    (files.map { it.key } + state.javaReviewWarnings.keys).distinct()
                } else {
                    state.workspaceReview.files.map { it.path }
                },
            dispatch = dispatch,
            pendingAnnotation = pendingAnnotation,
        )
        if (state.reviewScope == ReviewScope.AGENT) {
            if (files.isEmpty()) {
                if (state.javaReviewWarnings.isEmpty()) {
                    ReviewText(
                        "No agent-reported changes. Check Workspace changes for other edits.",
                        colors.textSecondary,
                    )
                }
                AgentChecksSection(checks, state.workspacePath, owner = state.activeRecordId, dispatch = dispatch)
            }
            val diffs = remember(state.turns) { state.latestDiffs() }
            val comparisons =
                remember(files, diffs, state.reviewContents, state.reviewRevisions, state.reviewPending) {
                    files.associate { it.key to state.comparisons(it.key, diffs[it.key]) }
                }
            val ordered =
                if (focused) {
                    listOf(reviewFilePicker(state, files, dispatch))
                } else {
                    reviewNavigator(files, state.reviewTarget, comparisons)
                }
            ReviewCard(
                files = ordered,
                onRecheck = { dispatch(AgentIntent.RecheckRevert(it)) },
                onAccept = { dispatch(AgentIntent.AcceptReviewFile(it)) },
                onDismiss = { dispatch(AgentIntent.DismissReviewFile(it)) },
                onClose = { dispatch(AgentIntent.HideReview) },
                showHeader = false,
                focused = focused,
                onOpen = { path ->
                    state.turns
                        .filterIsInstance<Turn.Agent>()
                        .flatMap { it.blocks }
                        .filterIsInstance<Block.Diff>()
                        .firstOrNull { it.absolutePath == path }
                        ?.let { dispatch(AgentIntent.OpenDiff(it.id)) }
                        ?: dispatch(AgentIntent.OpenFileLocation(path))
                },
                revisionActions = { file ->
                    if (focused) {
                        RecordedFilePreview(state, file.key, diffs[file.key], comparisons[file.key].orEmpty(), dispatch)
                    }
                    if (file.pendingBlockIds.isNotEmpty()) {
                        RevisionActions(
                            file.key,
                            comparisons[file.key].orEmpty(),
                            state.reviewRevisions[file.key]?.kept != null,
                        )
                    }
                },
                fileHunks = state.reviewFileHunks,
                onKeepHunk = { path, hunkIndex -> dispatch(AgentIntent.KeepReviewHunk(path, hunkIndex)) },
                onRevertHunk = { path, hunkIndex -> dispatch(AgentIntent.RevertReviewHunk(path, hunkIndex)) },
                verification = {
                    AgentChecksSection(
                        checks,
                        state.workspacePath,
                        owner = state.activeRecordId,
                        dispatch = dispatch,
                        showOutputLabel = true,
                    )
                    ReviewEvidence(state, checks, dispatch)
                    // Batch decisions validate the whole pending set. Never include a hidden file.
                    if (!focused && !state.isStreaming &&
                        files.count { it.statusLabel == null } == ordered.count { it.statusLabel == null }
                    ) {
                        ReviewBatchActions(ordered, dispatch)
                    }
                },
            )
        } else {
            WorkspaceReview(state, dispatch, files, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun JavaReviewWarnings(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    ReviewText("Java compatibility · pending file snapshots may include earlier issues.", colors.textSecondary)
    val root = state.workspacePath.replace('\\', '/').trimEnd('/') + "/"
    state.javaReviewWarnings.forEach { (absolute, warning) ->
        val path = absolute.replace('\\', '/').removePrefix(root)
        ReviewText(path, colors.textPrimary)
        state.javaReviewPages[absolute]?.let { page ->
            JavaFindingPager(page, path, enabled = !state.isStreaming) {
                dispatch(AgentIntent.ShowJavaReviewPage(absolute, it))
            }
        }
        val findings = state.javaReviewFindings[absolute]
        if (findings == null) {
            ReviewText(warning, colors.warning)
        } else {
            JavaFindingRows(findings, path, enabled = !state.isStreaming) {
                dispatch(AgentIntent.OpenJavaReviewFinding(absolute, it))
            }
        }
        val feedback = "Use syntax and APIs compatible with this file's build level.\n$warning"
        val added = state.reviewComments.any { it.path == path && it.text == feedback }
        val preview = state.javaFixPreview?.takeIf { it.path == absolute }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            JavaFixSelector(
                locations = state.javaFixLocations[absolute].orEmpty(),
                selected = preview?.selectedOffsets.orEmpty(),
                enabled = !state.isStreaming,
                onSingle = { dispatch(AgentIntent.PreviewJavaFix(absolute, it)) },
                onBatch = { dispatch(AgentIntent.PreviewJavaFixes(absolute, it)) },
            )
            IntelliJButton(
                if (added) "Added to feedback" else "Add to feedback",
                enabled = !added,
                onClick = { dispatch(AgentIntent.AddReviewComment(path, "", feedback)) },
            )
        }
        if (preview != null) {
            JavaFixDetails(preview)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                if (preview.diffs.isNotEmpty()) {
                    IntelliJButton(
                        if (preview.fixCount == 1) "Apply fix" else "Apply ${preview.fixCount} fixes",
                        style = ButtonStyle.PRIMARY,
                        enabled = !state.isStreaming,
                        onClick = { dispatch(AgentIntent.ApplyJavaFix(preview.id)) },
                    )
                }
                IntelliJButton("Cancel", onClick = { dispatch(AgentIntent.CancelJavaFix(preview.id)) })
            }
        }
    }
}

/** Link each visible diagnostic to its source, independent of quick-fix availability. */
@Composable
internal fun JavaFindingRows(
    findings: JavaFindings,
    file: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onOpen: (Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Column(modifier) {
        ReviewText(findings.header, colors.warning)
        for (entry in findings.entries) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                    .semantics {
                        contentDescription =
                            "Open $file at line ${entry.line}, column ${entry.column}. ${entry.message}"
                    }.clickable(enabled = enabled, role = Role.Button) { onOpen(entry.offset) }
                    .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                    .padding(horizontal = Spacing.xs.dp, vertical = Spacing.xxs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text(
                    "${entry.line}:${entry.column}",
                    color = if (enabled) colors.accent else colors.textSecondary,
                    textDecoration = TextDecoration.Underline,
                    style = MaterialTheme.typography.bodySmall,
                )
                ReviewText(entry.message, colors.warning)
            }
        }
    }
}

/** Navigate the current file's findings even when none on this page offer a fix. */
@Composable
internal fun JavaFindingPager(
    page: JavaFindingPage,
    file: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onPage: (Int) -> Unit,
) {
    val first = (page.number - 1) * MAX_JAVA_FINDINGS + 1
    val last = minOf(first + MAX_JAVA_FINDINGS - 1, page.totalFindings)
    val range = if (first == last) "Finding $first" else "Findings $first–$last"
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Text(
            "$range of ${page.totalFindings}",
            modifier = Modifier.weight(1f),
            color = LocalIntelliJColors.current.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
        IconActionButton(
            Icons.Default.ChevronLeft,
            "Previous Java findings for $file",
            onClick = { onPage(page.number - 1) },
            enabled = enabled && page.number > 1,
        )
        IconActionButton(
            Icons.Default.ChevronRight,
            "Next Java findings for $file",
            onClick = { onPage(page.number + 1) },
            enabled = enabled && last < page.totalFindings,
        )
    }
}

/** Shared by the approval card and the pending file review, inside their action rows. */
@Composable
internal fun JavaFixSelector(
    locations: Map<Int, String>,
    selected: Set<Int>,
    enabled: Boolean = true,
    onSingle: (Int) -> Unit,
    onBatch: (Set<Int>) -> Unit,
) {
    if (selected.isEmpty() && locations.size > 1) {
        IntelliJButton("Preview fixes together", enabled = enabled, onClick = { onBatch(locations.keys) })
    }
    for ((offset, location) in locations) {
        if (selected.isEmpty()) {
            IntelliJButton("Preview fix at $location", enabled = enabled, onClick = { onSingle(offset) })
        } else {
            IntelliJCheckbox(
                label = location,
                accessibleLabel = "Include fix at $location",
                checked = offset in selected,
                enabled = enabled && (offset !in selected || selected.size > 1),
                onCheckedChange = { checked -> onBatch(if (checked) selected + offset else selected - offset) },
            )
        }
    }
}

@Composable
internal fun JavaFixDetails(preview: JavaFixPreview) {
    val colors = LocalIntelliJColors.current
    ReviewText(preview.title)
    for (diff in preview.diffs) {
        if (preview.selectedOffsets.isNotEmpty()) ReviewText(diff.labels.joinToString("\n"), colors.textSecondary)
        SelectionContainer {
            Column(Modifier.fillMaxWidth()) {
                for ((added, code) in listOf(false to diff.before, true to diff.after)) {
                    Text(
                        text = code.prependIndent(if (added) "+ " else "- "),
                        color = if (added) colors.diffAddedText else colors.diffRemovedText,
                        fontFamily = JetaProgFonts.codeFont,
                        style = MaterialTheme.typography.bodySmall,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .background(if (added) colors.diffAddedBackground else colors.diffRemovedBackground)
                                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    )
                }
            }
        }
    }
    preview.remainingWarning?.let { ReviewText("Remaining findings\n$it", colors.warning) }
}

@Composable
private fun ReviewScopeSegmentedBar(
    selectedScope: ReviewScope,
    onSelect: (ReviewScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val containerShape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Row(
        modifier =
            modifier
                .clip(containerShape)
                .background(colors.surface)
                .border(Dimensions.dividerThickness.dp, colors.divider, containerShape)
                .padding(Spacing.xxs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
    ) {
        ReviewScope.entries.forEach { scope ->
            val active = selectedScope == scope
            val label = if (scope == ReviewScope.AGENT) "Agent changes" else "Workspace changes"
            val tabShape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
            Box(
                modifier =
                    Modifier
                        .heightIn(min = Dimensions.chipHeight.dp)
                        .agentFocusRing(tabShape)
                        .clip(tabShape)
                        .background(if (active) colors.treeSelectionBackground else Color.Transparent)
                        .semantics {
                            selected = active
                            role = Role.Tab
                        }.clickable(role = Role.Tab) { onSelect(scope) }
                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (active) colors.textPrimary else colors.textSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceReview(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    agentFiles: List<ReviewFile>,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    val review = state.workspaceReview
    val root = state.workspacePath.trimEnd('/', '\\') + "/"
    val agentPaths = agentFiles.map { it.key.replace('\\', '/').removePrefix(root.replace('\\', '/')) }.toSet()
    val listState = rememberLazyListState()
    var annotationRevealSeq by remember(review.previewPath) { mutableStateOf(0) }
    LaunchedEffect(review.previewPath, review.preview, annotationRevealSeq) {
        if (review.previewPath != null) {
            listState.animateScrollToItem(
                index = review.files.size + 1,
                scrollOffset = if (annotationRevealSeq > 0) Int.MAX_VALUE / 2 else 0,
            )
        }
    }
    Box(modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().padding(end = Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                    ReviewText(
                        "Git snapshot · staged, unstaged, and untracked. Excludes ignored and committed changes.",
                        colors.textSecondary,
                    )
                    ReviewText("Read-only · file-level evidence can include mixed edits.", colors.textMuted)
                    if (review.preExistingPaths == null) {
                        ReviewText(
                            "Starting state unavailable. Unreported changes have unknown origin.",
                            colors.warning,
                        )
                    }
                    if (state.hasUnsavedEdits) {
                        ReviewText(
                            "Unsaved editor changes are not included in this disk snapshot.",
                            colors.warning,
                        )
                    }
                    if (state.isStreaming || (review.revision != null && review.revision != state.workspaceRevision)) {
                        ReviewText("Workspace may have changed. Refresh before reviewing the result.", colors.warning)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        IntelliJButton(
                            "Refresh",
                            icon = Icons.Default.Refresh,
                            onClick = { dispatch(AgentIntent.RefreshWorkspaceReview) },
                            enabled = !review.loading,
                        )
                        if (review.revision != null && review.error == null) {
                            StatusChip(
                                text = "${review.files.size} ${if (review.files.size == 1) "file" else "files"}",
                                tone = StatusTone.NEUTRAL,
                            )
                        }
                    }
                    when {
                        review.loading -> {
                            ReviewText("Loading workspace review…", colors.textSecondary)
                        }

                        review.error != null -> {
                            ReviewText(review.error, colors.error)
                        }

                        review.revision == null -> {
                            ReviewText(
                                "Refresh to inspect workspace changes.",
                                colors.textSecondary,
                            )
                        }

                        review.files.isEmpty() -> {
                            ReviewText("No local Git changes.", colors.textSecondary)
                        }
                    }
                }
            }
            items(review.files, key = { it.path }) { file ->
                val commentCount =
                    state.reviewComments.count {
                        !it.resolved &&
                            sameReviewPath(
                                it.path,
                                file.path,
                                state.workspacePath,
                            )
                    }
                WorkspaceFileRow(
                    file = file,
                    origin = workspaceChangeOrigin(file, review.preExistingPaths, agentPaths),
                    active = review.previewPath == file.path,
                    commentCount = commentCount,
                    onInspect = { dispatch(AgentIntent.PreviewWorkspaceChange(file.path)) },
                    onOpenInEditor = { dispatch(AgentIntent.OpenFileLocation(file.path)) },
                )
            }
            if (review.previewPath != null) {
                item {
                    val previewShape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(previewShape)
                                .background(colors.toolCardBackground)
                                .border(Dimensions.dividerThickness.dp, colors.agentCardBorder, previewShape)
                                .padding(Spacing.sm.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        ReviewText("Preview · ${review.previewPath}", colors.textPrimary)
                        when {
                            review.loading -> {
                                ReviewText("Loading preview…", colors.textSecondary)
                            }

                            review.error != null -> {
                                ReviewText(review.error, colors.error)
                            }

                            else -> {
                                review.preview?.let { previewText ->
                                    WorkspacePreview(
                                        path = review.previewPath,
                                        preview = previewText,
                                        workspacePath = state.workspacePath,
                                        comments = state.reviewComments,
                                        dispatch = dispatch,
                                        onSelectionOpened = { annotationRevealSeq += 1 },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun WorkspaceFileRow(
    file: WorkspaceChange,
    origin: String,
    active: Boolean,
    commentCount: Int,
    onInspect: () -> Unit,
    onOpenInEditor: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val fileName = file.path.substringAfterLast('/')
    val (codeBadge, codeTone) = workspaceCodeBadge(file)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    if (active) colors.treeSelectionBackground.copy(alpha = 0.35f) else colors.toolCardBackground,
                ).border(
                    Dimensions.dividerThickness.dp,
                    if (active) colors.accent else colors.divider,
                    shape,
                ).padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            FileBadge(fileName)
            SelectionContainer(Modifier.weight(1f)) {
                Text(
                    text = file.path,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (commentCount > 0) {
                StatusChip(
                    text = "$commentCount ${if (commentCount == 1) "note" else "notes"}",
                    tone = StatusTone.ACCENT,
                    fontSize = 10.sp,
                )
            }
            StatusChip(text = codeBadge, tone = codeTone, fontSize = 10.sp)
            IconActionButton(
                icon = Icons.AutoMirrored.Filled.OpenInNew,
                label = "Open ${file.path} in editor",
                onClick = onOpenInEditor,
            )
            IconActionButton(
                icon = Icons.Default.Visibility,
                label = "Inspect ${file.path}",
                tint = if (active) colors.accent else colors.textSecondary,
                onClick = onInspect,
            )
        }
        file.originalPath?.let {
            ReviewText("Renamed/copied from $it", colors.textMuted)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            Text(workspaceStatusLabel(file), color = colors.textSecondary, fontSize = 11.sp)
            Text(origin, color = colors.textMuted, fontSize = 11.sp)
        }
    }
}

private fun workspaceCodeBadge(file: WorkspaceChange): Pair<String, StatusTone> {
    if (file.index == '?') return "?" to StatusTone.ACCENT
    val pair = "${file.index}${file.workingTree}"
    if (pair in setOf("DD", "AU", "UD", "UA", "DU", "AA", "UU")) return "!" to StatusTone.WARNING
    val primary = if (file.workingTree != ' ') file.workingTree else file.index
    return when (primary) {
        'A' -> "A" to StatusTone.SUCCESS
        'D' -> "D" to StatusTone.ERROR
        'R', 'C' -> primary.toString() to StatusTone.ACCENT
        else -> primary.toString() to StatusTone.WARNING
    }
}

@Composable
internal fun WorkspacePreview(
    path: String,
    preview: String,
    workspacePath: String,
    comments: List<ReviewComment>,
    dispatch: (AgentIntent) -> Unit,
    scope: ReviewScope = ReviewScope.WORKSPACE,
    fullText: Boolean = false,
    onSelectionOpened: () -> Unit = {},
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val parsedLines =
        remember(preview, fullText) {
            if (fullText) {
                preview.removeSuffix("\n").lines().mapIndexed { index, text ->
                    PreviewDiffLine(index, text, PreviewLineKind.CONTENT, newLine = index + 1)
                }
            } else {
                parseWorkspacePreviewLines(preview)
            }
        }
    val annotatableLines = remember(parsedLines) { parsedLines.mapNotNull { it.newLine }.distinct().sorted() }
    val fileComments =
        remember(comments, path, workspacePath, scope) {
            comments.filter {
                it.scope == scope && !it.resolved && !it.needsRecheck &&
                    sameReviewPath(it.path, path, workspacePath)
            }
        }
    val lineCommentCounts =
        remember(fileComments, parsedLines) {
            buildMap<Int, Int> {
                fileComments.forEach { item ->
                    val range = parseReviewLineRange(item.lines)
                    range?.takeIf { it.last - it.first < parsedLines.size }?.forEach { lineNumber ->
                        put(lineNumber, (get(lineNumber) ?: 0) + 1)
                    }
                }
            }
        }
    var anchorLine by remember(path, preview) { mutableStateOf<Int?>(null) }
    var endLine by remember(path, preview) { mutableStateOf<Int?>(null) }
    var draftComment by remember(path, preview) { mutableStateOf("") }
    var shiftPressed by remember(path, preview) { mutableStateOf(false) }

    val anchor = anchorLine
    val end = endLine
    val selectedRange =
        if (anchor != null && end != null) {
            minOf(anchor, end)..maxOf(anchor, end)
        } else {
            null
        }
    LaunchedEffect(selectedRange != null) {
        if (selectedRange != null) onSelectionOpened()
    }
    val nextAnnotatableLine =
        selectedRange?.let { range -> annotatableLines.firstOrNull { it > range.last } }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (annotatableLines.isNotEmpty() && selectedRange == null) {
            Text(
                text = "Click a line to comment · extend the selection to cover a range",
                color = colors.textMuted,
                fontSize = 11.sp,
            )
        }
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = Dimensions.popupCompletionMaxHeight.dp)
                    .clip(shape)
                    .background(colors.codeBlockBackground)
                    .border(Dimensions.dividerThickness.dp, colors.divider, shape),
        ) {
            val viewportWidth = maxWidth
            Column(
                modifier =
                    Modifier
                        .pointerInput(path, preview) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    shiftPressed = event.keyboardModifiers.isShiftPressed
                                }
                            }
                        }.verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .width(IntrinsicSize.Max)
                        .widthIn(min = viewportWidth)
                        .padding(vertical = Spacing.xs.dp),
            ) {
                parsedLines.forEach { line ->
                    val lineNumber = line.newLine
                    val isSelected = lineNumber != null && selectedRange != null && lineNumber in selectedRange
                    val commentCount = lineNumber?.let { lineCommentCounts[it] ?: 0 } ?: 0
                    WorkspacePreviewLineRow(
                        path = path,
                        line = line,
                        selected = isSelected,
                        commentCount = commentCount,
                        onSelectLine = { clicked ->
                            if (shiftPressed && anchorLine != null) {
                                endLine = clicked
                            } else if (anchorLine == clicked && endLine == clicked) {
                                anchorLine = null
                                endLine = null
                            } else {
                                anchorLine = clicked
                                endLine = clicked
                            }
                        },
                    )
                }
            }
        }
        selectedRange?.let { range ->
            InlineAnnotationComposer(
                path = path,
                range = range,
                draft = draftComment,
                onDraftChange = { draftComment = it },
                canExtend = nextAnnotatableLine != null,
                onExtendRange = {
                    nextAnnotatableLine?.let { next ->
                        anchorLine = range.first
                        endLine = next
                    }
                },
                onOpenLine = { dispatch(AgentIntent.OpenFileLocation(path, range.first)) },
                onSave = {
                    val text = draftComment.trim()
                    if (text.isNotEmpty()) {
                        dispatch(
                            AgentIntent.AddReviewComment(
                                path = path,
                                lines = formatReviewLineRange(range.first, range.last),
                                text = text,
                            ),
                        )
                        draftComment = ""
                        anchorLine = null
                        endLine = null
                    }
                },
                onClose = {
                    anchorLine = null
                    endLine = null
                },
                showPreviewCta = comments.any { !it.needsRecheck && !it.resolved },
                onPreviewInComposer = { dispatch(AgentIntent.ComposeReviewFeedback) },
            )
        }
        if (fileComments.isNotEmpty()) {
            PinnedPreviewComments(
                comments = fileComments,
                onSelectRange = { range ->
                    anchorLine = range.first
                    endLine = range.last
                },
                onRemove = { id -> dispatch(AgentIntent.RemoveReviewComment(id)) },
            )
        }
    }
}

@Composable
private fun WorkspacePreviewLineRow(
    path: String,
    line: PreviewDiffLine,
    selected: Boolean,
    commentCount: Int,
    onSelectLine: (Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val (baseBg, fg) =
        when (line.kind) {
            PreviewLineKind.META -> Color.Transparent to colors.textMuted
            PreviewLineKind.HUNK -> colors.accentSubtle.copy(alpha = 0.25f) to colors.accent
            PreviewLineKind.ADDED -> colors.diffAddedBackground to colors.diffAddedText
            PreviewLineKind.REMOVED -> colors.diffRemovedBackground to colors.diffRemovedText
            PreviewLineKind.CONTEXT, PreviewLineKind.CONTENT -> Color.Transparent to colors.textPrimary
        }
    val rowBg =
        when {
            selected -> colors.treeSelectionBackground
            hovered && line.newLine != null -> colors.accentSubtle.copy(alpha = 0.20f)
            else -> baseBg
        }
    val gutterLabel = (line.newLine ?: line.oldLine)?.toString().orEmpty()
    val rowModifier =
        Modifier
            .fillMaxWidth()
            .background(rowBg)
            .hoverable(interaction)
            .let { base ->
                val targetLine = line.newLine
                if (targetLine != null) {
                    base
                        .semantics {
                            contentDescription = "Annotate $path:$targetLine"
                            this.selected = selected
                            role = Role.Button
                        }.clickable(role = Role.Button) { onSelectLine(targetLine) }
                } else {
                    base
                }
            }.padding(end = Spacing.sm.dp, top = Spacing.xxs.dp, bottom = Spacing.xxs.dp)

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .width(2.dp)
                    .height(16.dp)
                    .background(
                        when {
                            selected -> colors.accent
                            commentCount > 0 -> colors.accent.copy(alpha = 0.6f)
                            else -> Color.Transparent
                        },
                    ),
        )
        Row(
            modifier = Modifier.width(46.dp).padding(start = Spacing.xs.dp, end = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            if (commentCount > 0) {
                // A note marker in the gutter: present before the hover affordance so saved
                // comments stay visible without pointing at the line.
                Box(
                    modifier =
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors.accent),
                )
            } else if (line.newLine != null && (hovered || selected)) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(11.dp),
                )
            }
            Text(
                text = gutterLabel,
                color =
                    when {
                        selected || (hovered && line.newLine != null) -> colors.accent
                        line.kind == PreviewLineKind.REMOVED -> colors.textMuted
                        else -> colors.lineNumberForeground
                    },
                fontFamily = JetaProgFonts.codeFont,
                fontSize = 11.sp,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = line.text,
            color = fg,
            fontFamily = JetaProgFonts.codeFont,
            fontSize = 11.5.sp,
            softWrap = false,
        )
    }
}

@Composable
private fun InlineAnnotationComposer(
    path: String,
    range: IntRange,
    draft: String,
    onDraftChange: (String) -> Unit,
    canExtend: Boolean,
    onExtendRange: () -> Unit,
    onOpenLine: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    showPreviewCta: Boolean,
    onPreviewInComposer: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val fieldShape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    val rangeLabel = formatReviewLineRange(range.first, range.last)
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surface)
                .border(Dimensions.dividerThickness.dp, colors.accent, shape)
                .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Text(
                text = "Annotate · $path:$rangeLabel",
                color = colors.accent,
                fontSize = 11.5.sp,
                fontFamily = JetaProgFonts.codeFont,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (canExtend) {
                Text(
                    text = "+1 line",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    modifier =
                        Modifier
                            .clip(fieldShape)
                            .background(colors.toolCardBackground)
                            .border(Dimensions.dividerThickness.dp, colors.divider, fieldShape)
                            .semantics {
                                contentDescription = "Extend selection to next line"
                                role = Role.Button
                            }.clickable(role = Role.Button, onClick = onExtendRange)
                            .padding(horizontal = Spacing.xs.dp + 2.dp, vertical = 2.dp),
                )
            }
            IconActionButton(
                icon = Icons.AutoMirrored.Filled.OpenInNew,
                label = "Open $path:${range.first} in editor",
                onClick = onOpenLine,
            )
            IconActionButton(
                icon = Icons.Default.Close,
                label = "Cancel annotation",
                onClick = onClose,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(fieldShape)
                    .background(colors.inputBackground)
                    .border(Dimensions.dividerThickness.dp, colors.inputBorder, fieldShape)
                    .padding(Spacing.sm.dp),
        ) {
            if (draft.isEmpty()) {
                Text(
                    text = "Add review comment… (Ctrl/Cmd+Enter to save)",
                    color = colors.inputPlaceholder,
                    fontSize = 11.5.sp,
                )
            }
            @Suppress("DEPRECATION")
            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                textStyle =
                    MaterialTheme.typography.bodySmall.copy(
                        color = colors.textPrimary,
                        fontFamily = JetaProgFonts.codeFont,
                    ),
                cursorBrush = SolidColor(colors.accent),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 24.dp, max = 96.dp)
                        .focusRequester(field)
                        .semantics { contentDescription = "Inline review comment" }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when {
                                event.key == Key.Escape -> {
                                    onClose()
                                    true
                                }

                                (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                                    (event.isCtrlPressed || event.isMetaPressed) -> {
                                    if (draft.isNotBlank()) onSave()
                                    true
                                }

                                else -> {
                                    false
                                }
                            }
                        },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJButton(
                text = "Save comment",
                style = ButtonStyle.PRIMARY,
                enabled = draft.isNotBlank(),
                onClick = onSave,
            )
            if (showPreviewCta) {
                IntelliJButton(
                    text = "Preview in composer",
                    style = ButtonStyle.SECONDARY,
                    onClick = onPreviewInComposer,
                )
            }
        }
    }
}

@Composable
private fun PinnedPreviewComments(
    comments: List<ReviewComment>,
    onSelectRange: (IntRange) -> Unit,
    onRemove: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        comments.forEach { item ->
            val range = parseReviewLineRange(item.lines)
            val location = if (item.lines.isBlank()) item.path else "${item.path}:${item.lines}"
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(colors.surface)
                        .border(Dimensions.dividerThickness.dp, colors.divider, shape)
                        .then(
                            if (range != null) {
                                Modifier.clickable { onSelectRange(range) }
                            } else {
                                Modifier
                            },
                        ).padding(Spacing.sm.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .width(2.dp)
                            .height(28.dp)
                            .background(colors.accent),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
                ) {
                    Text(
                        text = location,
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.codeFont,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(item.text, color = colors.textPrimary, fontSize = 12.sp)
                }
                IconActionButton(
                    icon = Icons.Default.Close,
                    label = "Remove inline comment",
                    onClick = { onRemove(item.id) },
                )
            }
        }
    }
}

@Composable
private fun ReviewText(
    text: String,
    color: Color = LocalIntelliJColors.current.textPrimary,
) {
    Text(text, color = color, style = MaterialTheme.typography.bodySmall)
}

internal fun workspaceStatusLabel(file: WorkspaceChange): String {
    if (file.index == '?') return "Untracked"
    val status = "Staged: ${gitStatusLabel(file.index)} · Working tree: ${gitStatusLabel(file.workingTree)}"
    val conflict = "${file.index}${file.workingTree}" in setOf("DD", "AU", "UD", "UA", "DU", "AA", "UU")
    return if (conflict) "Conflict · $status" else status
}

private fun gitStatusLabel(code: Char): String =
    when (code) {
        ' ' -> "unchanged"
        'M' -> "modified"
        'A' -> "added"
        'D' -> "deleted"
        'R' -> "renamed"
        'C' -> "copied"
        'U' -> "conflicted"
        'T' -> "type changed"
        else -> "unknown ($code)"
    }

/** The summary and the draft always refer to the same attempt, including after a rerun. */
@Composable
private fun ReviewEvidence(
    state: AgentUiState,
    checks: List<AgentCheck>,
    dispatch: (AgentIntent) -> Unit,
) {
    val evidence = remember(checks) { summaryCheck(checks) } ?: return
    val command = evidence.tool.command?.takeIf { it.isNotBlank() } ?: return
    val colors = LocalIntelliJColors.current
    Text(
        command,
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (!state.isStreaming &&
        evidence.status in listOf(CheckStatus.STALE, CheckStatus.FAILED, CheckStatus.UNVERIFIED)
    ) {
        IntelliJButton("Draft rerun request", onClick = {
            val prefix =
                state.composerInput
                    .takeIf { it.isNotBlank() }
                    ?.plus("\n")
                    .orEmpty()
            dispatch(
                AgentIntent.SetComposerInput("${prefix}Please rerun this command and report the result:\n$command"),
            )
            dispatch(AgentIntent.HideReview)
        })
    }
}

/** Preview exact paths before a batch decision. Any change in scope cancels the preview. */
@Composable
private fun ReviewBatchActions(
    files: List<ReviewFile>,
    dispatch: (AgentIntent) -> Unit,
) {
    val pending = files.filter { it.pendingBlockIds.isNotEmpty() }
    if (pending.size < 2) return
    val colors = LocalIntelliJColors.current
    var keep by remember(pending) { mutableStateOf<Boolean?>(null) }
    val decision = keep
    if (decision == null) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJButton("Keep ${pending.size} files…", onClick = { keep = true })
            if (pending.none { it.conflict != null }) {
                IntelliJButton("Revert ${pending.size} files…", onClick = { keep = false })
            }
        }
        return
    }
    Text(
        if (decision) {
            "Mark all pending edits in these files reviewed. No files will be written."
        } else {
            "Restore all pending edits in these files. Newly created files may be deleted. Conflicts will be skipped."
        },
        color = if (decision) colors.textPrimary else colors.warning,
        style = MaterialTheme.typography.bodySmall,
    )
    SelectionContainer {
        Text(
            pending.joinToString("\n") { it.key },
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        IntelliJButton("Cancel", onClick = { keep = null })
        IntelliJButton(
            if (decision) "Confirm keep" else "Confirm revert",
            style = if (decision) ButtonStyle.PRIMARY else ButtonStyle.DANGER,
            onClick = {
                keep = null
                dispatch(AgentIntent.DecideReviewedFiles(pending.associate { it.key to it.pendingBlockIds }, decision))
            },
        )
    }
}
