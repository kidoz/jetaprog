package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.build.TestExplorerIntent
import su.kidoz.jetaprog.app.build.TestExplorerState
import su.kidoz.jetaprog.app.build.TestTarget
import su.kidoz.jetaprog.app.build.testTargets
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.TestOutcome
import java.io.File

private fun TestTarget.label(root: String): String =
    listOfNotNull(File(path).relativeToOrSelf(File(root)).path, framework).joinToString(" · ")

@Composable
internal fun TestExplorer(
    root: String,
    workspace: DotNetWorkspace,
    state: TestExplorerState,
    dispatch: (TestExplorerIntent) -> Unit,
    navigate: (String, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val targets = remember(workspace.targets) { workspace.testTargets() }
    val ready = workspace.evaluated && workspace.problem == null && workspace.entry == state.entry
    val enabled = ready && !workspace.loading && targets.isNotEmpty() && state.active == null
    val visible = targets.filter(state::includes)
    val canRetry = visible.any { state.failures(it).isNotEmpty() }
    Column(modifier.background(colors.treeBackground)) {
        ToolWindowHeader("Test Explorer") {
            if (state.active != null) {
                ToolWindowButton(
                    Icons.Default.Stop,
                    { dispatch(TestExplorerIntent.Stop) },
                    "Stop tests",
                    tint = colors.error,
                )
            } else {
                ToolWindowButton(
                    Icons.Default.Refresh,
                    { dispatch(TestExplorerIntent.Discover) },
                    "Discover tests",
                    enabled = enabled,
                )
                ToolWindowButton(
                    Icons.Default.PlayArrow,
                    { dispatch(TestExplorerIntent.RunAll) },
                    "Run all tests",
                    enabled = enabled,
                    tint = colors.success,
                )
                ToolWindowButton(
                    Icons.Default.Replay,
                    { dispatch(TestExplorerIntent.RerunFailed) },
                    "Rerun failed tests",
                    enabled = enabled && canRetry,
                )
            }
        }
        if (!ready || targets.isEmpty()) {
            Column(Modifier.padding(Spacing.md.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                val message =
                    when {
                        workspace.loading -> "Syncing .NET…"
                        workspace.entry == null -> "Open a .NET project or solution."
                        workspace.problem != null -> workspace.problem.orEmpty()
                        !ready -> "Sync a trusted .NET workspace before discovering tests."
                        else -> "No test projects in the selected solution."
                    }
                Text(message, color = colors.textSecondary)
                if (workspace.entry != null) {
                    IntelliJButton("Sync .NET", { dispatch(TestExplorerIntent.Sync) }, enabled = !workspace.loading)
                }
            }
            return@Column
        }
        Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJDropdown<TestTarget?>(
                selectedItem = state.scope,
                items = listOf(null) + targets,
                onItemSelected = { dispatch(TestExplorerIntent.Scope(it)) },
                itemToString = { it?.label(root) ?: "All test targets (${targets.size})" },
                accessibleLabel = "Test project and framework",
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                IntelliJTextField(
                    state.query,
                    { dispatch(TestExplorerIntent.Query(it)) },
                    modifier = Modifier.weight(1f),
                    inputModifier = Modifier.semantics { contentDescription = "Filter tests" },
                    placeholder = "Filter tests",
                )
                ToolWindowButton(
                    Icons.Default.FilterAlt,
                    { dispatch(TestExplorerIntent.ToggleFailed) },
                    if (state.failedOnly) "Show all tests" else "Show failed tests",
                    tint = if (state.failedOnly) colors.error else colors.iconDefault,
                )
            }
            val tests = visible.flatMap { state.tests[it].orEmpty() }
            val active = state.active
            when {
                active != null -> {
                    val verb =
                        when {
                            state.discovering -> "Discovering"
                            state.debugging -> "Debugging"
                            else -> "Running"
                        }
                    Text(
                        "$verb · ${active.label(root)}",
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                state.stopped -> {
                    Text("Stopped · showing previous results", color = colors.warning)
                }

                tests.isNotEmpty() -> {
                    TestSummary(tests)
                }

                visible.none { it in state.tests || it in state.errors } -> {
                    Text("Discover tests or run all tests from saved files.", color = colors.textSecondary)
                    IntelliJButton("Discover tests", { dispatch(TestExplorerIntent.Discover) }, enabled = enabled)
                }
            }
        }
        HorizontalDivider(color = colors.border)
        TestList(root, workspace, state, visible, enabled, dispatch, navigate)
    }
}

@Composable
private fun TestSummary(tests: List<DotNetTest>) {
    val colors = LocalIntelliJColors.current
    val cases = tests.flatMap { it.cases }
    val pending = tests.count { it.cases.isEmpty() }
    val parts =
        buildList {
            for (outcome in listOf(TestOutcome.PASSED, TestOutcome.FAILED, TestOutcome.SKIPPED)) {
                val count = cases.count { it.outcome == outcome }
                if (count > 0) add("$count ${outcome.name.lowercase()}")
            }
            if (pending > 0) add("$pending not run")
        }
    Text(parts.joinToString(" · "), color = colors.textPrimary, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ColumnScope.TestList(
    root: String,
    workspace: DotNetWorkspace,
    state: TestExplorerState,
    visible: List<TestTarget>,
    enabled: Boolean,
    dispatch: (TestExplorerIntent) -> Unit,
    navigate: (String, Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var choice by remember(state.entry, state.scope, state.query, state.failedOnly) {
        mutableStateOf<Pair<TestTarget, DotNetTest>?>(null)
    }
    val filtered =
        remember(visible, state.tests, state.query, state.failedOnly) {
            visible.associateWith { key ->
                state.tests[key].orEmpty().filter {
                    (!state.failedOnly || it.outcome == TestOutcome.FAILED) &&
                        it.name.contains(state.query.trim(), true)
                }
            }
        }
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        for ((key, tests) in filtered) {
            item {
                Text(
                    key.label(root),
                    Modifier.fillMaxWidth().background(colors.toolWindowHeader).padding(Spacing.sm.dp),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                state.errors[key]?.let { error ->
                    SelectionContainer {
                        Text(
                            error,
                            Modifier.padding(Spacing.sm.dp),
                            color = colors.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (tests.isEmpty() && key in state.tests && key !in state.errors) {
                    val message = if (state.tests[key].isNullOrEmpty()) "No tests discovered" else "No matching tests"
                    Text(message, Modifier.padding(Spacing.sm.dp), color = colors.textSecondary)
                }
                if (tests.any { it.platform && it.selector == null }) {
                    Text(
                        "Run this target once to enable individual reruns.",
                        Modifier.padding(Spacing.sm.dp),
                        color = colors.textSecondary,
                    )
                }
            }
            items(tests) { test ->
                val selected = choice == (key to test)
                TestRow(
                    test,
                    selected,
                    enabled,
                    { choice = if (selected) null else key to test },
                    { dispatch(TestExplorerIntent.Run(key, test)) },
                    { dispatch(TestExplorerIntent.Run(key, test, debug = true)) },
                )
            }
        }
    }
    choice?.let { (key, test) ->
        if (test in filtered[key].orEmpty()) {
            val sources =
                workspace.targets
                    .firstOrNull { it.path == key.path && it.framework == key.framework }
                    ?.sources
            TestDetails(test, sources.orEmpty(), navigate) { choice = null }
        }
    }
}

@Composable
private fun TestRow(
    test: DotNetTest,
    selected: Boolean,
    enabled: Boolean,
    select: () -> Unit,
    run: () -> Unit,
    debug: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val (icon, tint) =
        when (test.outcome) {
            TestOutcome.PASSED -> Icons.Default.CheckCircle to colors.success
            TestOutcome.FAILED -> Icons.Default.Error to colors.error
            TestOutcome.SKIPPED -> Icons.Default.SkipNext to colors.warning
            null -> Icons.Default.RadioButtonUnchecked to colors.iconDefault
        }
    PopupListRow(selected, select, horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Icon(icon, test.outcome?.name?.lowercase() ?: "not run", Modifier.size(Dimensions.iconSm.dp), tint)
        Text(
            test.name,
            Modifier.weight(1f),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
        if (test.cases.isNotEmpty()) {
            Text(
                "${test.cases.sumOf { it.durationMs }} ms",
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        ToolWindowButton(
            Icons.Default.BugReport,
            debug,
            "Debug ${test.name}",
            enabled =
                enabled && test.selector != null,
        )
        ToolWindowButton(Icons.Default.PlayArrow, run, "Run ${test.name}", enabled = enabled && test.selector != null)
    }
}

private val frame = Regex(""" in (.+?\.cs):line (\d+)""")

@Composable
private fun TestDetails(
    test: DotNetTest,
    sources: Set<String>,
    navigate: (String, Int) -> Unit,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val location =
        remember(test, sources) {
            test.cases.firstNotNullOfOrNull { result ->
                frame.findAll(result.details).firstNotNullOfOrNull { match ->
                    val path = match.groupValues[1]
                    val line = match.groupValues[2].toIntOrNull() ?: 0
                    if (path in sources && line > 0) path to (line - 1) else null
                }
            }
        }
    HorizontalDivider(color = colors.border)
    ToolWindowHeader("Test details") {
        location?.let { (path, line) ->
            ToolWindowButton(Icons.AutoMirrored.Filled.OpenInNew, { navigate(path, line) }, "Open failure location")
        }
        ToolWindowButton(Icons.Default.Close, close, "Close test details")
    }
    SelectionContainer {
        Column(
            Modifier
                .heightIn(max = Dimensions.bottomPanelInitialHeight.dp)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Text(test.name, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            for (result in test.cases) {
                val title = if (test.cases.size > 1) result.displayName + " · " else ""
                val outcome = result.outcome.name.lowercase()
                Text("$title$outcome · ${result.durationMs} ms", color = colors.textSecondary)
                if (result.details.isNotBlank()) {
                    Text(result.details, color = colors.textPrimary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
