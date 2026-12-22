package su.kidoz.jetaprog.app.maven

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.build.maven.MavenDependency
import su.kidoz.jetaprog.build.maven.MavenModule
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import java.io.File

@Composable
internal fun MavenDialog(
    model: ProjectMaven,
    launch: (ConfigurationIntent.EditorTarget) -> Unit,
    navigate: (File, Int) -> Unit,
) {
    val state by model.state.collectAsState()
    if (!state.visible) return
    val options = state.options
    val preview = state.preview
    val colors = LocalIntelliJColors.current
    val module = state.module
    val active = !state.busy
    var goals by remember { mutableStateOf("verify") }
    var tab by remember { mutableStateOf("Dependencies") }
    val sections = listOf("Dependencies", "Managed", "Changes", "Classpath", "Run", "Beans and routes", "Output")
    IntelliJDialog(onDismissRequest = model::close, maxWidth = 860.dp) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Maven", Modifier.weight(1f), colors.textPrimary, style = MaterialTheme.typography.titleMedium)
                IntelliJCheckbox(
                    options.offline,
                    { model.configure(options.copy(offline = it)) },
                    label = "Offline",
                    enabled = active,
                )
                if (state.busy) IntelliJButton("Cancel", model::cancel)
                IntelliJButton("Sync Maven", model::sync, enabled = active)
                IntelliJButton("Compile and sync", model::compileAndSync, enabled = active)
                IntelliJButton("Close", model::close)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IntelliJTextField(
                    options.profiles,
                    { model.configure(options.copy(profiles = it)) },
                    Modifier.weight(1f),
                    "Maven profiles",
                    enabled = active,
                )
                IntelliJTextField(
                    options.settings,
                    { model.configure(options.copy(settings = it)) },
                    Modifier.weight(1f),
                    "Settings file",
                    "Default",
                    enabled = active,
                )
                IntelliJTextField(
                    options.executable,
                    { model.configure(options.copy(executable = it)) },
                    Modifier.weight(1f),
                    "Maven executable",
                    "Wrapper or PATH",
                    enabled = active,
                )
            }
            Text((if (state.stale) "Stale · " else "") + state.status, color = colors.textSecondary)
            if (module != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IntelliJDropdown(
                        module,
                        state.project?.modules.orEmpty(),
                        model::select,
                        Modifier.weight(1f),
                        itemToString = { "${it.group}:${it.artifact} · ${it.packaging}" },
                        accessibleLabel = "Maven module",
                        enabled = active,
                    )
                    IntelliJButton("Open POM", {
                        model.close()
                        navigate(module.directory.resolve("pom.xml"), 0)
                    })
                    IntelliJTextField(goals, { goals = it }, Modifier.weight(1f), placeholder = "clean verify")
                    IntelliJButton(
                        "Build",
                        {
                            tab = "Output"
                            model.build(goals)
                        },
                        enabled =
                            active && goals.isNotBlank(),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sections.forEach { name -> IntelliJButton(name, { tab = name }, enabled = tab != name) }
                }
            }
            when {
                preview != null -> {
                    SelectionContainer {
                        Text("- ${preview.removed}\n+ ${preview.inserted}", color = colors.textPrimary)
                    }
                    Row {
                        IntelliJButton("Apply and sync", model::applyPreview, enabled = active)
                        IntelliJButton("Discard", model::discardPreview, enabled = active)
                    }
                }

                module == null || tab == "Output" -> {
                    SelectionContainer {
                        LazyColumn(Modifier.height(260.dp).fillMaxWidth(), reverseLayout = true) {
                            items(state.output.asReversed()) { Text(it, color = colors.textPrimary) }
                        }
                    }
                }

                tab == "Changes" -> {
                    val changes = state.changes[module.directory].orEmpty()
                    LazyColumn(Modifier.height(220.dp).fillMaxWidth()) {
                        items(changes.ifEmpty { listOf("No changes between resolved imports.") }) {
                            Text(it, color = colors.textPrimary)
                        }
                    }
                }

                tab == "Run" -> {
                    MavenRun(module, model, state, launch)
                }

                tab == "Beans and routes" -> {
                    FrameworkPanel(module) { file, line ->
                        model.close()
                        navigate(file, line)
                    }
                }

                else -> {
                    DependencyPanel(module, tab, active, model)
                }
            }
        }
    }
}

@Composable
private fun MavenRun(
    module: MavenModule,
    model: ProjectMaven,
    state: MavenState,
    launch: (ConfigurationIntent.EditorTarget) -> Unit,
) {
    val goals = module.runGoals()
    if (goals.isEmpty()) {
        Text("Select an application module.", color = LocalIntelliJColors.current.textSecondary)
        return
    }
    var goal by remember(module) { mutableStateOf(goals.first()) }
    var active by remember(module, goal) { mutableStateOf("") }
    var main by remember(module) { mutableStateOf("") }
    IntelliJDropdown(goal, goals, { goal = it }, label = "Launch goal")
    if (goal != "compile exec:java") {
        val label = if (goal == "mn:run") "Micronaut environments" else "Spring profiles"
        IntelliJTextField(active, { active = it }, Modifier.fillMaxWidth(), label, "local,dev")
    }
    IntelliJTextField(main, { main = it }, Modifier.fillMaxWidth(), "Main class override", "Use project configuration")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false, true).forEach { debug ->
            IntelliJButton(if (debug) "Debug" else "Run", {
                model.close()
                launch(
                    ConfigurationIntent.EditorTarget(
                        module.launch(model.root, state.options, goal, active, main, debug),
                        debug,
                    ),
                )
            }, enabled = !state.busy)
        }
    }
}

private fun MavenDependency.lines(path: String = ""): List<String> {
    val current = path + id + ":" + version
    val details =
        listOf(scope, type, classifier, if (optional) "optional" else "", origin.orEmpty())
            .filter(String::isNotBlank)
            .joinToString(" · ")
    return listOf("$current   $details") + children.flatMap { it.lines("$current → ") }
}

@Composable
private fun DependencyPanel(
    module: MavenModule,
    tab: String,
    active: Boolean,
    model: ProjectMaven,
) {
    var query by remember(module, tab) { mutableStateOf("") }
    var coordinate by remember(module) { mutableStateOf("") }
    val colors = LocalIntelliJColors.current
    val rows =
        remember(module, tab) {
            when (tab) {
                "Managed" -> module.managed.flatMap { it.lines() }
                "Classpath" -> module.classpaths.flatMap { (scope, paths) -> paths.map { "$scope · $it" } }
                else -> (module.tree ?: module.declared).flatMap { it.lines() }
            }
        }
    val filtered = remember(query, rows) { rows.filter { it.contains(query, ignoreCase = true) } }
    IntelliJTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = "Filter ${rows.size} entries")
    SelectionContainer {
        LazyColumn(Modifier.height(220.dp).fillMaxWidth()) {
            items(filtered) { row ->
                Text(
                    row,
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            coordinate = row.substringBefore("   ").substringAfterLast(" → ").trimEnd(':')
                        }.padding(vertical = 4.dp),
                    color = colors.textPrimary,
                )
            }
        }
    }
    if (tab == "Dependencies") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IntelliJTextField(
                coordinate,
                { coordinate = it },
                Modifier.weight(1f),
                placeholder = "group:artifact[:version]",
            )
            IntelliJButton("Preview add / update", { model.preview(coordinate, false) }, enabled = active)
            IntelliJButton("Preview removal", { model.preview(coordinate, true) }, enabled = active)
        }
    }
}
