package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.ADMIN_LIMIT
import su.kidoz.jetaprog.app.database.AdminPage
import su.kidoz.jetaprog.app.database.AdminRequest
import su.kidoz.jetaprog.app.database.AdminSnapshot
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.adminPages
import su.kidoz.jetaprog.app.database.draft
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseDialect

@Composable
internal fun DatabaseAdminDialog(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    close: () -> Unit,
) {
    val profile = state.selectedProfile ?: return
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val colors = LocalIntelliJColors.current
    var page by remember(profile) { mutableStateOf(AdminPage.PROFILE) }
    DisposableEffect(profile, page) { onDispose { dispatch(SqlIntent.ClearAdmin) } }
    IntelliJDialog(
        onDismissRequest = close,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = Dimensions.dialogFilePickerWidth.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Database tools · ${profile.workspaceName}", color = colors.textPrimary)
            Text("${profile.dialect.displayName} · ${profile.targetSummary()}", color = colors.textSecondary)
            FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                for (option in profile.dialect.adminPages) {
                    IntelliJButton(
                        option.title,
                        { page = option },
                        modifier = Modifier.semantics { selected = option == page },
                        style = if (option == page) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                        enabled = !state.isBusy || option == page,
                    )
                }
            }
            key(profile, page) {
                when (page) {
                    AdminPage.PROFILE -> QueryProfileView(state, profile.id, dispatch)
                    AdminPage.MONITOR -> DatabaseMonitorView(state, profile, dispatch)
                    else -> AdminCatalog(state, page, dispatch, close)
                }
            }
            IntelliJButton("Close", close)
        }
    }
}

@Composable
private fun ColumnScope.AdminCatalog(
    state: DatabaseState,
    page: AdminPage,
    dispatch: (DatabaseIntent) -> Unit,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val profile = state.selectedProfile ?: return
    val sessions = page == AdminPage.SESSIONS
    val owners = state.schemas.map { it.name }
    if (!sessions && owners.isEmpty()) {
        Text("Load the connection’s objects in Database, then reopen this page.", color = colors.textSecondary)
        return
    }
    var owner by remember(owners) { mutableStateOf(if (sessions) null else owners.first()) }
    val snapshot =
        state.admin?.takeIf {
            it.request.profile == profile && it.request.page == page && it.request.schema == owner
        }
    val section = if (page == AdminPage.MAINTENANCE) "tables" else page.title.lowercase()
    var filter by remember(owner) { mutableStateOf("") }
    val allowed = state.transaction == null && state.review == null && !state.isBusy
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        if (!sessions) {
            IntelliJDropdown(owner.orEmpty(), owners, {
                owner = it
                dispatch(SqlIntent.ClearAdmin)
            }, Modifier.weight(1f), accessibleLabel = "Catalog schema", enabled = !state.isBusy)
        }
        IntelliJTextField(
            filter,
            { filter = it },
            placeholder = "Filter $section",
            modifier = Modifier.weight(1f),
            inputModifier = Modifier.semantics { contentDescription = "Filter $section" },
        )
        val action = if (snapshot == null) "Load" else "Refresh"
        IntelliJButton("$action $section", {
            dispatch(SqlIntent.ReadAdmin(AdminRequest(profile, page, owner)))
        }, enabled = allowed)
    }
    if (!allowed) {
        Text(
            if (state.isBusy) "Database busy…" else "Finish the transaction or review before loading metadata.",
            color = colors.warning,
        )
    }
    if (snapshot?.result == null) {
        val hint =
            if (sessions) {
                "Load visible sessions in this database. The monitor excludes its own connection and SQL text."
            } else {
                if (page == AdminPage.MAINTENANCE) {
                    "Inspect table metadata. Refreshing optimizer statistics requires a separate console run."
                } else {
                    "Load visible definitions from this schema. Access depends on your database permissions."
                }
            }
        val message =
            when {
                snapshot == null -> hint
                state.isBusy -> "Loading…"
                else -> state.error ?: "No snapshot loaded. Refresh to try again."
            }
        Text(message, color = colors.textSecondary)
        return
    }
    key(snapshot, filter) {
        val restricted = page == AdminPage.MAINTENANCE && state.schemas.any { it.name == owner && it.isSystem }
        if (restricted) Text("System schema · inspection only", color = colors.textSecondary)
        AdminRows(snapshot, filter, allowed && !restricted) { sql ->
            dispatch(DatabaseIntent.OpenSqlConsole(profile.id, sql, owner))
            close()
        }
    }
}

@Composable
private fun ColumnScope.AdminRows(
    snapshot: AdminSnapshot,
    filter: String,
    allowed: Boolean,
    open: (String) -> Unit,
) {
    val result = snapshot.result ?: return
    val request = snapshot.request
    val sessions = request.page == AdminPage.SESSIONS
    val pg = request.profile.dialect == DatabaseDialect.POSTGRESQL
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val matches =
        result.rows.filter { row ->
            row.take(if (sessions) 5 else 4).any { it?.contains(filter.trim(), true) == true }
        }
    var chosen by remember { mutableStateOf(0) }
    val count = if (result.truncated) "the first $ADMIN_LIMIT" else "${result.rows.size}"
    Text(
        "Snapshot · ${snapshot.time}     Showing ${matches.size} of $count     ${result.elapsedMillis} ms",
        color = if (result.truncated) colors.warning else colors.textSecondary,
    )
    if (result.warnings.isNotEmpty()) {
        Text(
            "Some information may be incomplete. Drafts are disabled.",
            color = colors.warning,
        )
    }
    if (matches.isEmpty()) {
        Text(if (result.rows.isEmpty()) "No visible entries" else "No matches", color = colors.textSecondary)
        return
    }
    val headers =
        when (request.page) {
            AdminPage.SESSIONS -> {
                listOf(
                    "Session",
                    "User",
                    if (pg) "State" else "Command",
                    if (pg) "Wait type" else "State",
                    "Seconds",
                )
            }

            AdminPage.MAINTENANCE -> {
                when (request.profile.dialect) {
                    DatabaseDialect.POSTGRESQL -> listOf("Kind", "Table", "Est. live rows", "Est. dead rows")
                    DatabaseDialect.SQLITE -> listOf("Kind", "Table", "Columns", "Indexes")
                    else -> listOf("Kind", "Table", "Engine", "Est. rows")
                }
            }

            AdminPage.ROUTINES -> {
                listOf(
                    "Kind",
                    "Routine",
                    if (pg) "Arguments" else "Returns",
                    if (pg) "Language" else "Access",
                )
            }

            else -> {
                val fourth =
                    when (request.profile.dialect) {
                        DatabaseDialect.POSTGRESQL -> "Status"
                        DatabaseDialect.SQLITE -> "Engine"
                        else -> "Event"
                    }
                listOf("Kind", "Trigger", "Table", fourth)
            }
        }
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp), horizontalArrangement = space) {
        headers.forEach { Text(it, Modifier.weight(1f), color = colors.textSecondary) }
    }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp)) {
        itemsIndexed(matches) { index, row ->
            val fill = if (chosen == index && !sessions) colors.treeSelectionBackground else colors.surfaceElevated
            val select = if (sessions) Modifier else Modifier.clickable { chosen = index }
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(fill)
                    .then(select)
                    .padding(Spacing.sm.dp),
                horizontalArrangement = space,
            ) {
                for (i in headers.indices) {
                    Text(
                        row.getOrNull(i)?.ifBlank { "—" } ?: "—",
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    if (sessions) {
        Text("Seconds in the reported state · refresh for a new snapshot", color = colors.textSecondary)
    } else {
        key(chosen) {
            ObjectDefinition(request, matches[chosen], allowed && result.warnings.isEmpty(), open)
        }
    }
}

@Composable
private fun ObjectDefinition(
    request: AdminRequest,
    row: List<String?>,
    allowed: Boolean,
    open: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val pg = request.profile.dialect == DatabaseDialect.POSTGRESQL
    val rename = pg && request.page == AdminPage.ROUTINES
    val maintenance = request.page == AdminPage.MAINTENANCE
    val heading =
        when {
            maintenance && request.profile.dialect != DatabaseDialect.SQLITE -> "Table statistics"
            pg || request.profile.dialect == DatabaseDialect.SQLITE -> "Definition"
            else -> "Body"
        }
    Text("$heading · ${row[1]}", color = colors.textPrimary)
    SelectionContainer {
        Text(
            row[4] ?: "Definition unavailable for this account.",
            fontFamily = JetaProgFonts.codeFont,
            color = colors.textSecondary,
            modifier =
                Modifier
                    .heightIn(max = Dimensions.databaseConnectionListHeight.dp)
                    .verticalScroll(rememberScrollState()),
        )
    }
    if (request.profile.readOnly) {
        Text("Read-only connection", color = colors.textMuted)
        return
    }
    var next by remember { mutableStateOf("") }
    var review by remember { mutableStateOf(false) }
    val draft = request.draft(row, next)
    if (!review) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (rename) {
                IntelliJTextField(
                    next,
                    { next = it },
                    modifier = Modifier.weight(1f),
                    placeholder = "New routine name",
                    inputModifier = Modifier.semantics { contentDescription = "New routine name" },
                )
            }
            val label =
                when {
                    maintenance -> "Preview ANALYZE"
                    rename -> "Preview rename"
                    !pg -> "Preview removal"
                    row[3] == "Disabled" -> "Preview enable"
                    else -> "Preview disable"
                }
            if (rename || draft != null) IntelliJButton(label, { review = true }, enabled = allowed && draft != null)
        }
    } else if (draft != null) {
        Text(
            if (maintenance) {
                "Running ANALYZE updates optimizer statistics. Check table size, locks and workload first."
            } else if (pg) {
                "Review dependencies before running this change."
            } else {
                "Running this draft removes the object. Save its full definition first."
            },
            color = colors.warning,
        )
        SelectionContainer {
            Text(
                draft,
                modifier =
                    Modifier
                        .heightIn(max = Dimensions.databaseConnectionListHeight.dp)
                        .verticalScroll(rememberScrollState()),
                fontFamily = JetaProgFonts.codeFont,
                color = colors.textPrimary,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton("Back", { review = false })
            IntelliJButton("Open draft in console", { open(draft) }, enabled = allowed, style = ButtonStyle.PRIMARY)
        }
    }
}
