package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.python.PythonBuildTool

@Composable
internal fun PythonToolsDialog(
    state: PythonToolsState,
    dirty: Boolean,
    inline: Boolean,
    dispatch: (PythonIntent) -> Unit,
) {
    if (!state.open) return
    val colors = LocalIntelliJColors.current
    val typography = MaterialTheme.typography
    val env = state.environment
    val close = { dispatch(PythonIntent.Show(false)) }
    IntelliJDialog(onDismissRequest = close) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = Dimensions.dialogSettingsHeight.dp).padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(env?.label ?: "Python environment", color = colors.textPrimary, style = typography.titleMedium)
                IntelliJButton("Close", close)
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) body@{
                if (state.busy) IntelliJButton("Cancel command", { dispatch(PythonIntent.Cancel) })
                if (state.output.isNotBlank()) {
                    SelectionContainer {
                        Text(state.output, color = colors.textPrimary, style = typography.bodySmall)
                    }
                }
                if (env == null) {
                    if (state.output.isBlank()) Text("Finding interpreter…", color = colors.textSecondary)
                    return@body
                }
                val manifest = env.manifest
                val project = manifest.project
                Text(
                    listOfNotNull(
                        project.name.ifBlank { null },
                        project.version.ifBlank { null },
                        project.pythonVersion,
                        manifest.backend,
                    ).joinToString("  ·  ").ifBlank { "Python project" },
                    color = colors.textPrimary,
                )
                Text(env.root, color = colors.textSecondary, style = typography.bodySmall)
                manifest.versionRequest?.let { Text(".python-version  $it", color = colors.textSecondary) }
                if (manifest.member != null) Text("Workspace  ${manifest.workspaceRoot}", color = colors.textSecondary)
                if (manifest.project.scripts.isNotEmpty() && manifest.backend == null &&
                    manifest.project.buildTool == PythonBuildTool.UV
                ) {
                    Text("Entry points need an installed package. Check [build-system].", color = colors.textSecondary)
                }
                env.warning?.let { Text(it, color = colors.error) }
                manifest.errors.forEach { Text(it, color = colors.error) }
                PythonSelection(env, state.busy, dispatch)
                HorizontalDivider(color = colors.border)
                if (dirty) Text("Save changes before running project commands.", color = colors.error)
                val ready = !state.busy && !dirty && manifest.errors.isEmpty()
                if (state.path?.endsWith(".py") == true) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        IntelliJButton("Run file", { dispatch(PythonIntent.Launch()) }, enabled = ready)
                        IntelliJButton("Debug file", { dispatch(PythonIntent.Launch(debug = true)) }, enabled = ready)
                        if (inline) {
                            IntelliJButton(
                                "Run with uv",
                                { dispatch(PythonIntent.Launch(inline = true)) },
                                enabled = ready,
                            )
                        }
                    }
                }
                PythonPackages(env, ready, dispatch)
                if (state.tests.isNotEmpty()) {
                    var node by remember(state.tests) { mutableStateOf(state.tests.first()) }
                    IntelliJDropdown(
                        node,
                        state.tests,
                        { node = it },
                        label = "pytest target",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        IntelliJButton("Run test", { dispatch(PythonIntent.Launch(node)) }, enabled = ready)
                        IntelliJButton(
                            "Debug test",
                            { dispatch(PythonIntent.Launch(node, debug = true)) },
                            enabled = ready,
                        )
                        IntelliJButton("Run all", { dispatch(PythonIntent.Launch("")) }, enabled = ready)
                    }
                }
                PythonFrameworkSections(state, env, ready, dispatch)
            }
        }
    }
}

@Composable
private fun PythonSelection(
    env: PythonEnvironment,
    busy: Boolean,
    dispatch: (PythonIntent) -> Unit,
) {
    var path by remember(env) { mutableStateOf(env.override.orEmpty()) }
    var manager by remember(env) { mutableStateOf(env.preference) }
    val colors = LocalIntelliJColors.current
    Text(
        "${env.origin}  ·  ${env.executable ?: "Missing"}",
        color = colors.textPrimary,
        style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJDropdown(
            selectedItem = manager,
            items = listOf(null, PythonBuildTool.UV, PythonBuildTool.POETRY, PythonBuildTool.UNKNOWN),
            onItemSelected = { manager = it },
            label = "Manager",
            modifier = Modifier.weight(1f),
            itemToString = {
                when (it) {
                    null -> "Auto"
                    PythonBuildTool.UV -> "uv"
                    PythonBuildTool.POETRY -> "Poetry"
                    else -> "Plain Python"
                }
            },
        )
        IntelliJTextField(
            value = path,
            onValueChange = { path = it },
            label = "Interpreter executable",
            placeholder = "Auto-detect",
            modifier = Modifier.weight(2f),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJButton("Apply", { dispatch(PythonIntent.Select(manager, path.trim())) }, enabled = !busy)
        IntelliJButton("Refresh", { dispatch(PythonIntent.Refresh) }, enabled = !busy)
    }
}

@Composable
private fun PythonPackages(
    env: PythonEnvironment,
    ready: Boolean,
    dispatch: (PythonIntent) -> Unit,
) {
    val manifest = env.manifest
    val colors = LocalIntelliJColors.current
    var dependency by remember(env.root) { mutableStateOf("") }
    var group by remember(env.root) { mutableStateOf("") }
    var extra by remember(env.root) { mutableStateOf("") }
    var pending by remember(env, dependency, group, extra) { mutableStateOf<PythonOperation?>(null) }
    val lines =
        buildList {
            if (manifest.requirements.isNotEmpty()) add("Runtime  " + manifest.requirements.joinToString())
            manifest.groups.forEach { (name, items) -> add("Group $name  " + items.joinToString()) }
            manifest.extras.forEach { (name, items) -> add("Extra $name  " + items.joinToString()) }
            if (manifest.sources.isNotEmpty()) add("uv sources  " + manifest.sources.joinToString())
            manifest.project.scripts.forEach { add("${it.name}  →  ${it.entryPoint ?: it.command.orEmpty()}") }
        }
    if (lines.isNotEmpty()) {
        Text(
            lines.joinToString("\n"),
            color = colors.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (manifest.project.buildTool in listOf(PythonBuildTool.UV, PythonBuildTool.POETRY)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJTextField(
                dependency,
                { dependency = it },
                Modifier.weight(2f),
                label = "Package",
                placeholder = "e.g. pytest",
            )
            IntelliJTextField(group, { group = it }, Modifier.weight(1f), label = "Group")
            IntelliJTextField(extra, { extra = it }, Modifier.weight(1f), label = "Install extra")
        }
    }
    val actions = env.operations(dependency.trim(), group.trim(), extra.trim())
    actions.chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            row.forEach { op ->
                IntelliJButton(op.label, { pending = op }, enabled = ready, modifier = Modifier.weight(1f))
            }
        }
    }
    pending?.let { op ->
        Text(op.args.joinToString(" "), color = colors.textPrimary)
        if (op.label == "Sync") Text("Sync can remove packages from this environment.", color = colors.error)
        if (op.collect) Text("Test discovery loads project code.", color = colors.textSecondary)
        IntelliJButton("Run command", {
            pending = null
            dispatch(PythonIntent.Execute(op))
        }, enabled = ready)
    }
}
