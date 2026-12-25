package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Class
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.MatchHighlighter
import su.kidoz.jetaprog.editor.state.CompletionState

/**
 * Code completion popup showing completion items.
 *
 * The popup does not handle keyboard events directly - they are handled by the parent
 * CodeEditor component to keep focus on the text field.
 */
@Composable
public fun CompletionPopup(
    state: CompletionState,
    onItemSelect: (CompletionItem) -> Unit,
    onDismiss: () -> Unit,
    offset: IntOffset = IntOffset.Zero,
    modifier: Modifier = Modifier,
) {
    if (!state.isVisible) return

    val listState = rememberLazyListState()

    // Keep the surrounding candidates still until the selection crosses a viewport edge.
    val viewportHeight by remember(listState) { derivedStateOf { listState.layoutInfo.viewportSize.height } }
    SideEffect(state.selectedIndex, state.filterText, state.items.size, viewportHeight) {
        val index = state.selectedIndex
        if (index !in state.items.indices) return@SideEffect
        val layout = listState.layoutInfo
        val visible = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (visible != null && visible.offset >= layout.viewportStartOffset &&
            visible.offset + visible.size <= layout.viewportEndOffset
        ) {
            return@SideEffect
        }
        val rowHeight = layout.visibleItemsInfo.firstOrNull()?.size
        val page =
            if (rowHeight == null || rowHeight == 0) {
                COMPLETION_PAGE_SIZE
            } else {
                ((layout.viewportEndOffset - layout.viewportStartOffset) / rowHeight).coerceAtLeast(1)
            }
        val top = if (index <= listState.firstVisibleItemIndex) index else (index - page + 1).coerceAtLeast(0)
        listState.requestScrollToItem(top)
    }

    Popup(
        offset = offset,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false),
    ) {
        Column(
            modifier =
                modifier
                    .width(Dimensions.popupCompletionWidth.dp)
                    .popupChrome(Dimensions.cornerRadius.dp),
        ) {
            // Smart completion says which type it narrowed to, so a short list does not
            // look like a broken one.
            state.smartTypeName?.let { typeName ->
                Text(
                    text = "Expected type: $typeName",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 11.sp,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(LocalIntelliJColors.current.surfaceElevated)
                            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
                )
            }

            // Loading indicator
            if (state.isLoading) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(Spacing.sm.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(Dimensions.iconSm.dp),
                            strokeWidth = Spacing.xxs.dp,
                            color = LocalIntelliJColors.current.accent,
                        )
                        Text(
                            text = "Loading…",
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            // Completion items list
            if (state.items.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = (COMPLETION_PAGE_SIZE * Dimensions.popupRowHeightCompact).dp),
                ) {
                    itemsIndexed(state.items) { index, item ->
                        CompletionItemRow(
                            item = item,
                            filterText = state.filterText,
                            isSelected = index == state.selectedIndex,
                            onClick = { onItemSelect(item) },
                        )
                    }
                }

                // Documentation for the selected item, once the provider has supplied it.
                state.selectedItem?.documentation?.takeIf { it.isNotBlank() }?.let { documentation ->
                    CompletionDocumentation(documentation)
                }
                // Footer with keyboard hints
                CompletionFooter(state.selectedIndex, state.items.size)
            } else if (!state.isLoading) {
                // No results
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(Spacing.md.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No completions",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

/**
 * A single completion item row.
 */
@Composable
private fun CompletionItemRow(
    item: CompletionItem,
    filterText: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    PopupListRow(
        selected = isSelected,
        onClick = onClick,
        height = Dimensions.popupRowHeightCompact.dp,
    ) {
        // Kind icon
        Icon(
            imageVector = item.kind.toIcon(),
            contentDescription = null,
            tint = item.kind.toColor(),
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )

        Spacer(modifier = Modifier.width(Spacing.sm.dp))

        val parameterColor = if (isSelected) colors.textPrimary else colors.textSecondary
        // Label with its parameter list, which gives way first when the row is narrow
        Text(
            text =
                remember(item.label, item.tailText, filterText, parameterColor) {
                    item.labelWithTail(parameterColor, filterText)
                },
            color = colors.textPrimary,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        // Type. A server's `detail` is the richer text when it sent one; Kotlin's own
        // providers put the type on the item instead.
        item.typeLabel()?.let { type ->
            Text(
                text = type,
                color = if (isSelected) colors.textPrimary else colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .widthIn(
                            max = Dimensions.popupCompletionWidth.dp / 2,
                        ).padding(start = Spacing.sm.dp),
            )
        }

        // Snippet indicator
        if (item.insertTextIsSnippet) {
            Text(
                text = "snippet",
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 9.sp,
                modifier =
                    Modifier
                        .padding(start = Spacing.sm.dp)
                        .background(
                            LocalIntelliJColors.current.surfaceContainer,
                            RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                        ).padding(horizontal = Spacing.xs.dp, vertical = Dimensions.dividerThickness.dp),
            )
        }
    }
}

/**
 * The label followed by its [CompletionItem.tailText] in [tailColor]: `pad(text: String, width: Int)`.
 *
 * Both are one text so that the tail, not the name, is cut when the row is too narrow.
 */
private fun CompletionItem.labelWithTail(
    tailColor: Color,
    filterText: String,
): AnnotatedString {
    val tail = tailText?.trim().orEmpty()
    if (tail.isEmpty() && filterText.isEmpty()) return AnnotatedString(label)
    val separator = if (tail.startsWith("(")) "" else " "
    return buildAnnotatedString {
        append(label)
        for (range in MatchHighlighter.match(label, filterText).ranges) {
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), range.start, range.end)
        }
        if (tail.isNotEmpty()) withStyle(SpanStyle(color = tailColor)) { append(separator + tail) }
    }
}

/**
 * The type shown on the right of a row: the server's [CompletionItem.detail] when it sent
 * one, else the provider's own type.
 */
private fun CompletionItem.typeLabel(): String? =
    detail?.takeIf { it.isNotBlank() }
        ?: returnTypeName?.takeIf { it.isNotBlank() }
        ?: typeText?.takeIf { it.isNotBlank() }
        ?: containerTypeName?.takeIf { it.isNotBlank() }

/**
 * Documentation of the selected item, rendered as plain text like the hover popup.
 */
@Composable
private fun CompletionDocumentation(text: String) {
    Column(modifier = Modifier.fillMaxWidth().background(LocalIntelliJColors.current.surfaceElevated)) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.dividerThickness.dp)
                    .background(LocalIntelliJColors.current.divider),
        )
        Text(
            text = remember(text) { documentationPreview(text) },
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 11.sp,
            maxLines = DOCUMENTATION_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = Dimensions.popupCompletionDocHeightMax.dp)
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        )
    }
}

/** Bound paragraph layout as well as visible height. The full provider text stays on the item. */
internal fun documentationPreview(text: String): String {
    if (text.length <= DOCUMENTATION_PREVIEW_LIMIT) return text
    val limit = DOCUMENTATION_PREVIEW_LIMIT
    val end = if (text[limit - 1].isHighSurrogate()) limit - 1 else limit
    return text.substring(0, end) + "…"
}

private const val DOCUMENTATION_PREVIEW_LIMIT = 1024
private const val DOCUMENTATION_MAX_LINES = 8
private const val COMPLETION_PAGE_SIZE = Dimensions.popupCompletionMaxHeight / Dimensions.popupRowHeightCompact

/** Move within the displayed list while the editor retains keyboard focus. */
internal fun CompletionState.pageIndex(up: Boolean): Int {
    val step = if (up) -COMPLETION_PAGE_SIZE else COMPLETION_PAGE_SIZE
    return (selectedIndex + step).coerceIn(0, items.lastIndex.coerceAtLeast(0))
}

/**
 * Footer with keyboard hints.
 */
@Composable
private fun CompletionFooter(
    index: Int,
    count: Int,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(LocalIntelliJColors.current.surfaceElevated)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        FooterHint("Enter", "Insert")
        FooterHint("Tab", "Replace")
        FooterHint("Esc", "Cancel")
        Spacer(Modifier.weight(1f))
        Text(
            text = "${index + 1} / $count",
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}

/**
 * A keyboard hint in the footer.
 */
@Composable
private fun FooterHint(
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
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            modifier =
                Modifier
                    .background(
                        LocalIntelliJColors.current.surfaceContainer,
                        RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                    ).padding(horizontal = Spacing.xs.dp, vertical = Dimensions.dividerThickness.dp),
        )
        Text(
            text = description,
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 10.sp,
        )
    }
}

/**
 * Convert CompletionItemKind to an icon.
 */
private fun CompletionItemKind.toIcon(): ImageVector =
    when (this) {
        CompletionItemKind.Method,
        CompletionItemKind.Function,
        -> Icons.Default.Functions

        CompletionItemKind.Constructor -> Icons.Default.Build

        CompletionItemKind.Class,
        CompletionItemKind.Interface,
        CompletionItemKind.Struct,
        -> Icons.Default.Class

        CompletionItemKind.Variable,
        CompletionItemKind.Field,
        -> Icons.Default.Code

        CompletionItemKind.Property -> Icons.Default.Settings

        CompletionItemKind.Module -> Icons.Default.Folder

        CompletionItemKind.Keyword -> Icons.Default.Key

        CompletionItemKind.Snippet -> Icons.Default.ContentPaste

        CompletionItemKind.Enum,
        CompletionItemKind.EnumMember,
        -> Icons.AutoMirrored.Filled.List

        CompletionItemKind.Constant -> Icons.Default.Lock

        else -> Icons.Default.Code
    }

/**
 * Convert CompletionItemKind to a color.
 */
@Composable
private fun CompletionItemKind.toColor(): Color =
    when (this) {
        CompletionItemKind.Method,
        CompletionItemKind.Function,
        CompletionItemKind.Constructor,
        -> LocalIntelliJColors.current.iconJava

        CompletionItemKind.Class,
        CompletionItemKind.Interface,
        CompletionItemKind.Struct,
        -> LocalIntelliJColors.current.iconKotlin

        CompletionItemKind.Variable,
        CompletionItemKind.Field,
        -> LocalIntelliJColors.current.iconRust

        CompletionItemKind.Property -> LocalIntelliJColors.current.iconPython

        CompletionItemKind.Keyword -> LocalIntelliJColors.current.accent

        CompletionItemKind.Snippet -> LocalIntelliJColors.current.warning

        CompletionItemKind.Enum,
        CompletionItemKind.EnumMember,
        -> LocalIntelliJColors.current.info

        CompletionItemKind.Constant -> LocalIntelliJColors.current.success

        else -> LocalIntelliJColors.current.textSecondary
    }
