package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun highlightedMatch(
    text: String,
    start: Int,
    length: Int,
): AnnotatedString {
    val colors = LocalIntelliJColors.current
    return remember(text, start, length, colors) {
        buildAnnotatedString {
            append(text)
            val style = SpanStyle(background = colors.selectionBackground, fontWeight = FontWeight.Bold)
            addStyle(style, start, start + length)
        }
    }
}

@Composable
internal fun ColumnScope.RemoteSearchPanel(
    state: RemoteSearchState,
    list: LazyListState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val query = state.query
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (state.results == null) focus.requestFocus() }

    fun configure(next: SearchQuery) = dispatch(SearchIntent.Configure(next))
    val problem = query.problem
    val submit =
        Modifier.onPreviewKeyEvent {
            if (it.key == Key.Enter && it.type == KeyEventType.KeyDown && problem == null) {
                dispatch(SearchIntent.Run)
                true
            } else {
                false
            }
        }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        IntelliJButton(
            "File names",
            { configure(query.copy(contents = false)) },
            style = if (query.contents) ButtonStyle.SECONDARY else ButtonStyle.PRIMARY,
        )
        IntelliJButton(
            "File contents",
            { configure(query.copy(contents = true)) },
            style = if (query.contents) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
        )
        Text(
            "/${query.folder}",
            Modifier.weight(1f),
            color = colors.textSecondary,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.Bottom) {
        IntelliJTextField(
            query.term,
            { configure(query.copy(term = it)) },
            modifier = Modifier.weight(1.3f),
            label = "Find",
            placeholder = if (query.contents) "Literal text" else "Part of a file name",
            inputModifier = submit.focusRequester(focus),
        )
        IntelliJTextField(
            query.mask,
            { configure(query.copy(mask = it)) },
            modifier = Modifier.weight(1f),
            label = "File mask",
            placeholder = "*.kt, *.java",
            inputModifier = submit,
        )
        IntelliJButton("Search", { dispatch(SearchIntent.Run) }, enabled = problem == null, style = ButtonStyle.PRIMARY)
    }
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        IntelliJCheckbox(query.recursive, { configure(query.copy(recursive = it)) }, label = "Subfolders")
        IntelliJCheckbox(query.caseSensitive, { configure(query.copy(caseSensitive = it)) }, label = "Match case")
        IntelliJCheckbox(query.word, { configure(query.copy(word = it)) }, label = "Whole words")
    }
    HorizontalDivider(color = colors.border)
    val results = state.results
    if (results == null) {
        val invalid = problem != null && query.term.isNotEmpty()
        val hint = if (query.contents) "Search UTF-8 files on the host." else "Search file names on the host."
        Text(if (invalid) problem else hint, color = if (invalid) colors.error else colors.textSecondary)
        return
    }
    val count =
        when (results.hits.size) {
            0 -> "No matches"
            1 -> "1 match"
            else -> "${results.hits.size} matches"
        }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$count · ${results.checked} checked · ${results.skipped} skipped",
            Modifier.weight(1f),
            color = colors.textSecondary,
        )
        if (query.contents && results.hits.isNotEmpty()) {
            IntelliJButton("Replace…", { dispatch(ReplaceIntent.Open) }, enabled = state.canReplace)
        }
    }
    if (results.limited) {
        Text("Partial results. Narrow the folder or file mask.", color = colors.warning)
    }
    LazyColumn(
        Modifier.weight(1f, fill = false).fillMaxWidth().background(colors.editorBackground),
        state = list,
    ) {
        items(results.hits) { hit ->
            ResultRow(hit, hit.path in state.outdated, dispatch)
        }
    }
}

@Composable
private fun ResultRow(
    hit: SearchHit,
    outdated: Boolean,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val position = hit.position
    Row(
        Modifier.fillMaxWidth().padding(Spacing.sm.dp),
        horizontalArrangement = space,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .focusOutline()
                .semantics { contentDescription = "Preview $position" }
                .clickable(enabled = !outdated, onClickLabel = "Preview") {
                    dispatch(SearchIntent.Show(hit, false))
                },
        ) {
            val text = hit.prefix + hit.match + hit.suffix
            if (hit.line > 0) {
                Text(position, color = colors.accent, fontFamily = JetaProgFonts.codeFont)
            } else if ('/' in hit.path) {
                Text(hit.path.substringBeforeLast('/') + "/", color = colors.textSecondary)
            }
            Text(
                highlightedMatch(text, hit.prefix.length, hit.match.length),
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
        if (outdated) {
            Text("Search again", color = colors.warning)
        } else {
            IntelliJButton(
                "Edit",
                { dispatch(SearchIntent.Show(hit, true)) },
                Modifier.semantics { contentDescription = "Edit $position" },
            )
        }
    }
    HorizontalDivider(color = colors.border)
}
