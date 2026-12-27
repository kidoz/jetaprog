package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteBlamePanel(
    state: HistoryState,
    preview: RemoteText,
    lines: LazyListState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val page = checkNotNull(state.blame)
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${state.query.path} · HEAD · ${state.query.anchor.take(8)}",
            Modifier.weight(1f),
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (page.total > BLAME_PAGE_SIZE) {
            JumpToLine(state, lines, dispatch)
        }
        IntelliJButton("Refresh", { dispatch(HistoryIntent.Search) })
    }
    if (remember(preview) { preview.hash } != page.digest) {
        Text("Preview differs from HEAD. Showing committed lines.", color = colors.warning)
    }
    if (page.rows.isEmpty()) {
        Text("Empty file at HEAD.", color = colors.textSecondary)
        return
    }
    HorizontalDivider(color = colors.border)
    LazyColumn(
        Modifier.weight(1f, fill = false).fillMaxWidth().background(colors.editorBackground),
        state = lines,
    ) {
        itemsIndexed(page.rows) { index, row ->
            val number = page.offset + index + 1
            AnnotationRow(row, number, page.total, state.selected == number) {
                dispatch(HistoryIntent.SelectLine(number))
            }
        }
    }
    HorizontalDivider(color = colors.border)
    if (page.total > BLAME_PAGE_SIZE) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Lines ${page.offset + 1}–${page.offset + page.rows.size} of ${page.total}",
                Modifier.weight(1f),
                color = colors.textSecondary,
            )
            IntelliJButton("Previous", { dispatch(HistoryIntent.Page(false)) }, enabled = page.offset > 0)
            IntelliJButton(
                "Next",
                { dispatch(HistoryIntent.Page(true)) },
                enabled = page.offset + page.rows.size < page.total,
            )
        }
    }
    val commit = page.rows[state.selectedIndex].commit
    Text(
        "${commit.id.take(8)} · ${commit.subject.ifEmpty { "Untitled commit" }}",
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        "${commit.author} · ${commit.date.replace('T', ' ')}",
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text("Line ${state.selected}", Modifier.weight(1f), color = colors.accent)
        IntelliJButton("Inspect commit", { dispatch(HistoryIntent.InspectLine) })
        IntelliJButton("Line history", { dispatch(HistoryIntent.LineHistory) }, style = ButtonStyle.PRIMARY)
    }
}

@Composable
private fun JumpToLine(
    state: HistoryState,
    lines: LazyListState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val destination = state.destination

    fun jump() {
        val number = destination ?: return
        val page = checkNotNull(state.blame)
        val index = number - page.offset - 1
        dispatch(HistoryIntent.Jump)
        if (index in page.rows.indices) scope.launch { lines.scrollToItem(index) }
    }
    IntelliJTextField(
        state.jump,
        { dispatch(HistoryIntent.JumpInput(it)) },
        modifier = Modifier.width(Dimensions.settingsNumericWidth.dp),
        placeholder = "Line",
        inputModifier =
            Modifier.semantics { contentDescription = "Go to line" }.onPreviewKeyEvent {
                if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) {
                    jump()
                    true
                } else {
                    false
                }
            },
    )
    IntelliJButton("Go", ::jump, enabled = destination != null)
}

@Composable
private fun AnnotationRow(
    row: BlameRow,
    number: Int,
    total: Int,
    selected: Boolean,
    select: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val metadata = if (selected) colors.treeForeground else colors.textSecondary
    val background = if (selected) colors.treeSelectionBackground else colors.editorBackground
    Row(
        Modifier
            .fillMaxWidth()
            .background(background)
            .focusOutline()
            .semantics { contentDescription = "Select line $number" }
            .selectable(selected, onClick = select)
            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.commit.author,
            Modifier.weight(1f),
            color = metadata,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(row.commit.date.take(10), color = metadata, fontFamily = JetaProgFonts.codeFont)
        Text(
            number.toString(),
            Modifier
                .width(
                    maxOf(Dimensions.gitDiffLineNumberWidth, total.toString().length * Dimensions.gutterDigitWidth).dp,
                ),
            color = if (selected) colors.treeForeground else colors.lineNumberForeground,
            textAlign = TextAlign.End,
            fontFamily = JetaProgFonts.codeFont,
        )
        key(selected) {
            val scroll = if (selected) Modifier.horizontalScroll(rememberScrollState()) else Modifier
            Text(
                if (row.text.length > 4096) row.text.take(4095) + "…" else row.text,
                Modifier.weight(2.6f).then(scroll),
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
