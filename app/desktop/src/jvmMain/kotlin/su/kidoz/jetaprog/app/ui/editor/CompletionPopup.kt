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
import androidx.compose.runtime.LaunchedEffect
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

    // Scroll to selected item when selection changes
    LaunchedEffect(state.selectedIndex) {
        if (state.selectedIndex in state.items.indices) {
            listState.animateScrollToItem(state.selectedIndex)
        }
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
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = LocalIntelliJColors.current.accent,
                        )
                        Text(
                            text = "Loading...",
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
                            .heightIn(max = Dimensions.popupCompletionMaxHeight.dp),
                ) {
                    itemsIndexed(state.items) { index, item ->
                        CompletionItemRow(
                            item = item,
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
                CompletionFooter()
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

        // Label with its parameter list, which gives way first when the row is narrow
        Text(
            text = item.labelWithTail(colors.textSecondary),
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
                color = colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = Spacing.sm.dp),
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
                        ).padding(horizontal = 3.dp, vertical = 1.dp),
            )
        }
    }
}

/**
 * The label followed by its [CompletionItem.tailText] in [tailColor]: `pad(text: String, width: Int)`.
 *
 * Both are one text so that the tail, not the name, is cut when the row is too narrow.
 */
private fun CompletionItem.labelWithTail(tailColor: Color): AnnotatedString {
    val tail = tailText?.trim().orEmpty()
    if (tail.isEmpty()) return AnnotatedString(label)
    val separator = if (tail.startsWith("(")) "" else " "
    return buildAnnotatedString {
        append(label)
        withStyle(SpanStyle(color = tailColor)) { append(separator + tail) }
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
            text = text,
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

private const val DOCUMENTATION_MAX_LINES = 8

/**
 * Footer with keyboard hints.
 */
@Composable
private fun CompletionFooter() {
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
                    ).padding(horizontal = 3.dp, vertical = 1.dp),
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
