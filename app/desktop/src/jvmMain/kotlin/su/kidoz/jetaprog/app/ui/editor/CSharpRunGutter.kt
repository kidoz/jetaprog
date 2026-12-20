package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.CSharpRunPoints
import su.kidoz.jetaprog.app.build.TestExplorerIntent
import su.kidoz.jetaprog.app.build.TestExplorerState
import su.kidoz.jetaprog.app.build.TestTarget
import su.kidoz.jetaprog.app.build.applications
import su.kidoz.jetaprog.app.build.byDeclaration
import su.kidoz.jetaprog.app.build.combinedOutcome
import su.kidoz.jetaprog.app.build.csharpRunPoints
import su.kidoz.jetaprog.app.build.launchLabel
import su.kidoz.jetaprog.app.build.testLines
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.editor.state.EditorState
import java.io.File

/** Keep discovery and MSBuild out of composition. Only the current saved buffer can start a launch. */
@Composable
internal fun rememberCSharpGutter(
    session: ProjectSession,
    editor: EditorState,
    workspace: DotNetWorkspace,
    configurations: ConfigurationState,
    openTests: () -> Unit,
    openDebugger: () -> Unit,
): Map<Int, List<GutterRunTarget>> {
    val tab = editor.activeTab ?: return emptyMap()
    if (!tab.uri.value.endsWith(".cs", true) || tab.isDirty || tab.replacementPreview != null ||
        !workspace.evaluated || workspace.loading || workspace.problem != null
    ) {
        return emptyMap()
    }
    val path = tab.uri.value.filePath()
    val content = editor.content
    var points by remember(path, content) { mutableStateOf<CSharpRunPoints?>(null) }
    LaunchedEffect(path, content) {
        points = withContext(Dispatchers.Default) { csharpRunPoints(content) }
    }
    val lines = points ?: return emptyMap()
    val explorer by session.tests.current.collectAsState()
    val tests = explorer?.state?.collectAsState()?.value ?: session.tests.snapshot()

    fun current(): Boolean {
        val active = session.editorViewModel.state.value
        return active.activeTab?.uri == tab.uri && active.activeTab?.isDirty == false &&
            active.activeTab?.replacementPreview == null &&
            active.content == content &&
            session.dotNet.state.value == workspace
    }

    return remember(
        session,
        path,
        content,
        lines,
        workspace,
        configurations.configurations,
        configurations.activeConfigurationId,
        tests?.entry,
        tests?.tests,
    ) {
        lines.gutterTargets(
            path,
            session.projectPath,
            workspace,
            configurations,
            tests,
            run = { intent ->
                if (current()) {
                    session.configurationViewModel.dispatch(intent)
                    if (intent.debug) openDebugger()
                }
            },
            test = { intent ->
                if (current()) {
                    openTests()
                    session.tests.activate()?.dispatch(intent)
                }
            },
        )
    }
}

internal fun CSharpRunPoints.gutterTargets(
    path: String,
    root: String,
    workspace: DotNetWorkspace,
    configurations: ConfigurationState,
    explorer: TestExplorerState?,
    run: (ConfigurationIntent.EditorTarget) -> Unit,
    test: (TestExplorerIntent.RunSource) -> Unit,
): Map<Int, List<GutterRunTarget>> {
    val entry = workspace.entry ?: return emptyMap()
    if (!workspace.evaluated || workspace.loading || workspace.problem != null) return emptyMap()
    val markers = mutableListOf<Pair<Int, GutterRunTarget>>()
    for (target in workspace.targets) {
        if (path !in target.sources || !target.path.endsWith(".csproj", true)) continue
        if (target.runnable) {
            val line = entryLine(target.startupObject) ?: continue
            for (app in target.applications(root, File(entry).parent ?: root, configurations)) {
                markers += line to
                    GutterRunTarget(app.label, "Run", "Debug") { debug ->
                        run(ConfigurationIntent.EditorTarget(app.configuration(debug), debug))
                    }
            }
        } else if (target.test) {
            val key = TestTarget(target.path, target.framework)
            val known =
                explorer
                    ?.takeIf { it.entry == entry }
                    ?.tests
                    ?.get(key)
                    .orEmpty()
                    .byDeclaration()
            for ((line, declaration) in testLines()) {
                val group = declaration.method == null
                val rows = known[declaration].orEmpty()
                val count = rows.sumOf { it.cases.size.coerceAtLeast(1) }
                val detail = if (!group && count > 1) " · $count cases" else ""
                val label = "${declaration.label}$detail · ${target.launchLabel(root)}"
                markers += line to
                    GutterRunTarget(
                        label,
                        if (group) "Run all tests" else "Run test",
                        if (group) "Debug all tests" else "Debug test",
                        rows.combinedOutcome(),
                    ) { debug ->
                        test(TestExplorerIntent.RunSource(entry, key, path, declaration, debug))
                    }
            }
        }
    }
    return markers.groupBy({ it.first }, { it.second })
}
