package su.kidoz.jetaprog.app.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.awtClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.MenuBarItem
import su.kidoz.jetaprog.app.ui.components.MenuEntry
import su.kidoz.jetaprog.app.ui.editor.MarkdownPreview
import su.kidoz.jetaprog.app.ui.editor.toSpanStyle
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.syntax.LexerRegistry
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.LightSyntaxTheme
import java.awt.datatransfer.StringSelection

@Composable
internal fun LibraryPanel(
    state: LibraryState,
    dispatch: (LibraryIntent) -> Unit,
    insert: ((String) -> Unit)?,
    openSource: (String, Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val current = state.active
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        if (state.error != null || state.notice != null || state.deleted != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.error ?: state.notice ?: "Deleted ${state.deleted?.name}",
                    Modifier.weight(1f),
                    color = if (state.error != null) colors.error else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.error != null && state.dirty) {
                    IntelliJButton("Retry Save", { dispatch(LibraryIntent.Save) })
                }
                if (state.deleted != null) IntelliJButton("Undo Delete", { dispatch(LibraryIntent.UndoDelete) })
                IntelliJButton("Dismiss", { dispatch(LibraryIntent.Dismiss) })
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val narrow = maxWidth < Dimensions.projectPanelWidth.dp * 2
            var browse by remember(state.editorKey, current?.id, state.kind, state.capture, state.language) {
                mutableStateOf(current == null)
            }
            Row(Modifier.fillMaxSize()) {
                if ((!narrow || browse) && state.capture == null) {
                    LibraryList(
                        state,
                        dispatch,
                        if (narrow) Modifier.fillMaxWidth() else Modifier.width(Dimensions.projectPanelWidth.dp),
                    ) {
                        browse = false
                    }
                    if (!narrow) VerticalDivider(color = colors.divider)
                }
                if (!narrow || !browse || state.capture != null) {
                    when {
                        state.capture != null -> {
                            CaptureOptions(state.capture, dispatch)
                        }

                        current == null -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                IntelliJButton(
                                    state.kind?.let { "New ${it.label}" } ?: "Quick Note",
                                    { dispatch(LibraryIntent.Create(state.kind ?: LibraryKind.NOTE)) },
                                    style = ButtonStyle.PRIMARY,
                                )
                            }
                        }

                        else -> {
                            key(state.editorKey, current.id) {
                                LibraryEditor(
                                    state,
                                    current,
                                    dispatch,
                                    insert,
                                    openSource,
                                    if (narrow) ({ browse = true }) else null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryList(
    state: LibraryState,
    dispatch: (LibraryIntent) -> Unit,
    modifier: Modifier,
    onPick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val results = state.results()
    Column(modifier.background(colors.treeBackground)) {
        Row(Modifier.fillMaxWidth().padding(Spacing.xs.dp), verticalAlignment = Alignment.CenterVertically) {
            IntelliJTextField(state.query, {
                dispatch(LibraryIntent.Search(it))
            }, Modifier.weight(1f), placeholder = "Search title or text")
            val languages = (state.items.map { it.language } + listOfNotNull(state.language)).distinct().sorted()
            MenuBarItem(
                state.kind?.label ?: "Filter",
                buildList {
                    add(MenuEntry("All kinds") { dispatch(LibraryIntent.Filter(null)) })
                    LibraryKind.entries.forEach { kind ->
                        add(MenuEntry(kind.label) { dispatch(LibraryIntent.Filter(kind, state.language)) })
                    }
                    if (languages.isNotEmpty()) {
                        add(null)
                        add(MenuEntry("All languages") { dispatch(LibraryIntent.Filter(state.kind)) })
                        languages.forEach { language ->
                            add(
                                MenuEntry(LanguageId(language).displayName) {
                                    dispatch(LibraryIntent.Filter(state.kind, language))
                                },
                            )
                        }
                    }
                },
            )
        }
        state.language?.let { language ->
            val suffix = if (state.kind == LibraryKind.SNIPPET && language != "plaintext") " + Plain Text" else ""
            Text(
                "${LanguageId(language).displayName}$suffix",
                Modifier.padding(horizontal = Spacing.sm.dp),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            for (scope in LibraryScope.entries) {
                item {
                    Row(
                        Modifier.fillMaxWidth().height(Dimensions.treeNodeHeight.dp).padding(start = Spacing.sm.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            scope.label,
                            Modifier.weight(1f),
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        MenuBarItem(
                            "New",
                            LibraryKind.entries.map { kind ->
                                MenuEntry("New ${kind.label}") { dispatch(LibraryIntent.Create(kind, scope)) }
                            },
                        )
                    }
                }
                val rows = results.filter { it.scope == scope }
                if (rows.isEmpty()) {
                    item {
                        Text(
                            if (state.query.isBlank() && state.kind == null) "No items" else "No matches",
                            Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                            color = colors.textMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                items(rows, key = { it.id }) { item ->
                    val selected = item.id == state.active?.id
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(Dimensions.treeNodeHeight.dp)
                            .background(if (selected) colors.treeSelectionBackground else colors.treeBackground)
                            .clickable {
                                dispatch(LibraryIntent.Pick(item.id))
                                onPick()
                            }.padding(horizontal = Spacing.sm.dp),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val icon =
                            when (item.kind) {
                                LibraryKind.SNIPPET -> Icons.Default.Code
                                LibraryKind.NOTE -> Icons.Default.Description
                                LibraryKind.SCRATCH -> Icons.Default.EditNote
                            }
                        Icon(icon, item.kind.label, Modifier.size(Dimensions.iconMd.dp), tint = colors.textSecondary)
                        Text(
                            item.name,
                            Modifier.weight(1f),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.pinned) {
                            Icon(
                                Icons.Default.Star,
                                "Favorite",
                                Modifier.size(Dimensions.iconSm.dp),
                                tint = colors.warning,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptureOptions(
    capture: Capture,
    dispatch: (LibraryIntent) -> Unit,
) {
    var scope by remember { mutableStateOf(LibraryScope.PROJECT) }
    val colors = LocalIntelliJColors.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text("Save Selection As", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Text(capture.body.take(240), maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.textSecondary)
        IntelliJDropdown(
            scope,
            LibraryScope.entries,
            { scope = it },
            Modifier.width(Dimensions.projectPanelWidth.dp),
            itemToString = { it.label },
            accessibleLabel = "Scope",
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            LibraryKind.entries.forEach { kind ->
                IntelliJButton(kind.label, { dispatch(LibraryIntent.Create(kind, scope)) })
            }
            IntelliJButton("Cancel", { dispatch(LibraryIntent.FromSelection(null)) })
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun LibraryEditor(
    state: LibraryState,
    item: LibraryItem,
    dispatch: (LibraryIntent) -> Unit,
    insert: ((String) -> Unit)?,
    openSource: (String, Int) -> Unit,
    back: (() -> Unit)?,
) {
    val colors = LocalIntelliJColors.current
    val clipboard = LocalClipboard.current
    var preview by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf(item.title) }
    var body by remember { mutableStateOf(item.body) }
    val other = if (item.scope == LibraryScope.PROJECT) LibraryScope.GLOBAL else LibraryScope.PROJECT
    val languages =
        remember(item.language) {
            (LexerRegistry.languages() + listOf("json", "plaintext", "markdown", item.language)).sorted()
        }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(Spacing.xs.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) IntelliJButton("List", back)
            IntelliJTextField(title, { value ->
                title = value
                dispatch(LibraryIntent.Edit(item.id) { it.copy(title = value) })
            }, Modifier.weight(1f), placeholder = item.name)
            IconButton({
                dispatch(LibraryIntent.Edit(item.id) { it.copy(pinned = !it.pinned) })
            }, Modifier.size(Dimensions.tabHeight.dp)) {
                Icon(
                    if (item.pinned) Icons.Default.Star else Icons.Default.StarBorder,
                    if (item.pinned) "Remove favorite" else "Add favorite",
                    Modifier.size(Dimensions.iconLg.dp),
                    tint = if (item.pinned) colors.warning else colors.textSecondary,
                )
            }
            IconButton({
                clipboard.awtClipboard?.setContents(StringSelection(body), null)
            }, Modifier.size(Dimensions.tabHeight.dp)) {
                Icon(
                    Icons.Default.ContentCopy,
                    "Copy",
                    Modifier.size(Dimensions.iconMd.dp),
                    tint = colors.textSecondary,
                )
            }
            if (item.kind == LibraryKind.SNIPPET) {
                IntelliJButton("Insert", {
                    insert?.invoke(body)
                }, enabled = insert != null && body.isNotEmpty(), style = ButtonStyle.PRIMARY)
            } else if (item.language == "markdown") {
                IntelliJButton(if (preview) "Edit" else "Preview", { preview = !preview })
            }
            MenuBarItem(
                "More",
                listOf(
                    MenuEntry("Move to ${other.label}") {
                        if (item.source != null) confirm = true else dispatch(LibraryIntent.Move(item.id))
                    },
                    MenuEntry("Export Copy to Project…") { export = true },
                    null,
                    MenuEntry("Delete") { dispatch(LibraryIntent.Delete(item.id)) },
                ),
            )
        }
        if (confirm) {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Text("Remove link to ${item.source}:${item.line}?", color = colors.textPrimary)
                IntelliJButton("Move", {
                    confirm = false
                    dispatch(LibraryIntent.Move(item.id))
                })
                IntelliJButton("Cancel", { confirm = false })
            }
        }
        if (export) {
            var path by remember { mutableStateOf("") }
            Row(Modifier.fillMaxWidth().padding(Spacing.xs.dp), verticalAlignment = Alignment.CenterVertically) {
                IntelliJTextField(
                    path,
                    { path = it },
                    Modifier.weight(1f),
                    placeholder = "Project-relative path to new file",
                )
                IntelliJButton("Export", {
                    dispatch(LibraryIntent.Export(item.id, path))
                    export = false
                }, enabled = path.isNotBlank())
                IntelliJButton("Cancel", { export = false })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(colors.editorBackground)) {
            if (preview) {
                MarkdownPreview(body)
            } else {
                LibraryText(body, item.language) { value ->
                    body = value
                    dispatch(LibraryIntent.Edit(item.id) { it.copy(body = value) })
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text(
                "${item.scope.label} · ${item.kind.label}",
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            MenuBarItem(
                "Language · ${LanguageId(item.language).displayName}",
                languages.map { language ->
                    MenuEntry(LanguageId(language).displayName) {
                        preview = false
                        dispatch(LibraryIntent.Edit(item.id) { it.copy(language = language) })
                    }
                },
            )
            Text(
                if (state.dirty) "Unsaved" else "Saved",
                color = colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            item.source?.let { path ->
                Text("$path:${item.line}", Modifier.clickable { openSource(path, item.line) }, color = colors.textLink)
            }
        }
    }
}

// Limit full-buffer tokenization on the UI thread when users paste large log files.
private const val HIGHLIGHT_LIMIT = 100_000

@Composable
private fun LibraryText(
    body: String,
    language: String,
    change: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    @Suppress("DEPRECATION")
    val transformation =
        remember(language, colors) {
            val theme = if (colors.isDark) DarkSyntaxTheme else LightSyntaxTheme
            val lexer = LexerRegistry.get(if (language == "json") "javascript" else language)
            VisualTransformation { input ->
                if (lexer == null || input.length > HIGHLIGHT_LIMIT) {
                    return@VisualTransformation VisualTransformation.None.filter(input)
                }
                val text = AnnotatedString.Builder(input)
                for (token in lexer.tokenize(input.text)) {
                    text.addStyle(theme.styleFor(token.type).toSpanStyle(), token.start, token.end)
                }
                TransformedText(text.toAnnotatedString(), OffsetMapping.Identity)
            }
        }
    @Suppress("DEPRECATION")
    BasicTextField(
        value = body,
        onValueChange = change,
        modifier =
            Modifier.fillMaxSize().padding(Spacing.sm.dp).focusRequester(focus).semantics {
                contentDescription = "Item text"
            },
        textStyle = editorTextStyle().copy(color = colors.textPrimary),
        cursorBrush = SolidColor(colors.editorCaret),
        visualTransformation = transformation,
    )
}
