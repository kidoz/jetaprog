package su.kidoz.jetaprog.app.refactoring

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionTriggerKind
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Set JETAPROG_ROSLYN to an installed roslyn-language-server to exercise a real stdio session. */
@EnabledIfEnvironmentVariable(named = "JETAPROG_ROSLYN", matches = ".+")
class RoslynLiveTest {
    @Test
    fun projectWithCSharp14() = checkProject("10")

    @Test
    fun solutionWithCSharp15() = checkProject("11")

    private fun checkProject(major: String) =
        runBlocking {
            val executable = requireNotNull(System.getenv("JETAPROG_ROSLYN"))
            val root = Files.createTempDirectory("CSharp project ").toRealPath().toFile()
            val settings = mockk<SettingsService>()
            every { settings.getCurrentSettings() } returns AllSettings()
            every { settings.settings } returns MutableStateFlow(AllSettings())
            val registry = LanguageRegistry(LanguageServerManager(), settings)
            val files = JvmFileSystem()
            val editor = EditorViewModel(files, settings, languageRegistry = registry, workspacePath = root.path)
            try {
                val sdk =
                    root
                        .dotnet("--list-sdks")
                        .lines()
                        .last { it.startsWith("$major.") }
                        .substringBefore(' ')
                root.resolve("global.json").writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}}""")
                val project = root.resolve("App.csproj")
                project.writeText(
                    """<Project Sdk="Microsoft.NET.Sdk">
                <PropertyGroup><TargetFramework>net$major.0</TargetFramework></PropertyGroup></Project>""",
                )
                root.resolve("NuGet.Config").writeText(
                    """<configuration><packageSources><clear/></packageSources></configuration>""",
                )
                val solution = root.resolve("Example.slnx")
                solution.writeText("""<Solution><Project Path="App.csproj"/></Solution>""")
                val declaration = root.resolve("Thing.cs")
                declaration.writeText("public class Thing { public int Count { get => field; set; } }")
                val app = root.resolve("App.cs")
                val source =
                    "class App { int Test(Thing item) { return item.Count; } }" +
                        if (major == "11") "\npublic union Result(int, string);" else ""
                app.writeText(source)
                root.dotnet("build", "App.csproj")
                val uri = fileUri(app.path)
                val diagnostics = Channel<List<String>>(Channel.UNLIMITED)
                registry.onDiagnostics { _, target, reports ->
                    if (target == uri) {
                        diagnostics.trySend(
                            reports.filter { it.severity == DiagnosticSeverity.ERROR }.mapNotNull { it.code },
                        )
                    }
                }
                val name = "roslyn-language-server"
                val config =
                    LspServerConfig(name, "csharp", listOf(executable, "--stdio"), root.path, pullDiagnostics = true)
                registry.registerLspServer(config, fileUri(root.path), listOf(root.path))
                if (major == "10") {
                    registry.notifyExtension(
                        name,
                        "project/open",
                        buildJsonObject {
                            put("projects", JsonArray(listOf(JsonPrimitive(fileUri(project.path)))))
                        },
                    )
                } else {
                    registry.notifyExtension(
                        name,
                        "solution/open",
                        buildJsonObject { put("solution", fileUri(solution.path)) },
                    )
                }
                val bad = source.replace("item.Count", "\"\"")
                registry.notifyDocumentOpened(uri, "csharp", bad)
                withTimeout(30000) {
                    while ("CS0029" !in diagnostics.receive()) continue
                }
                registry.notifyDocumentChanged(uri, "csharp", source)
                withTimeout(30000) {
                    while (diagnostics.receive().isNotEmpty()) continue
                }
                editor.perform(EditorIntent.OpenFile(app.path))
                val doc = SnapshotTextDocument.of(app.path, LanguageId.CSHARP, source)
                val at = TextPosition(0, source.indexOf("Count"))
                withTimeout(30000) {
                    while (registry.provideDefinition(doc, at).none { it.uri == fileUri(declaration.path) }) delay(200)
                }
                val items = registry.provideCompletions(doc, at, CompletionContext(CompletionTriggerKind.Invoked)).items
                val member = items.first { it.label == "Count" }
                val resolved = registry.resolveCompletion(member)
                assertTrue("Thing.Count" in resolved.documentation.orEmpty(), resolved.documentation)
                assertNotNull(registry.provideHover(doc, at))
                val caret = TextPosition(0, 7)
                val actions = registry.provideCodeActions(doc, TextRange(caret, caret), CodeActionContext(emptyList()))
                val action = actions.first { it.title == "Add accessibility modifiers" }
                val edit = assertNotNull(action.resolveEdit?.invoke() ?: action.edit)
                assertTrue(edit.changes.getValue(uri).isNotEmpty())
                val result = prepareCSharpRename(registry, files, root.path, app.path, at, source)
                val plan = assertIs<RenamePreparation.Ready>(result, result.toString()).plan
                assertEquals(2, plan.occurrenceCount)
                val original = declaration.readText()
                declaration.writeText("// changed externally\n$original")
                editor.applyServerRename(plan, "Amount")
                assertEquals(source, editor.state.value.content)
                assertTrue(declaration.readText().startsWith("// changed externally"))
                declaration.writeText(original)
                editor.applyServerRename(plan, "Amount")
                assertTrue("item.Amount" in editor.state.value.content)
                assertTrue("int Amount" in declaration.readText())
                editor.perform(EditorIntent.MoveCursor(caret))
                editor.perform(EditorIntent.RequestQuickFixes)
                val fixes = editor.state.value.quickFixState.fixes
                val index = fixes.indexOfFirst { it.title == action.title }
                assertTrue(index >= 0)
                editor.perform(EditorIntent.ApplyQuickFix(index))
                assertTrue(
                    editor.state.value.content
                        .startsWith("internal class App"),
                )
            } finally {
                editor.dispose()
                registry.shutdown()
                root.deleteRecursively()
            }
        }

    private fun File.dotnet(vararg args: String): String {
        val process = ProcessBuilder("dotnet", *args).directory(this).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { text }
        return text
    }
}
