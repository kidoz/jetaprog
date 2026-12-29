package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.ui.components.FileIcon
import su.kidoz.jetaprog.app.ui.components.NavigationPopupPosition
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.UsageGroup
import su.kidoz.jetaprog.editor.navigation.UsageInfo
import su.kidoz.jetaprog.editor.navigation.UsageKind

/**
 * Usages popup for showing all usages of a symbol (Ctrl+Alt+F7).
 *
 * Doubles as the chooser when a navigation step has several destinations; [mode]
 * selects the heading.
 */
@Composable
public fun UsagesPopup(
    isVisible: Boolean,
    result: FindUsagesResult?,
    onUsageSelect: (UsageInfo) -> Unit,
    onDismiss: () -> Unit,
    mode: UsagesPopupMode = UsagesPopupMode.USAGES,
    modifier: Modifier = Modifier,
    projectPath: String = "",
) {
    if (!isVisible || result == null) return

    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var selectedIndex by remember(result) {
        mutableIntStateOf(
            if (result.groups
                    .firstOrNull()
                    ?.usages
                    .isNullOrEmpty()
            ) {
                0
            } else {
                1
            },
        )
    }
    var collapsed by remember(result) { mutableStateOf(emptySet<String>()) }
    val visibleItems = remember(result, collapsed) { UsageRows(result.groups, collapsed) }

    fun toggle(
        index: Int,
        group: UsageGroup,
    ) {
        selectedIndex = index
        val path = group.filePath
        collapsed = if (path in collapsed) collapsed - path else collapsed + path
    }

    LaunchedEffect(isVisible) {
        if (isVisible) {
            focusRequester.requestFocus()
        }
    }

    Popup(
        popupPositionProvider = NavigationPopupPosition,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier =
                modifier
                    .padding(Spacing.sm.dp)
                    .width(Dimensions.popupUsagesWidth.dp)
                    .popupChrome()
                    .focusRequester(focusRequester)
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (keyEvent.key) {
                            Key.DirectionDown -> {
                                if (visibleItems.size > 0) {
                                    selectedIndex = (selectedIndex + 1).coerceAtMost(visibleItems.size - 1)
                                }
                                true
                            }

                            Key.DirectionUp -> {
                                selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                                true
                            }

                            Key.DirectionLeft, Key.DirectionRight -> {
                                if (selectedIndex in 0 until visibleItems.size) {
                                    val header = visibleItems.headerIndex(selectedIndex)
                                    val group = (visibleItems[header] as UsageListItem.GroupHeader).group
                                    val expand = keyEvent.key == Key.DirectionRight
                                    if (expand == (group.filePath in collapsed)) {
                                        toggle(header, group)
                                    } else if (expand && selectedIndex == header && group.usages.isNotEmpty()) {
                                        selectedIndex++
                                    }
                                }
                                true
                            }

                            Key.Enter -> {
                                if (selectedIndex in 0 until visibleItems.size) {
                                    val item = visibleItems[selectedIndex]
                                    when (item) {
                                        is UsageListItem.GroupHeader -> {
                                            toggle(selectedIndex, item.group)
                                        }

                                        is UsageListItem.Usage -> {
                                            onUsageSelect(item.usage)
                                        }
                                    }
                                }
                                true
                            }

                            Key.Escape -> {
                                onDismiss()
                                true
                            }

                            else -> {
                                false
                            }
                        }
                    }.focusable(),
        ) {
            // Header
            UsagesHeader(result = result, mode = mode)

            // Usages list
            if (visibleItems.size > 0) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = Dimensions.popupListMaxHeight.dp),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = Spacing.xs.dp),
                    ) {
                        items(visibleItems.size) { index ->
                            val item = visibleItems[index]
                            when (item) {
                                is UsageListItem.GroupHeader -> {
                                    UsageGroupHeaderRow(
                                        group = item.group,
                                        projectPath = projectPath,
                                        isExpanded = item.group.filePath !in collapsed,
                                        isSelected = index == selectedIndex,
                                        onClick = { toggle(index, item.group) },
                                    )
                                }

                                is UsageListItem.Usage -> {
                                    UsageRow(
                                        usage = item.usage,
                                        isSelected = index == selectedIndex,
                                        onClick = { onUsageSelect(item.usage) },
                                    )
                                }
                            }
                        }
                    }
                    Box(Modifier.matchParentSize()) {
                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(listState),
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }
                }

                // Scroll to selected item
                LaunchedEffect(selectedIndex) {
                    if (selectedIndex in 0 until visibleItems.size) {
                        if (selectedIndex <= 1) listState.scrollToItem(0) else listState.revealSelection(selectedIndex)
                    }
                }
            } else {
                // No usages message
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(Spacing.xl.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No usages found",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 13.sp,
                    )
                }
            }

            // Footer
            UsagesFooter()
        }
    }
}

@Composable
private fun UsagesHeader(
    result: FindUsagesResult,
    mode: UsagesPopupMode,
) {
    // A chooser lists destinations rather than usages of one symbol, so it names no symbol.
    val chooserLabel =
        when (mode) {
            UsagesPopupMode.USAGES -> null
            UsagesPopupMode.DECLARATION_CHOOSER -> "Choose declaration"
            UsagesPopupMode.IMPLEMENTATION_CHOOSER -> "Choose implementation"
            UsagesPopupMode.SUPER_CHOOSER -> "Choose super declaration"
        }
    val noun = if (chooserLabel == null && !result.approximate) "usage" else "candidate"
    val countNoun = if (result.totalCount == 1) noun else noun + "s"
    val total = result.totalCount.toString() + if (result.truncated) "+" else ""
    val fileNoun = if (result.groups.size == 1) "file" else "files"
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(LocalIntelliJColors.current.surfaceElevated)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            text = chooserLabel ?: "Usages of",
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 13.sp,
        )
        if (chooserLabel == null) {
            Text(
                text = result.symbol.name,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = LocalIntelliJColors.current.textLink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            text = "($total $countNoun in ${result.groups.size} $fileNoun)",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun UsageGroupHeaderRow(
    group: UsageGroup,
    projectPath: String,
    isExpanded: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    PopupListRow(
        indication = null,
        modifier = Modifier.semantics { stateDescription = if (isExpanded) "Expanded" else "Collapsed" },
        selected = isSelected,
        onClick = onClick,
        horizontalPadding = Spacing.md.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            // Expand/collapse icon
            Icon(
                imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )

            // File icon
            FileIcon(fileName = group.fileName)

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                // File name
                Text(
                    text = group.fileName,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.widthIn(max = Dimensions.popupUsagesWidth.dp / 2),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = searchResultPath(group.filePath, projectPath).substringBeforeLast('/', ""),
                    color = if (isSelected) colors.textPrimary else colors.textMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
            }

            // Usage count
            Text(
                text = "${group.usages.size}",
                color = colors.textMuted,
                fontSize = 11.sp,
                modifier =
                    Modifier
                        .background(
                            colors.surfaceContainer,
                            RoundedCornerShape(Dimensions.cornerRadiusLarge.dp),
                        ).padding(horizontal = Spacing.xs.dp, vertical = Spacing.xxs.dp),
            )
        }
    }
}

@Composable
private fun UsageRow(
    usage: UsageInfo,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    PopupListRow(
        selected = isSelected,
        onClick = onClick,
        horizontalPadding = Spacing.md.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.lg.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            // Line number
            Text(
                text = "${usage.lineNumber}:",
                color = if (isSelected) colors.textPrimary else colors.lineNumberText,
                fontSize = 11.sp,
                fontFamily = JetaProgFonts.codeFont,
            )

            // Usage kind badge
            UsageKindBadge(usage.usageKind, isSelected)

            // Context line with highlighted usage
            Text(
                text = highlightUsageInLine(usage.contextLine, usage.columnRange.toIntRange(), isSelected),
                fontSize = 12.sp,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun UsageKindBadge(
    kind: UsageKind,
    selected: Boolean,
) {
    val (text, color) =
        when (kind) {
            UsageKind.DEFINITION -> "def" to LocalIntelliJColors.current.success
            UsageKind.READ -> "read" to LocalIntelliJColors.current.info
            UsageKind.WRITE -> "write" to LocalIntelliJColors.current.warning
            UsageKind.CALL -> "call" to LocalIntelliJColors.current.accent
            UsageKind.IMPORT -> "import" to LocalIntelliJColors.current.textSecondary
            UsageKind.TYPE_REFERENCE -> "type" to LocalIntelliJColors.current.iconKotlin
            UsageKind.OVERRIDE -> "override" to LocalIntelliJColors.current.iconJava
            UsageKind.IMPLEMENTATION -> "impl" to LocalIntelliJColors.current.iconRust
            UsageKind.INHERITANCE -> "extends" to LocalIntelliJColors.current.iconPython
            UsageKind.UNKNOWN -> "use" to LocalIntelliJColors.current.textMuted
        }

    Text(
        text = text,
        color = if (selected) LocalIntelliJColors.current.textPrimary else color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier =
            Modifier
                .background(
                    if (selected) LocalIntelliJColors.current.surfaceContainer else color.copy(alpha = 0.15f),
                    RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                ).padding(horizontal = Spacing.xs.dp, vertical = Spacing.xxs.dp),
    )
}

@Composable
private fun UsagesFooter() {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(LocalIntelliJColors.current.surfaceElevated)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
    ) {
        UsageFooterHint("↑↓", "Navigate")
        UsageFooterHint("←→", "Fold / unfold")
        UsageFooterHint("Enter", "Open")
        UsageFooterHint("Esc", "Close")
    }
}

@Composable
private fun UsageFooterHint(
    shortcut: String,
    description: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = shortcut,
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier =
                Modifier
                    .background(
                        LocalIntelliJColors.current.surfaceContainer,
                        RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                    ).padding(horizontal = Spacing.xs.dp, vertical = Spacing.xxs.dp),
        )
        Text(
            text = description,
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
        )
    }
}

/**
 * Sealed class for items in the usage list.
 */
private sealed class UsageListItem {
    data class GroupHeader(
        val group: UsageGroup,
    ) : UsageListItem()

    data class Usage(
        val usage: UsageInfo,
    ) : UsageListItem()
}

/** Only store header offsets. LazyColumn requests the individual rows it displays. */
private class UsageRows(
    private val groups: List<UsageGroup>,
    collapsed: Set<String>,
) {
    private val headers = IntArray(groups.size)
    val size: Int

    init {
        var count = 0
        groups.forEachIndexed { index, group ->
            headers[index] = count++
            if (group.filePath !in collapsed) count += group.usages.size
        }
        size = count
    }

    private fun groupIndex(index: Int): Int {
        val result = headers.binarySearch(index)
        return if (result >= 0) result else -result - 2
    }

    fun headerIndex(index: Int): Int = headers[groupIndex(index)]

    operator fun get(index: Int): UsageListItem {
        val groupIndex = groupIndex(index)
        val group = groups[groupIndex]
        val offset = index - headers[groupIndex]
        return if (offset == 0) UsageListItem.GroupHeader(group) else UsageListItem.Usage(group.usages[offset - 1])
    }
}

/**
 * Highlight the usage range in a context line.
 */
@Composable
private fun highlightUsageInLine(
    line: String,
    range: IntRange,
    selected: Boolean,
): AnnotatedString {
    val colors = LocalIntelliJColors.current
    val start = range.first.coerceIn(0, line.length)
    val end = (range.last + 1).coerceIn(start, line.length)
    // Keep deeply indented matches visible without laying out a whole minified line.
    val left = (start - PREVIEW_BEFORE).coerceAtLeast(0)
    val right = (end + PREVIEW_AFTER).coerceAtMost(line.length)
    return buildAnnotatedString {
        val context = SpanStyle(color = if (selected) colors.textPrimary else colors.textSecondary)
        withStyle(context) {
            if (left > 0) append("…")
            append(line, left, start)
        }
        withStyle(
            SpanStyle(color = colors.textLink, background = colors.surfaceContainer, fontWeight = FontWeight.Bold),
        ) {
            append(line, start, end)
        }
        withStyle(context) {
            append(line, end, right)
            if (right < line.length) append("…")
        }
    }
}

private const val PREVIEW_BEFORE = 32
private const val PREVIEW_AFTER = 96
