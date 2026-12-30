package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.FailedGridBatch
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlReview
import su.kidoz.jetaprog.app.database.SqlSource
import su.kidoz.jetaprog.app.database.inSchema
import su.kidoz.jetaprog.app.database.scopeLabel
import su.kidoz.jetaprog.app.database.snapshots
import su.kidoz.jetaprog.app.database.summary
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.Dimensions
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
            val native = !review.profile.dialect.isSql
            val noun = if (native) "command" else "statement"
            Text("Review $noun · ${review.profile.name}", color = LocalIntelliJColors.current.textPrimary)
            if (review.profile.production) {
                Text("PRODUCTION · Check the target before running.", color = LocalIntelliJColors.current.warning)
            }
            Text(review.profile.scopeLabel(), color = LocalIntelliJColors.current.textSecondary)
            if (native &&
                !review.profile.readOnly
            ) {
                Text("Writes take effect immediately.", color = LocalIntelliJColors.current.warning)
            }
            if (review.choices.size > 1) {
                IntelliJDropdown(
                    selected,
                    review.choices,
                    { selected = it },
                    label = "Run one $noun",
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
                        native -> "Run now"
                        review.explain -> "Explain"
                        review.transaction == null -> "Run · Auto-commit"
                        else -> "Run · Manual"
                    },
                    { dispatch(SqlIntent.Confirm(review, selected, names.associateWith { values[it].orEmpty() })) },
                    style = if (review.profile.production) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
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
            HistoryList(state, dispatch, search, { search = it }, dismiss)
            IntelliJButton("Close", dismiss)
        }
    }
}

@Composable
internal fun ColumnScope.HistoryList(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    search: String,
    change: (String) -> Unit,
    dismiss: () -> Unit,
) {
    Column(
        Modifier.weight(1f, fill = false).fillMaxWidth().padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJTextField(
            search,
            change,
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
                val timing =
                    run.elapsedMillis
                        ?.let {
                            if (it >=
                                1000
                            ) {
                                " · Slow · $it ms"
                            } else {
                                " · $it ms"
                            }
                        }.orEmpty()
                Text(
                    "${run.time} · ${run.context.profileName} · ${run.outcome}$timing",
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
    }
}

@Composable
internal fun SqlContextBar(
    state: DatabaseState,
    uri: String,
    profile: DatabaseConnectionProfile?,
    scope: SqlScope,
    dispatch: (DatabaseIntent) -> Unit,
    ownerName: String? = null,
    goToOwner: () -> Unit = {},
    selection: Boolean = false,
    definition: (() -> Unit)? = null,
    showHistory: (() -> Unit)? = null,
    warningCount: Int = 0,
    caretOffset: () -> Int = { 0 },
    reveal: () -> Unit,
) {
    var history by remember { mutableStateOf(false) }
    val launchHistory = showHistory ?: { history = true }
    val choice = scope.choices.singleOrNull()?.takeUnless { scope.ambiguous }
    var inspecting by remember(uri, profile, choice) { mutableStateOf(false) }
    val inspect = IdeContextMenuItem("Inspect SQL…", { inspecting = true }, enabled = choice != null)
    if (inspecting && profile != null && choice != null) {
        SqlToolsDialog(state, profile, uri, choice, caretOffset(), dispatch) { inspecting = false }
    }
    val tx = state.transaction
    var transactionMenu by remember(tx?.token) { mutableStateOf(false) }
    var decision by remember(tx?.token) { mutableStateOf<Boolean?>(null) }
    val shortcut = editorBindings().label(EditorActions.RUN_SQL)
    val colors = LocalIntelliJColors.current
    val current = state.run?.takeIf { it.choice.source?.uri == uri && it.context.profileId == profile?.id }
    val tool = if (profile?.dialect?.isSql == false) "command" else "statement"
    val scopeName =
        profile?.let {
            when (it.dialect) {
                DatabaseDialect.POSTGRESQL -> {
                    "${it.database} · ${it.defaultSchema.ifBlank { "server search path" }}"
                }

                DatabaseDialect.STARROCKS -> {
                    listOf(it.catalog, it.database)
                        .filter(String::isNotBlank)
                        .joinToString(".")
                }

                DatabaseDialect.REDIS -> {
                    "DB ${it.database}"
                }

                DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE,
                DatabaseDialect.SQLITE, DatabaseDialect.MYSQL, DatabaseDialect.MARIADB, DatabaseDialect.MONGODB,
                -> {
                    it.database
                }
            }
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
                "No $tool"
            }

            scope.ambiguous || scope.choices.size > 1 -> {
                "Review $tool"
            }

            else -> {
                (if (selection) "Selection · " else "") +
                    scope.choices
                        .single()
                        .location
                        .substringAfterLast(" · ")
            }
        }
    val canBegin = profile != null && !profile.readOnly && profile.dialect == DatabaseDialect.POSTGRESQL && tx == null
    val executing = state.operation == DatabaseOperation.EXECUTING
    BoxWithConstraints(Modifier.fillMaxWidth().background(colors.surface)) {
        val manualSpace = if (tx == null) 0 else Dimensions.databaseProfilePickerWidth
        val breakpoint = (Dimensions.databaseConsoleBarCompactWidth + manualSpace).dp
        val compact = maxWidth / LocalDensity.current.fontScale < breakpoint
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (profile?.production == true) {
                CompactTag("PRODUCTION", colors.errorMuted, colors.error, prominent = true)
            }
            if (tx == null && profile?.dialect?.isSql == true && !compact) {
                CompactTag("Auto-commit", colors.surfaceContainer, colors.textSecondary, prominent = true)
            }
            if (tx?.uri == uri) {
                val status =
                    state.transactionStatus?.label
                        ?: when {
                            tx.changes != null -> "Manual · ${tx.changes.size} local"
                            tx.gridUpdates > 0 -> "Manual · ${tx.gridUpdates} pending"
                            tx.statements > 0 -> "Manual · review changes"
                            else -> "Manual"
                        }
                if (compact) {
                    IntelliJButton(status, { transactionMenu = true })
                } else {
                    CompactTag(status, colors.warningMuted, colors.warning, prominent = true)
                    IntelliJButton(
                        "Commit…",
                        { decision = true },
                        enabled = !state.isBusy && tx.changes == null,
                    )
                    IntelliJButton("Rollback…", { decision = false }, enabled = !state.isBusy)
                }
            } else if (tx != null) {
                IntelliJButton("Go to ${tx.owner}", goToOwner)
            }
            if (executing && current == null && tx?.uri != uri) {
                val run = state.run
                val origin = run?.choice?.source?.name ?: run?.context?.profileName.orEmpty()
                Text("Running · $origin", color = colors.warning)
            }
            Text(
                listOfNotNull(scopeName, label, shortcut?.takeIf { profile != null && !compact && !executing })
                    .joinToString(" · "),
                color = colors.textPrimary,
            )
            if (current != null &&
                !compact
            ) {
                Text(
                    state.result?.let { "${it.elapsedMillis} ms" } ?: current.outcome,
                    color = colors.textSecondary,
                )
            }
            if (warningCount > 0) {
                IntelliJButton(
                    if (warningCount == 1) "1 SQL warning" else "$warningCount SQL warnings",
                    { inspecting = true },
                )
            }
            if (canBegin) {
                IntelliJButton(
                    "Begin",
                    { dispatch(SqlIntent.Begin(uri, profile.id, ownerName ?: uri.substringAfterLast('/'))) },
                    enabled = !state.isBusy,
                )
            }
            if (compact) {
                DatabaseActions("Statement actions") {
                    add(IdeContextMenuItem("History", launchHistory))
                    if (profile?.dialect?.isSql == true) {
                        add(inspect)
                        if (definition != null) add(IdeContextMenuItem("Go to definition", definition))
                        add(IdeContextMenuItem("Find in loaded objects", reveal))
                    }
                }
            } else {
                IntelliJButton("History", launchHistory)
                if (profile?.dialect?.isSql == true) {
                    if (definition != null) {
                        IntelliJButton("Definition", definition)
                        DatabaseActions(
                            "Statement actions",
                        ) {
                            add(inspect)
                            add(IdeContextMenuItem("Find in loaded objects", reveal))
                        }
                    } else {
                        IntelliJButton("Find in loaded objects", reveal)
                        DatabaseActions("Statement actions") { add(inspect) }
                    }
                }
            }
        }
    }
    if (transactionMenu && tx?.uri == uri) {
        IntelliJDialog(onDismissRequest = { transactionMenu = false }) {
            Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text(tx.summary(), color = colors.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJButton("Cancel", { transactionMenu = false })
                    IntelliJButton("Commit…", {
                        transactionMenu = false
                        decision = true
                    }, enabled = !state.isBusy && tx.changes == null)
                    IntelliJButton("Rollback…", {
                        transactionMenu = false
                        decision = false
                    }, enabled = !state.isBusy)
                }
            }
        }
    }
    if (history) SqlHistory(state, dispatch) { history = false }
    val commit = decision
    if (commit != null && tx?.uri == uri) {
        val verb = if (commit) "Commit" else "Roll back"
        IntelliJDialog(onDismissRequest = { decision = null }) {
            Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text(
                    "$verb all changes to ${profile?.workspaceName} · ${profile?.scopeLabel()}?",
                    color = colors.textPrimary,
                )
                Text(tx.summary(), color = colors.textSecondary)
                if (tx.activity.isNotEmpty()) {
                    Text("Recent successful statements", color = colors.textSecondary)
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        tx.activity.forEach { line ->
                            Text(line, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJButton("Cancel", { decision = null })
                    IntelliJButton(verb, {
                        decision = null
                        dispatch(SqlIntent.Finish(tx.token, commit))
                    }, enabled = !state.isBusy, style = if (commit) ButtonStyle.PRIMARY else ButtonStyle.DANGER)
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
    view: ResultView = ResultView.RESULTS,
    switch: (ResultView) -> Unit = {},
) {
    val pinned = state.pinned
    val pins = state.snapshots()
    val latest = state.run?.let { run -> state.result?.let { PinnedResult(run, it) } }
    val snapshots = (listOfNotNull(latest) + pins).distinctBy { it.run.id }.filter { it.result.columns.isNotEmpty() }
    val plans = snapshots.filter { it.run.context.explain }.sortedByDescending { it.run.id }
    val sources =
        pins.filter {
            !it.run.context.explain && it.run.serverPage == null && it.run.id != latest?.run?.id &&
                it.result.columns.isNotEmpty()
        }
    val editable =
        latest?.run?.table != null && state.transaction != null && !state.showPinned &&
            latest.run.transaction == state.transaction.token && state.transaction.changes == null && !state.isBusy
    var syncing by remember(latest?.run?.id) { mutableStateOf(false) }
    var comparingPlans by remember { mutableStateOf(false) }
    if (comparingPlans && plans.size >= 2) {
        androidx.compose.runtime.key(plans.map { it.run.id }) { PlanComparison(plans) { comparingPlans = false } }
    }
    if (syncing && editable && sources.isNotEmpty()) {
        androidx.compose.runtime.key(sources.map { it.run.id }) {
            RowSyncDialog(sources, latest, dispatch) { syncing = false }
        }
    }
    var comparing by remember { mutableStateOf(false) }
    if (comparing && snapshots.size >= 2) CompareResults(snapshots) { comparing = false }
    val current = if (state.showPinned) pinned?.run else state.run
    val colors = LocalIntelliJColors.current
    var source by remember(current?.id) { mutableStateOf(false) }
    val paging = state.operation == DatabaseOperation.PAGING
    val running = state.operation == DatabaseOperation.EXECUTING || paging
    val draftLabel =
        when {
            showInput -> "Hide input"
            state.panelEdited -> "Resume draft"
            state.panelProfile?.dialect?.isSql == false -> "Command"
            else -> "SQL"
        }
    val canPreview =
        current?.gridUpdate == true && !state.showPinned &&
            current.transaction == state.transaction?.token && state.transaction?.preview != null
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth / LocalDensity.current.fontScale < Dimensions.databaseConsoleBarCompactWidth.dp
        FlowRow(
            Modifier.fillMaxWidth().padding(Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            state.failedBatch?.let { batch ->
                var reviewing by remember(batch) { mutableStateOf(false) }
                IntelliJButton("Failed edits…", { reviewing = true })
                if (reviewing) {
                    FailedEdits(batch, { dispatch(SqlIntent.ForgetFailedBatch(batch)) }) { reviewing = false }
                }
            }
            if (running && !showInput) {
                IntelliJButton("Stop", { dispatch(DatabaseIntent.CancelOperation) }, style = ButtonStyle.DANGER)
            }
            pins.forEach { snapshot ->
                val entry = snapshot.run
                val title = entry.objectName?.let { "${it.take(20)} #${entry.id}" } ?: "Pinned #${entry.id}"
                SnapshotTab(title, state.showPinned && pinned?.run?.id == entry.id) {
                    dispatch(SqlIntent.SelectPin(entry.id))
                }
            }
            val retained = pins.any { it.run.id == state.run?.id }
            if (!retained || state.run?.previewLimit != null || !state.showPinned) {
                SnapshotTab(state.run?.let { "Run #${it.id}" } ?: "Console", !state.showPinned) {
                    dispatch(SqlIntent.ShowPinned(false))
                }
            }
            if (state.showPinned && !compact) {
                IntelliJButton("Unpin", { dispatch(SqlIntent.Unpin) })
            } else if (!state.showPinned && !retained && state.result != null && state.transaction?.changes == null) {
                IntelliJButton("Pin", { dispatch(SqlIntent.Pin) }, enabled = !paging)
            }
            if (current != null && !running && (!compact || !state.panelEdited)) {
                IntelliJButton("View source", { source = true })
            }
            if (state.transaction == null && (!compact || state.panelEdited || showInput) && !running) {
                IntelliJButton(draftLabel, toggleInput)
            }
            if (canPreview) {
                IntelliJButton(
                    "Preview again",
                    { dispatch(SqlIntent.ReopenPreview) },
                    enabled = !state.isBusy,
                )
            }
            val views = state.views(current)
            val inline = !compact && current != null
            if (inline) {
                WorkspaceTabs(views, view, switch)
            } else if (view != ResultView.RESULTS) {
                IntelliJButton("Results", { switch(ResultView.RESULTS) })
            }
            DatabaseActions("Result actions") {
                if (!inline) {
                    for (option in views) {
                        if (option != ResultView.RESULTS && option != ResultView.HISTORY) {
                            add(IdeContextMenuItem(option.title, { switch(option) }, enabled = option != view))
                        }
                    }
                    add(IdeContextMenuItem("History", history))
                }
                if (snapshots.size > 1) add(IdeContextMenuItem("Compare results…", { comparing = true }))
                if (plans.size >= 2) add(IdeContextMenuItem("Compare plans…", { comparingPlans = true }))
                if (editable && sources.isNotEmpty()) {
                    add(IdeContextMenuItem("Synchronize rows…", { syncing = true }))
                }
                if (compact) {
                    if (state.showPinned) add(IdeContextMenuItem("Unpin", { dispatch(SqlIntent.Unpin) }))
                    if (current != null &&
                        (state.panelEdited || running)
                    ) {
                        add(IdeContextMenuItem("View source", { source = true }))
                    }
                    if (state.transaction == null && !showInput &&
                        (!state.panelEdited || running)
                    ) {
                        add(IdeContextMenuItem(draftLabel, toggleInput))
                    }
                }
                if (current?.choice?.source != null) {
                    add(IdeContextMenuItem("Go to statement", { dispatch(SqlIntent.ShowSource(current.choice)) }))
                }
                add(
                    IdeContextMenuItem(
                        "Clear latest result",
                        { dispatch(DatabaseIntent.ClearResult) },
                        enabled = !state.isBusy && !state.showPinned && !showInput,
                    ),
                )
            }
        }
    }
    if (current != null) {
        val status =
            when {
                state.operation == DatabaseOperation.EXPORTING -> "Exporting…"
                state.operation == DatabaseOperation.IMPORTING -> "Importing…"
                paging && !state.showPinned -> "Fetching…"
                current.transaction == null -> current.outcome
                current.transaction == state.transaction?.token -> "Manual · ${current.outcome}"
                else -> current.sessionOutcome ?: "Session closed"
            }
        val origin = "${current.context.profileName} · ${current.target}"
        Row(
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceElevated)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (current.context.production) {
                Text("PROD", color = colors.error, fontSize = 12.sp)
            } else if (current.context.environment.badge
                    .isNotEmpty()
            ) {
                Text(
                    current.context.environment.badge,
                    color = environmentColor(current.context.environment),
                    fontSize = 12.sp,
                )
            }
            Text(
                origin,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                fontSize = 12.sp,
            )
            val session = state.transaction
            if (session != null && (session.gridUpdates > 0 || session.changes != null)) {
                val pending =
                    buildList {
                        if (current.transaction != session.token) add("Other tab")
                        session.changes?.let { add("${it.size} local") }
                        if (session.gridUpdates > 0) add("${session.gridUpdates} uncommitted")
                    }
                Text(pending.joinToString(" · "), color = colors.warning, fontSize = 12.sp)
            }
            Text(status, color = colors.textSecondary, fontSize = 12.sp)
        }
        if (source) CapturedSource(state, current, dispatch) { source = false }
    }
}

@Composable
private fun FailedEdits(
    batch: FailedGridBatch,
    forget: () -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text("${batch.summary} · previous transaction closed", color = colors.warning)
            Text(batch.target, color = colors.textPrimary)
            Text(
                "Preview the table again. Match records by key and check current values before re-entering any edits.",
                color = colors.textSecondary,
            )
            Text("Only the last failed batch is kept in memory. Nothing is replayed.", color = colors.textSecondary)
            SelectionContainer(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(batch.details, color = colors.textPrimary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Close", dismiss)
                IntelliJButton("Copy report", { copyToClipboard(batch.target + "\n" + batch.details) })
                IntelliJButton("Forget report", forget, style = ButtonStyle.DANGER)
            }
        }
    }
}

@Composable
internal fun SnapshotTab(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    select: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Box(
        modifier
            .width(IntrinsicSize.Max)
            .focusOutline()
            .selectable(active, role = Role.Tab, onClick = select)
            .background(if (active) colors.tabBackgroundSelected else colors.surface),
    ) {
        Text(
            label,
            color = if (active) colors.textPrimary else colors.textSecondary,
            modifier = Modifier.padding(Spacing.sm.dp),
            fontSize = 12.sp,
        )
        if (active) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(Dimensions.activeRule.dp)
                    .background(colors.accent),
            )
        }
    }
}

@Composable
private fun CapturedSource(
    state: DatabaseState,
    run: su.kidoz.jetaprog.app.database.SqlRun,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val profile =
        state.profiles.find { it.id == run.context.profileId && it.inSchema(run.schema).scopeLabel() == run.target }
    IntelliJDialog(onDismissRequest = dismiss) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text("Run #${run.id} · ${run.context.profileName} · ${run.time}", color = colors.textPrimary)
            Text(run.target, color = colors.textSecondary)
            if (run.context.explain) Text("Explain · original statement", color = colors.textSecondary)
            if (run.choice.source != null) Text(run.choice.location, color = colors.textSecondary)
            SelectionContainer(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(run.choice.sql, color = colors.textPrimary)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Close", dismiss)
                if (run.choice.source != null) {
                    IntelliJButton("Go to statement", {
                        dispatch(SqlIntent.ShowSource(run.choice))
                        dismiss()
                    })
                }
                if (!run.gridUpdate) {
                    IntelliJButton(if (profile == null) "Target unavailable" else "Open copy", {
                        dispatch(DatabaseIntent.OpenSqlConsole(run.context.profileId, run.choice.sql, run.schema))
                        dismiss()
                    }, enabled = profile != null)
                }
            }
        }
    }
}
