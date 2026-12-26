package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlReview
import su.kidoz.jetaprog.app.database.SqlSource
import su.kidoz.jetaprog.app.database.inSchema
import su.kidoz.jetaprog.app.database.scopeLabel
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.SqlParameters
import su.kidoz.jetaprog.database.SqlStatementExtractor
import su.kidoz.jetaprog.editor.state.EditorState

internal fun DatabaseState.inlineTiming(editor: EditorState): Pair<Int, Long>? {
    val completed = run ?: return null
    val source = completed.choice.source ?: return null
    val elapsed = result?.elapsedMillis ?: return null
    if (source.uri != editor.activeTab?.uri?.value || source.version != editor.documentVersion ||
        profileForDocument(source.uri)?.id != completed.context.profileId ||
        !editor.content.startsWith(completed.choice.sql, source.offset)
    ) {
        return null
    }
    return (source.offset + completed.choice.sql.lastIndex) to elapsed
}

internal class SqlScope(
    val choices: List<SqlChoice>,
    val ambiguous: Boolean,
) {
    val highlight: IntRange?
        get() =
            choices.singleOrNull()?.takeUnless { ambiguous }?.let { choice ->
                choice.source?.let { it.offset until it.offset + choice.sql.length }
            }
}

internal fun sqlScope(
    editor: EditorState,
    dialect: DatabaseDialect,
): SqlScope {
    val tab = editor.activeTab ?: return SqlScope(emptyList(), false)
    val document = TextDocumentAdapter(editor)
    val cursor = editor.cursor
    val caret = document.offsetAt(cursor.position)
    val selection =
        if (cursor.hasSelection) {
            document.offsetAt(cursor.selectionStart) until
                document.offsetAt(cursor.selectionEnd)
        } else {
            null
        }
    val start = selection?.first ?: 0
    val text = if (selection == null) editor.content else editor.content.substring(selection)
    val statements = SqlStatementExtractor.splitStatements(text, dialect)
    val atCaret =
        statements.lastOrNull {
            val end = it.endOffset + if (text.getOrNull(it.endOffset) == ';') 1 else 0
            caret in it.startOffset..end
        }
    val ambiguous = selection == null && atCaret == null
    val candidates = if (selection != null || atCaret == null) statements else listOf(atCaret)
    var line = 1
    var scanned = 0
    return SqlScope(
        candidates.map {
            val offset = start + it.startOffset
            while (scanned < offset) {
                if (editor.content[scanned++] == '\n') line++
            }
            SqlChoice(it.sql, SqlSource(tab.uri.value, editor.documentVersion, offset, line, tab.name))
        },
        ambiguous,
    )
}

@Composable
internal fun SqlReviewDialog(
    review: SqlReview,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val dismiss = { dispatch(SqlIntent.CancelReview) }
    var selected by remember(review) { mutableStateOf(review.choices.first()) }
    val names = remember(selected) { SqlParameters.parse(selected.sql, review.profile.dialect).names.distinct() }
    var values by remember(selected) { mutableStateOf(emptyMap<String, String>()) }
    IntelliJDialog(onDismissRequest = dismiss) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text("Review statement · ${review.profile.name}", color = LocalIntelliJColors.current.textPrimary)
            Text(review.profile.scopeLabel(), color = LocalIntelliJColors.current.textSecondary)
            if (review.choices.size > 1) {
                IntelliJDropdown(
                    selected,
                    review.choices,
                    { selected = it },
                    label = "Run one statement",
                    itemToString = { "${it.location} ${it.sql.take(80).replace('\n', ' ')}" },
                )
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(selected.sql, color = LocalIntelliJColors.current.textPrimary)
                names.forEach { name ->
                    IntelliJTextField(values[name].orEmpty(), { values = values + (name to it) }, label = ":$name")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Cancel", dismiss)
                IntelliJButton(
                    when {
                        review.explain -> "Explain"
                        review.transaction == null -> "Run · Auto-commit"
                        else -> "Run · Manual"
                    },
                    { dispatch(SqlIntent.Confirm(review, selected, names.associateWith { values[it].orEmpty() })) },
                    style = ButtonStyle.PRIMARY,
                )
            }
        }
    }
}

@Composable
internal fun SqlHistory(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    IntelliJDialog(onDismissRequest = dismiss) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJTextField(
                search,
                { search = it },
                label = "Session history",
                placeholder = "Search command or connection",
            )
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                val matches =
                    state.history.filter {
                        it.choice.sql.contains(search, true) || it.context.profileName.contains(search, true)
                    }
                if (matches.isEmpty()) Text("No matching queries", color = LocalIntelliJColors.current.textSecondary)
                matches.forEach { run ->
                    val available =
                        state.profiles.any {
                            it.id == run.context.profileId && it.inSchema(run.schema).scopeLabel() == run.target
                        }
                    Text(
                        "${run.time} · ${run.context.profileName} · ${run.outcome}",
                        color = LocalIntelliJColors.current.textSecondary,
                    )
                    Text(run.choice.sql, maxLines = 3, color = LocalIntelliJColors.current.textPrimary)
                    IntelliJButton(
                        if (available) "Open in new console" else "Connection unavailable",
                        {
                            dispatch(DatabaseIntent.OpenSqlConsole(run.context.profileId, run.choice.sql, run.schema))
                            dismiss()
                        },
                        enabled = available,
                    )
                }
            }
            IntelliJButton("Close", dismiss)
        }
    }
}

@Composable
internal fun SqlContextBar(
    state: DatabaseState,
    uri: String,
    profile: DatabaseConnectionProfile?,
    scope: SqlScope,
    dispatch: (DatabaseIntent) -> Unit,
    reveal: () -> Unit,
) {
    var history by remember { mutableStateOf(false) }
    var confirmCommit by remember(state.transaction?.token) { mutableStateOf(false) }
    val tx = state.transaction
    val shortcut = editorBindings().label(EditorActions.RUN_SQL)
    val current = state.run?.takeIf { it.choice.source?.uri == uri && it.context.profileId == profile?.id }
    val colors = LocalIntelliJColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tx?.uri == uri) {
            Text("Manual", color = colors.warning)
            IntelliJButton("Commit…", { confirmCommit = true }, enabled = !state.isBusy)
            IntelliJButton("Rollback", { dispatch(SqlIntent.Finish(tx.token, false)) }, enabled = !state.isBusy)
        } else if (tx != null) {
            Text("Manual transaction in another tab", color = colors.warning)
        }
        val label =
            when {
                profile == null && uri in state.documentProfileBindings -> {
                    "Connection removed"
                }

                profile == null -> {
                    "Choose connection"
                }

                scope.choices.isEmpty() -> {
                    "No statement"
                }

                scope.ambiguous || scope.choices.size > 1 -> {
                    "Review statement"
                }

                else -> {
                    scope.choices
                        .first()
                        .location
                        .substringAfterLast(" · ")
                }
            }
        val schema =
            profile?.let {
                if (it.dialect == DatabaseDialect.POSTGRESQL) {
                    it.defaultSchema.ifBlank { "server search path" }
                } else {
                    it.database.ifBlank { it.catalog }
                }
            }
        Text(
            listOfNotNull(
                schema,
                label,
                shortcut?.takeIf {
                    profile != null
                },
            ).joinToString(" · "),
            color = colors.textSecondary,
        )
        if (current != null) {
            val status = state.result?.let { "${it.elapsedMillis} ms" } ?: current.outcome
            Text("Last · $status", color = colors.textSecondary)
        }
        IntelliJButton("History", { history = true })
        if (profile != null) {
            if (profile.dialect.isSql) IntelliJButton("Reveal", reveal)
            if (!profile.readOnly && profile.dialect == DatabaseDialect.POSTGRESQL && tx == null) {
                IntelliJButton("Begin", { dispatch(SqlIntent.Begin(uri, profile.id)) }, enabled = !state.isBusy)
            }
        }
    }
    if (history) SqlHistory(state, dispatch) { history = false }
    if (confirmCommit && tx?.uri == uri) {
        IntelliJDialog(onDismissRequest = { confirmCommit = false }) {
            Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text("Commit all changes to ${profile?.name} · ${profile?.scopeLabel()}?", color = colors.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJButton("Cancel", { confirmCommit = false })
                    IntelliJButton("Commit", {
                        confirmCommit = false
                        dispatch(SqlIntent.Finish(tx.token, true))
                    })
                }
            }
        }
    }
}

@Composable
internal fun ResultTabs(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    showInput: Boolean,
    toggleInput: () -> Unit,
    history: () -> Unit,
) {
    val pinned = state.pinned
    val current = if (state.showPinned) pinned?.run else state.run
    val style = ButtonStyle.PRIMARY
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.operation == DatabaseOperation.EXECUTING && !showInput) {
            IntelliJButton("Stop", { dispatch(DatabaseIntent.CancelOperation) }, style = ButtonStyle.DANGER)
        }
        if (pinned != null) {
            IntelliJButton(
                "Pinned #${pinned.run.id}",
                { dispatch(SqlIntent.ShowPinned(true)) },
                style = if (state.showPinned) style else ButtonStyle.SECONDARY,
            )
            if (state.run?.id != pinned.run.id) {
                IntelliJButton(
                    state.run?.let { "Run #${it.id}" } ?: "Console",
                    { dispatch(SqlIntent.ShowPinned(false)) },
                    style = if (state.showPinned) ButtonStyle.SECONDARY else style,
                )
            }
        }
        if (state.showPinned) {
            IntelliJButton("Unpin", { dispatch(SqlIntent.Unpin) })
        } else if (pinned == null && state.result != null) {
            IntelliJButton("Pin", { dispatch(SqlIntent.Pin) })
        }
        if (current?.choice?.source != null) {
            IntelliJButton(current.choice.location, { dispatch(SqlIntent.ShowSource(current.choice)) })
        }
        val inputLabel = if (state.panelProfile?.dialect?.isSql == false) "Command" else "SQL"
        if (state.transaction == null) IntelliJButton(if (showInput) "Hide $inputLabel" else inputLabel, toggleInput)
        IntelliJButton("History", history)
        if (!showInput && !state.showPinned) {
            IntelliJButton("Clear", { dispatch(DatabaseIntent.ClearResult) }, enabled = !state.isBusy)
        }
        if (current != null) {
            val mode =
                when (current.transaction) {
                    null -> ""
                    state.transaction?.token -> " · Manual"
                    else -> " · Session closed"
                }
            Text("${current.target}$mode", color = LocalIntelliJColors.current.textSecondary)
        }
    }
}
