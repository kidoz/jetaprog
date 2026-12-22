package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.navigation.NavigationHistoryEntry

/**
 * Recent files popup for quick switching between visited files (Ctrl+E).
 *
 * Also renders recent locations (Ctrl+Shift+E) via the [title] parameter.
 */
@Composable
public fun RecentFilesPopup(
    isVisible: Boolean,
    entries: List<NavigationHistoryEntry>,
    onEntrySelect: (NavigationHistoryEntry) -> Unit,
    onDismiss: () -> Unit,
    projectPath: String = "",
    title: String = "Recent Files",
    modifier: Modifier = Modifier,
) {
    if (!isVisible) return

    var query by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    val filteredEntries =
        remember(entries, query, projectPath) {
            if (query.isEmpty()) {
                entries
            } else {
                val needle = query.replace('\\', '/')
                entries.filter { entry ->
                    searchResultPath(entry.filePath, projectPath).contains(needle, ignoreCase = true)
                }
            }
        }

    // Reset selection when filtered entries change
    LaunchedEffect(filteredEntries) {
        selectedIndex = 0
        if (filteredEntries.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    // Focus the filter field when popup opens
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
                    .width(Dimensions.popupListWidth.dp)
                    .popupChrome(),
        ) {
            // Header
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(LocalIntelliJColors.current.surfaceElevated)
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            // Filter input
            RecentFilesFilterInput(
                query = query,
                focusRequester = focusRequester,
                onQueryChange = { query = it },
                onKeyEvent = { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) {
                        false
                    } else {
                        when (keyEvent.key) {
                            Key.DirectionDown -> {
                                if (filteredEntries.isNotEmpty()) {
                                    selectedIndex = (selectedIndex + 1).coerceAtMost(filteredEntries.size - 1)
                                }
                                true
                            }

                            Key.DirectionUp -> {
                                selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                                true
                            }

                            Key.Enter -> {
                                if (filteredEntries.isNotEmpty() && selectedIndex in filteredEntries.indices) {
                                    onEntrySelect(filteredEntries[selectedIndex])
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
                    }
                },
            )

            // File list
            if (filteredEntries.isNotEmpty()) {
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
                        itemsIndexed(filteredEntries) { index, entry ->
                            RecentFileRow(
                                entry = entry,
                                projectPath = projectPath,
                                isSelected = index == selectedIndex,
                                onClick = { onEntrySelect(entry) },
                            )
                        }
                    }
                    Box(Modifier.matchParentSize()) {
                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(listState),
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }
                }

                // Keep the selected entry visible while navigating with the keyboard
                LaunchedEffect(selectedIndex) {
                    if (selectedIndex in filteredEntries.indices) {
                        listState.revealSelection(selectedIndex)
                    }
                }
            } else {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(Spacing.xl.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (query.isEmpty()) "No recent files" else "No matches found",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 13.sp,
                    )
                }
            }

            // Footer
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(LocalIntelliJColors.current.surfaceElevated)
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
            ) {
                RecentFilesFooterHint("↑↓", "Navigate")
                RecentFilesFooterHint("Enter", "Open")
                RecentFilesFooterHint("Esc", "Close")
            }
        }
    }
}

@Composable
private fun RecentFilesFilterInput(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onKeyEvent: (androidx.compose.ui.input.key.KeyEvent) -> Boolean,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(18.dp),
        )

        @Suppress("DEPRECATION")
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            textStyle =
                MaterialTheme.typography.bodyLarge.copy(
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                ),
            cursorBrush = SolidColor(LocalIntelliJColors.current.accent),
            singleLine = true,
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent(onKeyEvent),
            decorationBox = { innerTextField ->
                Box {
                    if (query.isEmpty()) {
                        Text(
                            text = "Filter by name or path...",
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 13.sp,
                        )
                    }
                    innerTextField()
                }
            },
        )
    }
}

@Composable
private fun RecentFileRow(
    entry: NavigationHistoryEntry,
    projectPath: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val path = searchResultPath(entry.filePath, projectPath)
    val fileName = path.substringAfterLast('/')
    val directory = path.substringBeforeLast('/', missingDelimiterValue = "")

    PopupListRow(
        selected = isSelected,
        onClick = onClick,
        horizontalPadding = Spacing.md.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            FileIcon(fileName = fileName)

            Text(
                text = fileName,
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (directory.isNotEmpty()) {
                Text(
                    text = directory,
                    color =
                        if (isSelected) {
                            LocalIntelliJColors.current.textPrimary
                        } else {
                            LocalIntelliJColors.current.textMuted
                        },
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}

@Composable
private fun RecentFilesFooterHint(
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
