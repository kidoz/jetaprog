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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.mutableStateMapOf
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
) {
    if (!isVisible || result == null) return

    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var selectedIndex by remember { mutableIntStateOf(0) }
    val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }

    // Initialize all groups as expanded
    LaunchedEffect(result) {
        result.groups.forEach { group ->
            if (!expandedGroups.containsKey(group.filePath)) {
                expandedGroups[group.filePath] = true
            }
        }
    }

    // Build flat list of visible items
    val visibleItems =
        remember(result, expandedGroups.toMap()) {
            buildVisibleItems(result.groups, expandedGroups)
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
                                if (visibleItems.isNotEmpty()) {
                                    selectedIndex = (selectedIndex + 1).coerceAtMost(visibleItems.size - 1)
                                }
                                true
                            }

                            Key.DirectionUp -> {
                                selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                                true
                            }

                            Key.Enter -> {
                                if (selectedIndex in visibleItems.indices) {
                                    val item = visibleItems[selectedIndex]
                                    when (item) {
                                        is UsageListItem.GroupHeader -> {
                                            expandedGroups[item.group.filePath] =
                                                !(expandedGroups[item.group.filePath] ?: true)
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
            if (visibleItems.isNotEmpty()) {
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
                        itemsIndexed(visibleItems) { index, item ->
                            when (item) {
                                is UsageListItem.GroupHeader -> {
                                    UsageGroupHeaderRow(
                                        group = item.group,
                                        isExpanded = expandedGroups[item.group.filePath] ?: true,
                                        isSelected = index == selectedIndex,
                                        onClick = {
                                            expandedGroups[item.group.filePath] =
                                                !(expandedGroups[item.group.filePath] ?: true)
                                        },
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
                    if (selectedIndex in visibleItems.indices) {
                        listState.revealSelection(selectedIndex)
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
        }
    val countNoun = if (chooserLabel == null) "usages" else "candidates"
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
                color = LocalIntelliJColors.current.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            text = "(${result.totalCount} $countNoun in ${result.groups.size} files)",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun UsageGroupHeaderRow(
    group: UsageGroup,
    isExpanded: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    PopupListRow(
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
                tint = LocalIntelliJColors.current.textSecondary,
                modifier = Modifier.size(16.dp),
            )

            // File icon
            FileIcon(fileName = group.fileName)

            // File name
            Text(
                text = group.fileName,
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Usage count
            Text(
                text = "${group.usages.size}",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 11.sp,
                modifier =
                    Modifier
                        .background(
                            LocalIntelliJColors.current.surfaceContainer,
                            RoundedCornerShape(8.dp),
                        ).padding(horizontal = 6.dp, vertical = 1.dp),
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
                color = LocalIntelliJColors.current.lineNumberText,
                fontSize = 11.sp,
                fontFamily = JetaProgFonts.codeFont,
            )

            // Usage kind badge
            UsageKindBadge(kind = usage.usageKind)

            // Context line with highlighted usage
            Text(
                text = highlightUsageInLine(usage.contextLine, usage.columnRange.toIntRange()),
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
private fun UsageKindBadge(kind: UsageKind) {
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
        color = color,
        fontSize = 9.sp,
        fontWeight = FontWeight.Medium,
        modifier =
            Modifier
                .background(
                    color.copy(alpha = 0.15f),
                    RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                ).padding(horizontal = 4.dp, vertical = 1.dp),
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
        UsageFooterHint("Enter", "Go to / Expand")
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
                    ).padding(horizontal = 4.dp, vertical = 1.dp),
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

/**
 * Build a flat list of visible items based on expanded state.
 */
private fun buildVisibleItems(
    groups: List<UsageGroup>,
    expandedGroups: Map<String, Boolean>,
): List<UsageListItem> {
    val result = mutableListOf<UsageListItem>()
    for (group in groups) {
        result.add(UsageListItem.GroupHeader(group))
        if (expandedGroups[group.filePath] != false) {
            group.usages.forEach { usage ->
                result.add(UsageListItem.Usage(usage))
            }
        }
    }
    return result
}

/**
 * Highlight the usage range in a context line.
 */
@Composable
private fun highlightUsageInLine(
    line: String,
    range: IntRange,
): AnnotatedString =
    buildAnnotatedString {
        val start = range.first.coerceIn(0, line.length)
        val end = (range.last + 1).coerceIn(0, line.length)

        // Text before usage
        if (start > 0) {
            withStyle(SpanStyle(color = LocalIntelliJColors.current.textSecondary)) {
                append(line.substring(0, start))
            }
        }

        // Highlighted usage
        if (start < end) {
            withStyle(
                SpanStyle(
                    color = LocalIntelliJColors.current.accent,
                    fontWeight = FontWeight.Bold,
                ),
            ) {
                append(line.substring(start, end))
            }
        }

        // Text after usage
        if (end < line.length) {
            withStyle(SpanStyle(color = LocalIntelliJColors.current.textSecondary)) {
                append(line.substring(end))
            }
        }
    }
