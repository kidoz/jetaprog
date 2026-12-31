package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import java.awt.datatransfer.StringSelection

@Composable
internal fun GitLinePopup(
    gutter: GitGutter,
    target: GitInspection,
    offset: IntOffset,
    dismiss: () -> Unit,
) {
    var items by remember(target) { mutableStateOf<List<LineReview>>(emptyList()) }
    var position by remember(target) { mutableIntStateOf(0) }
    var previous by remember(target) { mutableStateOf<IntRange?>(null) }
    var message by remember(target) { mutableStateOf<String?>(null) }
    val comparison = gutter.comparison
    val current = items.getOrNull(position)
    LaunchedEffect(target, comparison) {
        if (comparison == null) return@LaunchedEffect
        lineResult { gutter.load(target) }
            .onSuccess {
                items = it
                if (it.isEmpty()) message = "No committed text on this line."
            }.onFailure { message = it.message ?: "Git blame unavailable." }
    }
    val colors = LocalIntelliJColors.current
    Popup(
        offset = offset,
        properties = PopupProperties(focusable = true),
        onDismissRequest = dismiss,
        onPreviewKeyEvent = { event ->
            if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                dismiss()
                true
            } else {
                false
            }
        },
    ) {
        Column(
            Modifier
                .width(Dimensions.popupSearchWidth.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .padding(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val title =
                    when {
                        previous != null -> "Previous lines at HEAD"
                        current?.local?.after?.isEmpty() == true -> "Deleted at line ${current.local.newStart + 1}"
                        current?.local != null -> "HEAD → Editor"
                        else -> "Git blame"
                    }
                Text(title, Modifier.weight(1f), color = colors.textPrimary, fontWeight = FontWeight.Bold)
                if (previous != null) {
                    IntelliJButton("Back", { previous = null })
                } else if (items.size > 1) {
                    IntelliJButton("Previous", { position-- }, enabled = position > 0)
                    Text("${position + 1} / ${items.size}", color = colors.textSecondary)
                    IntelliJButton("Next", { position++ }, enabled = position < items.lastIndex)
                }
                IntelliJButton("Close", dismiss)
            }
            val range = previous
            when {
                current == null -> Text(gutter.error ?: message ?: "Reading Git history…", color = colors.textSecondary)
                range != null -> PreviousLines(checkNotNull(gutter.pages), range)
                else -> key(current) { ChangePreview(gutter.pages, current) { previous = it } }
            }
        }
    }
}

@Composable
private fun PreviousLines(
    pages: GitLinePages,
    range: IntRange,
) {
    var items by remember(range) { mutableStateOf<List<LineReview>>(emptyList()) }
    var index by remember(range) { mutableIntStateOf(0) }
    var message by remember(range) { mutableStateOf("Reading Git history…") }
    LaunchedEffect(pages, range) {
        lineResult { pages.reviews(range, null) }.onSuccess { items = it }.onFailure {
            message = it.message ?: "Git blame unavailable."
        }
    }
    if (items.isEmpty()) {
        Text(message, color = LocalIntelliJColors.current.textSecondary)
    } else {
        if (items.size > 1) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJButton("Previous", { index-- }, enabled = index > 0)
                Text("${index + 1} / ${items.size}", color = LocalIntelliJColors.current.textSecondary)
                IntelliJButton("Next", { index++ }, enabled = index < items.lastIndex)
            }
        }
        key(index) { ChangePreview(pages, items[index]) {} }
    }
}

private fun IntRange.lineLabel(): String = if (first == last) "Line ${first + 1}" else "Lines ${first + 1}–${last + 1}"

@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun ChangePreview(
    pages: GitLinePages?,
    review: LineReview,
    previous: (IntRange) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val row = review.attribution
    val local = review.local
    var edit by remember { mutableStateOf(local) }
    var problem by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val copy: (String) -> Unit = { text ->
        scope.launch {
            try {
                clipboard.setClipEntry(ClipEntry(StringSelection(text)))
            } catch (_: IllegalStateException) {
                problem = "Clipboard unavailable."
            }
        }
    }
    if (row != null && pages != null) {
        LaunchedEffect(pages, review) {
            lineResult { pages.historical(review) }.onSuccess { edit = it }.onFailure {
                problem = it.message ?: "Previous text unavailable."
            }
        }
        SelectionContainer {
            Column {
                Text("${review.lines.lineLabel()} · ${row.author} · ${row.date}", color = colors.textSecondary)
                Text("${row.origin.commit.take(8)}  ${row.subject}", color = colors.textPrimary, maxLines = 2)
                val parent = row.previous?.let { "${it.commit.take(8)} → " }.orEmpty()
                Text(
                    "$parent${row.origin.path} · line ${row.originalLine + 1}",
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
    } else if (local != null) {
        val label =
            if (local.after.isEmpty()) {
                "Removed ${local.oldLines.lineLabel().lowercase()}"
            } else {
                local.newLines
                    .lineLabel()
            }
        Text("$label · Uncommitted changes", color = colors.textSecondary)
    }
    val change = edit
    if (change != null) {
        GitDiffRows(change)
    } else if (problem == null) {
        Text("Reading change…", color = colors.textSecondary)
    }
    problem?.let { Text(it, color = colors.textSecondary) }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (local != null && local.before.isNotEmpty()) {
            IntelliJButton("Blame previous lines", { previous(local.oldLines) })
        }
        if (change != null && change.before.isNotEmpty()) {
            IntelliJButton("Copy previous text", { copy(change.before.joinToString("")) })
        }
        if (row != null) IntelliJButton("Copy commit ID", { copy(row.origin.commit) })
    }
}

@Composable
private fun GitDiffRows(edit: GitEdit) {
    val colors = LocalIntelliJColors.current
    val style = editorTextStyle()
    SelectionContainer {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = Dimensions.popupHoverHeightMax.dp)) {
            for (added in listOf(false, true)) {
                val lines = if (added) edit.after else edit.before
                val fill = if (added) colors.diffAddedBackground else colors.diffRemovedBackground
                val ink = if (added) colors.diffAddedText else colors.diffRemovedText
                items(lines.size) { index ->
                    val text = lines[index]
                    val ranges =
                        remember(edit, index) {
                            if (index < minOf(edit.before.size, edit.after.size)) {
                                diskChangeRanges(
                                    edit.before[index].removeSuffix("\n"),
                                    edit.after[index].removeSuffix("\n"),
                                )
                            } else {
                                null
                            }
                        }
                    val pieces = if (added) ranges?.changedRanges else ranges?.baseRanges
                    val line =
                        buildAnnotatedString {
                            append(if (added) "+ " else "- ")
                            append(text.removeSuffix("\n"))
                            if (!text.endsWith('\n')) append("  [no final newline]")
                            for (range in pieces.orEmpty()) {
                                addStyle(
                                    SpanStyle(background = ink.copy(alpha = 0.22f)),
                                    range.first + 2,
                                    range.last + 3,
                                )
                            }
                        }
                    Text(
                        line,
                        Modifier
                            .fillMaxWidth()
                            .background(fill)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = Spacing.sm.dp),
                        color = ink,
                        style = style,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
