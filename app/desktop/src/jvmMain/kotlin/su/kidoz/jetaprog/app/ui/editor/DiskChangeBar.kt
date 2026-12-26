package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialogWithNotice
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.panels.DiffKind
import su.kidoz.jetaprog.app.ui.panels.DiffLine
import su.kidoz.jetaprog.app.ui.panels.DiffNavigation
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorTab
import java.awt.datatransfer.StringSelection

@Composable
internal fun DiskChangeBar(
    tab: EditorTab,
    version: Int,
    local: String,
    onIntent: (EditorIntent) -> Unit,
    focusEditor: () -> Unit,
) {
    val change = tab.diskChange ?: return
    val colors = LocalIntelliJColors.current
    var comparing by remember(tab.uri) { mutableStateOf(false) }
    FlowRow(
        Modifier
            .fillMaxWidth()
            .background(colors.warningMuted)
            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "File changed on disk · Local text kept",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = colors.textPrimary,
        )
        IntelliJButton("Compare", { comparing = true })
    }
    if (!comparing) return
    // A second watcher event refreshes the comparison and revokes any open discard prompt.
    key(change, version, tab.replacementPreview, local) {
        DiskComparison(
            name = tab.name,
            filePath = tab.uri.value.filePath(),
            local = local,
            disk = change.content,
            draft = tab.replacementPreview != null,
            reload = {
                comparing = false
                onIntent(EditorIntent.ReloadComparedFile(tab.uri, version, tab.replacementPreview, change))
                focusEditor()
            },
            keep = {
                comparing = false
                focusEditor()
            },
        )
    }
}

@Composable
internal fun DiskComparisonTitle(
    name: String,
    actions: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val title = "Compare · $name"
            val width = rememberTextMeasurer().measure(title, LocalTextStyle.current, softWrap = false).size.width
            val compact = width > constraints.maxWidth
            val separator = name.lastIndexOfAny(charArrayOf('/', '\\'))
            val display = if (compact && separator >= 0) "Compare · …${name.substring(separator)}" else title
            ToolWindowTooltip(name, enabled = compact) {
                Text(
                    display,
                    color = LocalIntelliJColors.current.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DiskComparison(
    name: String,
    local: String,
    disk: String,
    draft: Boolean,
    reload: () -> Unit,
    keep: () -> Unit,
    saveCopy: (() -> Unit)? = null,
    filePath: String = name,
    reloadMessage: String? = null,
) {
    val colors = LocalIntelliJColors.current
    val large = local.length.toLong() + disk.length > SYNC_COMPARISON_LIMIT
    var diff by remember(local, disk) {
        mutableStateOf(
            if (large) null else compareDiskText(local, disk),
        )
    }
    LaunchedEffect(local, disk) {
        if (diff == null) {
            diff = withContext(Dispatchers.Default) { compareDiskText(local, disk) { ensureActive() } }
        }
    }
    val result = diff
    val search = remember(name) { DiskSearch() }
    var showWhitespace by remember(name) { mutableStateOf(false) }
    var wrap by remember(name) { mutableStateOf(true) }
    val horizontal = remember(result, wrap, showWhitespace) { if (wrap) null else DiskComparisonScroll() }
    val blocks = if (showWhitespace) result?.whitespaceBlocks.orEmpty() else result?.blocks.orEmpty()
    val matches = rememberDiskMatches(result, search, large, showWhitespace)
    val target = matches?.target
    val ranges = if (showWhitespace) result?.whitespaceFolds.orEmpty() else result?.folds.orEmpty()
    var restoreDifference by remember(result, blocks) { mutableStateOf<Int?>(null) }
    var collapse by remember(name) { mutableStateOf(false) }
    var folds by remember(result, ranges, collapse) {
        mutableStateOf(if (collapse) ranges.map(::DiskFold) else emptyList())
    }
    // Reveal on search navigation. An explicit reset must be able to hide the current hit again.
    val targetSection = target?.hit?.let { folds.sectionAt(it.row) }
    val reveal = remember(target, collapse, ranges) { if (target?.keepFolded == true) null else targetSection }
    val foldedLine =
        if (targetSection != null && reveal == null && result != null) {
            // Aligned rows can have different gutter numbers after an insertion or deletion.
            val hit = target.hit
            val pane = if (hit.disk) result.disk else result.editor
            pane[hit.row].number
        } else {
            null
        }
    val rowCount = result?.editor?.size ?: 0
    val foldedRows = remember(rowCount, folds) { DiskRows(rowCount, folds) }
    val rows = remember(foldedRows, reveal) { if (reveal == null) foldedRows else DiskRows(rowCount, folds - reveal) }
    val visibleBlocks = remember(blocks, rows) { rows.blockItems(blocks) }
    val list = key(result) { rememberLazyListState(initialFirstVisibleItemIndex = visibleBlocks.firstOrNull() ?: 0) }
    LaunchedEffect(target, list, collapse) {
        if (target?.keepFolded == true) return@LaunchedEffect
        val row = target?.hit?.row ?: return@LaunchedEffect
        if (list.layoutInfo.visibleItemsInfo.none { it.key == row }) list.scrollToItem(rows.item(row))
    }
    LaunchedEffect(result, showWhitespace) {
        if (showWhitespace && result?.lineEndingsOnly == true && matches?.target == null) {
            list.scrollToItem(visibleBlocks.first())
        }
    }
    var focusFold by remember(target) { mutableStateOf(target?.keepFolded == true) }
    var matchFoldFocused by remember(target, rows) { mutableStateOf(false) }
    val navigation = remember(list, blocks, rows) { DiffNavigation(list, visibleBlocks) }
    LaunchedEffect(navigation, restoreDifference, target) {
        val index = restoreDifference ?: return@LaunchedEffect
        if (target == null && index in blocks.indices) navigation.select(index)
        restoreDifference = null
    }
    val scope = rememberCoroutineScope()
    var previousPosition by remember(list, matches, collapse, wrap, showWhitespace) {
        mutableStateOf<DiskReviewPosition?>(null)
    }
    val backShortcut = diskBackShortcut(multipleChanges = blocks.size > 1)
    val activeBack = backShortcut.takeIf { previousPosition != null }
    val groups = remember(matches, folds) { matches?.let { DiskFoldNavigation(it, folds) } }?.takeIf { it.available }

    var pickerOpen by remember(groups) { mutableStateOf(false) }

    fun locate(row: Int) {
        // Leaving a temporary reveal can change the destination index above or below the viewport.
        list.locateFold(rows, row, horizontal, foldedRows)?.let { previousPosition = it }
    }

    val returnToPosition: (() -> Unit)? =
        previousPosition?.let { position ->
            {
                search.field.requestFocus()
                focusFold = false
                previousPosition = null
                scope.launch {
                    list.scrollToItem(rows.item(position.row), position.offset)
                    horizontal?.scrollTo(position.horizontal)
                }
            }
        }
    val move: (Int) -> Unit = { step ->
        scope.launch {
            navigation.move(step)
            blocks.getOrNull(navigation.current)?.let { horizontal?.reveal(it) }
        }
    }
    val board = LocalClipboard.current

    // Resolve the clipboard outside the dialog so both copy actions use the host's clipboard.
    suspend fun copyText(text: String): Boolean =
        try {
            board.setClipEntry(ClipEntry(StringSelection(text)))
            true
        } catch (_: IllegalStateException) {
            false
        }

    var copyStatus by remember(filePath, local, disk) { mutableStateOf<LocalCopyStatus?>(null) }
    var copyJob by remember { mutableStateOf<Job?>(null) }

    fun copyLocal() {
        copyJob?.cancel()
        copyJob =
            scope.launch {
                if (copyText(local)) {
                    copyStatus = LocalCopyStatus.COPIED
                    delay(COPY_CONFIRMATION_MS)
                    copyStatus = null
                } else {
                    copyStatus = LocalCopyStatus.BUSY
                }
            }
    }

    var confirming by remember(filePath, local, disk) { mutableStateOf(false) }
    if (confirming) {
        val loss = if (draft) "the draft and any unsaved edits" else "your editor contents"
        ConfirmationDialogWithNotice(
            title = "Reload from disk?",
            message = reloadMessage ?: "Reloading $name discards $loss and clears undo history.",
            confirmLabel = "Reload from disk",
            onDismiss = { confirming = false },
            onConfirm = reload,
        ) {
            if (copyStatus == LocalCopyStatus.BUSY) ReloadCopyWarning()
        }
        return
    }

    IntelliJDialog(
        onDismissRequest = keep,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogSettingsWidth.dp,
    ) {
        val safe = remember { FocusRequester() }
        LaunchedEffect(Unit) { safe.requestFocus() }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(Spacing.lg.dp)
                .onKeyEvent { event ->
                    // Let the focused control handle its own editing keys first.
                    if (returnToPosition != null && event.type == KeyEventType.KeyDown &&
                        backShortcut?.matches(event) == true
                    ) {
                        returnToPosition()
                        true
                    } else {
                        false
                    }
                }.onPreviewKeyEvent { event ->
                    val direction = FoldDirection.entries.firstOrNull { it.shortcut.matches(event) }
                    when {
                        groups != null && foldPickerKey != activeBack && foldPickerKey.matches(event) -> {
                            if (event.type == KeyEventType.KeyDown) pickerOpen = true
                            true
                        }

                        direction != null && groups != null && direction.shortcut != activeBack -> {
                            if (event.type == KeyEventType.KeyDown) locate(groups.move(direction))
                            true
                        }

                        search.handleKey(event, matches, safe) -> {
                            if (foldedLine != null && event.key == Key.F3 && event.type == KeyEventType.KeyDown) {
                                search.field.requestFocus()
                            }
                            true
                        }

                        event.isCtrlPressed || event.isAltPressed || event.isMetaPressed -> {
                            false
                        }

                        event.key == Key.F7 && blocks.size > 1 -> {
                            if (event.type == KeyEventType.KeyDown) move(if (event.isShiftPressed) -1 else 1)
                            true
                        }

                        else -> {
                            !search.focused && horizontal?.handleKey(event) == true
                        }
                    }
                },
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            DiskComparisonTitle(name) {
                if (search.query == null) {
                    IntelliJButton("Find", search::open, icon = Icons.Filled.Search)
                } else if (groups != null && result != null) {
                    DiskFoldPicker(
                        groups,
                        result,
                        filePath,
                        activeBack,
                        pickerOpen,
                        { pickerOpen = it },
                        ::copyText,
                        ::locate,
                    )
                }
            }
            DiskSearchBar(
                search,
                matches,
                safe,
                foldedLine = foldedLine,
                onReturn = returnToPosition,
                backShortcut = backShortcut,
            ) {
                if (target != null) {
                    list.locateFold(rows, target.hit.row, horizontal)?.let { previousPosition = it }
                    focusFold = true
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ComparisonSummary(result, blocks, navigation.current, move)
                if (!showWhitespace && result?.hasEndingChanges == true && !result.lineEndingsOnly) {
                    Text("Line endings differ", color = colors.textSecondary)
                } else if (horizontal != null && horizontal.limit > 0) {
                    Text(
                        "Shift+Left/Right to scroll · Home/End",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
                    if (ranges.isNotEmpty()) {
                        IntelliJCheckbox(collapse, {
                            restoreDifference = navigation.current
                            collapse = it
                            matches?.reveal()
                        }, label = "Collapse unchanged lines")
                    }
                    IntelliJCheckbox(wrap, {
                        wrap = it
                        matches?.reveal()
                    }, label = "Wrap lines")
                    IntelliJCheckbox(showWhitespace, {
                        showWhitespace = it
                        matches?.reveal()
                    }, label = "Show whitespace")
                }
            }
            DiskComparisonHeadings(
                draft,
                returnShortcut =
                    if (matchFoldFocused && returnToPosition != null) {
                        backShortcut?.toDisplayString(DefaultKeymap.isMac)
                    } else {
                        null
                    },
            )
            if (result != null) {
                val gutter = comparisonGutterWidth(result.editor.size)
                val current = navigation.current
                val start = blocks.getOrNull(current) ?: -1
                val end = blocks.getOrNull(current + 1) ?: result.editor.size
                Column(Modifier.weight(1f, fill = false)) {
                    LazyColumn(
                        modifier =
                            Modifier
                                .weight(1f, fill = false)
                                .heightIn(max = Dimensions.dialogFilePickerListHeight.dp)
                                .then(horizontal?.input() ?: Modifier),
                        state = list,
                    ) {
                        items(rows.size, key = rows::key) { item ->
                            val section = rows.header(item)
                            if (section != null) {
                                val marked = section == targetSection
                                DiskFoldButton(
                                    section,
                                    hasCurrentMatch = marked,
                                    hiddenMatches = matches?.countIn(section.hidden) ?: 0,
                                    onFocusChange = { if (marked) matchFoldFocused = it },
                                    onArrival = if (marked && focusFold) ({ focusFold = false }) else null,
                                ) { next ->
                                    if (section.canReset && next.hidden == section.section) {
                                        val currentItem = visibleBlocks.getOrNull(navigation.current)
                                        if (list.layoutInfo.visibleItemsInfo.any { it.index == currentItem }) {
                                            restoreDifference = navigation.current
                                        }
                                    }
                                    list.keepFoldVisible(item, section, next)
                                    folds = folds.map { if (it == section) next else it }
                                    // An exposed match can still be below the viewport in a long section.
                                    if (marked && target.hit.row !in next.hidden) matches.reveal()
                                }
                            } else {
                                val index = rows.row(item)
                                ComparisonRow(
                                    result,
                                    index,
                                    start >= 0 && index in start until end,
                                    gutter,
                                    showWhitespace,
                                    horizontal,
                                    matches,
                                )
                            }
                        }
                    }
                    if (horizontal != null) ComparisonScrollBar(horizontal)
                }
            }
            Text(
                if (saveCopy != null) {
                    "Save the editor version under a new name to keep both files. Reload replaces the editor text."
                } else if (draft) {
                    "Copy includes the draft. To save it separately, use Save As."
                } else {
                    "Copy the full editor text before reloading, or keep editing and use Save As."
                },
                color = colors.textSecondary,
            )
            ComparisonActions(copyStatus, ::copyLocal) {
                IntelliJButton("Reload…", { confirming = true })
                if (saveCopy == null) {
                    IntelliJButton("Keep editing", keep, Modifier.focusRequester(safe), style = ButtonStyle.PRIMARY)
                } else {
                    IntelliJButton("Back", keep, Modifier.focusRequester(safe))
                    IntelliJButton(
                        if (draft) "Save draft as…" else "Save copy as…",
                        saveCopy,
                        style = ButtonStyle.PRIMARY,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReloadCopyWarning() {
    val colors = LocalIntelliJColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.warningMuted, RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
            .padding(Spacing.md.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(Icons.Filled.Warning, null, Modifier.size(Dimensions.iconMd.dp), tint = colors.warning)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp)) {
            Text("Local text was not copied.", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text("Cancel, then choose Copy local text to retry.", color = colors.textPrimary)
        }
    }
}

private const val COPY_CONFIRMATION_MS = 2000L

private enum class LocalCopyStatus(
    val description: String,
) {
    BUSY("Clipboard busy. Local text was not copied."),
    COPIED("Local text copied"),
}

@Composable
private fun ComparisonActions(
    status: LocalCopyStatus?,
    onCopy: () -> Unit,
    actions: @Composable () -> Unit,
) {
    val copyFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val spacing = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = spacing,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        status?.let { LocalCopyNotice(it, focused) }
        // Wrap the notice separately so the actions keep their order and spacing.
        FlowRow(horizontalArrangement = spacing, verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton(
                "Copy local text",
                {
                    copyFocus.requestFocus()
                    onCopy()
                },
                Modifier
                    .focusRequester(copyFocus)
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { if (status != null) stateDescription = status.description },
            )
            actions()
        }
    }
}

@Composable
private fun LocalCopyNotice(
    status: LocalCopyStatus,
    focused: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val busy = status == LocalCopyStatus.BUSY
    val message =
        when {
            !busy -> "Copied"
            focused -> "Clipboard busy. Press Enter to retry."
            else -> "Clipboard busy. Choose Copy local text to retry."
        }
    Row(
        Modifier
            .background(
                if (busy) colors.warningMuted else colors.successMuted,
                RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
            ).padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Icon(
            if (busy) Icons.Filled.Warning else Icons.Filled.Check,
            null,
            Modifier.size(Dimensions.iconMd.dp),
            tint = if (busy) colors.warning else colors.success,
        )
        Text(message, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val SYNC_COMPARISON_LIMIT = 16384
private const val SPAN_ALPHA = 0.32f

@Composable
internal fun DiskComparisonHeadings(
    draft: Boolean,
    returnShortcut: String?,
) {
    val colors = LocalIntelliJColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text(if (draft) "Editor with draft" else "Editor", Modifier.weight(1f), color = colors.textPrimary)
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("On disk", color = colors.textPrimary)
            if (returnShortcut != null) {
                Text(
                    "Press $returnShortcut to return",
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ComparisonSummary(
    diff: DiskDiff?,
    blocks: List<Int>,
    current: Int,
    move: (Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val summary =
        when {
            diff == null -> "Comparing…"
            blocks.size > 1 && current >= 0 -> "Difference ${current + 1} of ${blocks.size}"
            blocks.size > 1 -> "${blocks.size} differences"
            blocks.isNotEmpty() -> "First difference at line ${blocks.first() + 1}"
            diff.lineEndingsOnly -> "Only line endings differ"
            else -> "Both versions have the same text"
        }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Text(summary, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.textSecondary)
        if (blocks.size > 1) {
            ToolWindowButton(Icons.Filled.KeyboardArrowUp, { move(-1) }, "Previous difference (Shift+F7)")
            ToolWindowButton(Icons.Filled.KeyboardArrowDown, { move(1) }, "Next difference (F7)")
        }
    }
}

@Composable
internal fun comparisonGutterWidth(rows: Int): Dp {
    val style = LocalTextStyle.current.copy(fontFamily = JetaProgFonts.codeFont)
    val width = rememberTextMeasurer().measure(rows.toString(), style).size.width
    return with(LocalDensity.current) {
        maxOf(Dimensions.gitDiffLineNumberWidth.dp, width.toDp() + Spacing.sm.dp)
    }
}

@Composable
internal fun ComparisonRow(
    diff: DiskDiff,
    index: Int,
    selected: Boolean,
    gutter: Dp,
    showWhitespace: Boolean,
    horizontal: DiskComparisonScroll?,
    matches: DiskMatches?,
) {
    val left = diff.editor[index]
    val right = diff.disk[index]
    val endingChanged = showWhitespace && diff.endingChanged(index)
    val active = selected && diff.isChanged(index, showWhitespace)
    val ranges =
        remember(left, right) {
            if (left.counterpart != null) diskChangeRanges(left.text, right.text) else null
        }
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        ComparisonLine(
            left,
            index,
            ranges?.baseRanges.orEmpty(),
            active,
            gutter,
            Modifier.weight(1f),
            if (showWhitespace) diff.editorEndings[index] else null,
            if (endingChanged) '-' else null,
            horizontal,
            matches?.cell(index, disk = false).orEmpty(),
            matches?.target?.takeIf { it.hit.row == index && it.hit.disk == false },
        )
        ComparisonLine(
            right,
            index,
            ranges?.changedRanges.orEmpty(),
            active,
            gutter,
            Modifier.weight(1f),
            if (showWhitespace) diff.diskEndings[index] else null,
            if (endingChanged) '+' else null,
            horizontal,
            matches?.cell(index, disk = true).orEmpty(),
            matches?.target?.takeIf { it.hit.row == index && it.hit.disk == true },
        )
    }
}

@Composable
private fun ComparisonLine(
    line: DiffLine,
    index: Int,
    ranges: List<IntRange>,
    active: Boolean,
    gutter: Dp,
    modifier: Modifier,
    ending: String?,
    endingSign: Char?,
    horizontal: DiskComparisonScroll?,
    hits: List<DiskHit>,
    target: DiskSearchTarget?,
) {
    val colors = LocalIntelliJColors.current
    val background =
        when {
            line.number == null -> colors.editorGutter
            line.kind == DiffKind.DELETE -> colors.diffRemovedBackground
            line.kind == DiffKind.ADD -> colors.diffAddedBackground
            else -> colors.editorBackground
        }
    val accent = colors.accent
    Row(
        modifier
            .fillMaxHeight()
            .background(background)
            .drawBehind {
                if (active) drawRect(accent, size = Size(Dimensions.selectionAccentWidth.dp.toPx(), size.height))
            }.padding(vertical = Spacing.xxs.dp),
    ) {
        if (line.number == null) return@Row
        val sign = endingSign ?: line.sign
        val tint = if (sign == '-') colors.diffRemovedText else colors.diffAddedGutter
        val code =
            remember(line.text, ranges, tint, ending, colors, hits, target) {
                val marker = if (ending != null) colors.textSecondary else null
                val source = comparisonCode(line.text, ranges, tint, marker, hits)
                if (hits.isEmpty()) {
                    source
                } else {
                    buildAnnotatedString {
                        append(source)
                        val found = SpanStyle(background = colors.editorSelection, color = colors.textPrimary)
                        val selected =
                            SpanStyle(
                                background = colors.findMatchStripe,
                                color = colors.buttonPrimaryForeground,
                                textDecoration = TextDecoration.Underline,
                            )
                        for (hit in hits) {
                            addStyle(if (hit == target?.hit) selected else found, hit.match.start, hit.match.end)
                        }
                    }
                }
            }
        Text(
            line.number.toString(),
            Modifier.width(gutter).padding(end = Spacing.xs.dp),
            fontFamily = JetaProgFonts.codeFont,
            color = colors.textSecondary,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        Text(
            sign.toString(),
            Modifier.width(Dimensions.gitDiffSignWidth.dp),
            fontFamily = JetaProgFonts.codeFont,
            color = colors.textPrimary,
        )
        ComparisonCode(
            code,
            horizontal,
            index,
            ranges.firstOrNull()?.first,
            target,
            Modifier.weight(1f).padding(end = Spacing.xs.dp),
        )
        if (ending != null) {
            val mark = if (endingSign != null) Modifier.background(tint.copy(alpha = SPAN_ALPHA)) else Modifier
            Text(
                ending,
                mark.padding(horizontal = Spacing.xs.dp),
                fontFamily = JetaProgFonts.codeFont,
                style = MaterialTheme.typography.bodySmall,
                color = if (endingSign != null) colors.textPrimary else colors.textSecondary,
            )
        }
    }
}

private const val MAX_MUTED_RUNS = 256
private val whitespaceRuns = Regex("[ \t]+")

private fun comparisonCode(
    text: String,
    ranges: List<IntRange>,
    tint: Color,
    marker: Color?,
    hits: List<DiskHit>,
): AnnotatedString {
    val annotated =
        buildAnnotatedString {
            append(text)
            val change = SpanStyle(background = tint.copy(alpha = SPAN_ALPHA))
            ranges.forEach { addOutsideHits(change, it.first, it.last + 1, hits) }
            if (marker != null) {
                val muted = SpanStyle(color = marker)
                // Keep changed marks at full contrast and bound span count on generated lines.
                for (run in whitespaceRuns.findAll(text).take(MAX_MUTED_RUNS)) {
                    val start = run.range.first
                    val end = run.range.last + 1
                    if (end < text.length && ranges.none { it.first < end && it.last >= start }) {
                        addOutsideHits(muted, start, end, hits)
                    }
                }
                val trailing = text.indexOfLast { it != ' ' && it != '\t' } + 1
                if (trailing < text.length) {
                    addStyle(SpanStyle(textDecoration = TextDecoration.Underline), trailing, text.length)
                }
            }
        }
    return if (marker == null) annotated else annotated.withVisibleWhitespace()
}

// A diff or whitespace span starting inside a hit would obscure part of the match in Skia.
private fun AnnotatedString.Builder.addOutsideHits(
    style: SpanStyle,
    start: Int,
    end: Int,
    hits: List<DiskHit>,
) {
    var cursor = start
    var index = hits.binarySearch { if (it.match.end <= start) -1 else 1 }.inv()
    while (index < hits.size) {
        val match = hits[index++].match
        if (match.start >= end) break
        if (cursor < match.start) addStyle(style, cursor, match.start)
        cursor = match.end
        if (cursor >= end) return
    }
    if (cursor < end) addStyle(style, cursor, end)
}
