package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseLayout
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.snapshots
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseQueryResult

internal val LocalDatabaseWorkspace = staticCompositionLocalOf<DatabaseWorkspace?> { null }

internal enum class ResultView(
    val title: String,
) {
    RESULTS("Results"),
    OUTPUT("Output"),
    PLAN("Plan"),
    HISTORY("History"),
    CHANGES("Changes"),
}

internal class ExplorerNavigation(
    val defaults: Pair<Boolean, String?>,
    initial: ExplorerView,
) {
    var view by mutableStateOf(initial)
        private set
    private val open = mutableMapOf<ExplorerView, Set<String>>()
    var expanded by mutableStateOf(emptySet<String>())
    private var scope: Pair<ExplorerView, String>? = null
    private var scroll = LazyListState()

    fun change(next: ExplorerView) {
        open[view] = expanded
        view = next
        expanded = open[next].orEmpty()
    }

    fun position(
        mode: ExplorerView,
        filter: String,
    ): LazyListState {
        val key = mode to filter
        if (scope != key) {
            scope = key
            scroll = LazyListState()
        }
        return scroll
    }
}

/** UI state lives with the open project, including when a tool window leaves composition. */
internal class DatabaseWorkspace(
    val goToOwner: ((String) -> Unit)? = null,
) {
    val grid = GridMemory()
    val connections = ConnectionNavigation()
    private val explorers = mutableMapOf<String?, ExplorerNavigation>()
    private var pages by mutableStateOf(emptyMap<Long?, ResultView>())
    var historySearch by mutableStateOf("")

    fun explorer(
        profile: DatabaseConnectionProfile?,
        layout: DatabaseLayout,
    ): ExplorerNavigation {
        val id = profile?.id
        val defaults = layout.grouped to layout.startView
        explorers[id]?.takeIf { it.defaults == defaults }?.let { return it }
        val mode =
            if (profile?.dialect?.isSql != true) {
                ExplorerView.ALL
            } else {
                ExplorerView.entries.firstOrNull { it.name == layout.startView }
                    ?: if (layout.grouped) ExplorerView.GROUPED else ExplorerView.ALL
            }
        return ExplorerNavigation(defaults, mode).also {
            it.expanded = layout.startExpanded
            explorers[id] = it
        }
    }

    fun show(
        id: Long?,
        view: ResultView,
    ) {
        pages = pages + (id to view)
    }

    fun current(
        id: Long?,
        available: List<ResultView>,
    ): ResultView = pages[id]?.takeIf { it in available } ?: ResultView.RESULTS

    fun retain(
        ids: Set<Long?>,
        profiles: Set<String>,
    ) {
        grid.retain(ids)
        pages = pages.filterKeys { it in ids }
        explorers.keys.retainAll(profiles)
        connections.retain(profiles)
    }
}

@Composable
internal fun rememberDatabaseWorkspace(
    session: Any,
    state: DatabaseState,
    goToOwner: (String) -> Unit,
): DatabaseWorkspace {
    val workspace = remember(session) { DatabaseWorkspace(goToOwner) }
    val ids = state.snapshots().map { it.run.id }.toSet() + state.run?.id
    val profiles = state.profiles.map { it.id }.toSet()
    LaunchedEffect(workspace, ids, profiles) { workspace.retain(ids, profiles) }
    return workspace
}

internal fun DatabaseState.views(run: SqlRun?): List<ResultView> =
    buildList {
        add(ResultView.RESULTS)
        if (run != null) add(ResultView.OUTPUT)
        if (run?.context?.explain == true && (if (showPinned) pinned?.result else result) != null) add(ResultView.PLAN)
        add(ResultView.HISTORY)
        if (transaction != null) add(ResultView.CHANGES)
    }

@Composable
internal fun ColumnScope.WorkspaceDetails(
    view: ResultView,
    workspace: DatabaseWorkspace,
    state: DatabaseState,
    run: SqlRun?,
    result: DatabaseQueryResult?,
    dispatch: (DatabaseIntent) -> Unit,
    back: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    when (view) {
        ResultView.HISTORY -> {
            HistoryList(state, dispatch, workspace.historySearch, { workspace.historySearch = it }, back)
        }

        ResultView.PLAN -> {
            if (result != null) PlanContent(result)
        }

        ResultView.OUTPUT -> {
            if (run != null) {
                Column(
                    Modifier.fillMaxWidth().padding(Spacing.sm.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = space,
                ) {
                    val rows =
                        result?.let { data ->
                            data.affectedRows?.let { "$it affected" } ?: "${data.rows.size} loaded"
                        }
                    val info =
                        listOfNotNull(
                            "Run #${run.id}",
                            run.time,
                            run.outcome,
                            rows,
                            result?.let { "${it.elapsedMillis} ms" },
                        )
                    Text(info.joinToString(" · "), color = colors.textPrimary)
                    Text(run.target, color = colors.textSecondary)
                    if (result?.truncated == true) Text("Partial result · more rows available", color = colors.warning)
                    if (!state.showPinned && run.outcome == "Failed") {
                        state.error?.let { Text(it, color = colors.error) }
                    }
                    result?.warnings?.forEach { Text(it, color = colors.warning) }
                    run.choice.source?.let {
                        IntelliJButton("Go to ${run.choice.location}", { dispatch(SqlIntent.ShowSource(run.choice)) })
                    }
                    SelectionContainer {
                        Text(
                            run.choice.sql,
                            color = colors.textPrimary,
                            fontFamily = JetaProgFonts.codeFont,
                        )
                    }
                }
            }
        }

        ResultView.CHANGES -> {
            state.transaction?.let { tx ->
                Column(
                    Modifier.fillMaxWidth().padding(Spacing.sm.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = space,
                ) {
                    val owner = state.profiles.firstOrNull { it.id == tx.profileId }
                    Text(
                        "Manual transaction · ${owner?.workspaceName.orEmpty()} · ${tx.owner}",
                        color = colors.textPrimary,
                    )
                    Text(
                        tx.changes?.let { "Local edits · ${it.summary()}" } ?: "No local edits",
                        color = colors.textSecondary,
                    )
                    Text(
                        "Awaiting commit · Grid changes ${tx.gridUpdates} · Other statements ${tx.statements}",
                        color = colors.warning,
                    )
                    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                        if (tx.changes != null) {
                            IntelliJButton("Review in grid", {
                                workspace.show(state.run?.id, ResultView.RESULTS)
                                dispatch(SqlIntent.ShowPinned(false))
                            })
                        }
                        workspace.goToOwner?.let { navigate ->
                            IntelliJButton("Go to transaction owner", { navigate(tx.uri) })
                        }
                    }
                    for (line in tx.activity) {
                        Text(
                            line,
                            color = colors.textSecondary,
                            fontFamily = JetaProgFonts.codeFont,
                        )
                    }
                }
            }
        }

        ResultView.RESULTS -> {
            return
        }
    }
}

@Composable
internal fun WorkspaceTabs(
    views: List<ResultView>,
    active: ResultView,
    switch: (ResultView) -> Unit,
) {
    val requests = remember(views) { views.map { FocusRequester() } }
    Row(Modifier.selectableGroup()) {
        views.forEachIndexed { index, option ->
            val modifier =
                Modifier.focusRequester(requests[index]).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val next =
                        when (event.key) {
                            Key.DirectionRight -> (index + 1) % views.size
                            Key.DirectionLeft -> (index + views.lastIndex) % views.size
                            Key.MoveHome -> 0
                            Key.MoveEnd -> views.lastIndex
                            else -> return@onPreviewKeyEvent false
                        }
                    requests[next].requestFocus()
                    switch(views[next])
                    true
                }
            SnapshotTab(option.title, active == option, modifier) { switch(option) }
        }
    }
}
