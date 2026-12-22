package su.kidoz.jetaprog.app.dotnet

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionTriggerKind
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.runtime.services.LanguageServiceImpl
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

class CSharpEditorIntegrationTest {
    private fun findCSharpier(): File? {
        val home = System.getProperty("user.home")
        val local = File(home, ".dotnet/tools/dotnet-csharpier")
        if (local.isFile && local.canExecute()) return local
        return System
            .getenv("PATH")
            .orEmpty()
            .split(File.pathSeparator)
            .asSequence()
            .map { File(it, "dotnet-csharpier") }
            .firstOrNull { it.isFile && it.canExecute() }
    }

    @Test
    fun csharpierFormatDocumentRunsThroughPluginAndEditorViewModel() =
        runBlocking<Unit> {
            val csharpier = findCSharpier()
            assumeTrue(csharpier != null, "dotnet-csharpier not installed")
            val root = Files.createTempDirectory("csharp-format").toRealPath().toFile()
            val settings = mockk<SettingsService>()
            every { settings.getCurrentSettings() } returns AllSettings()
            every { settings.settings } returns MutableStateFlow(AllSettings())
            val registry = LanguageRegistry(LanguageServerManager(), settings)
            val langService = LanguageServiceImpl(registry, root.path)
            val context = mockk<PluginContext>(relaxed = true)
            every { context.languages } returns langService
            val plugin =
                DotNetPlugin(tools = {
                    DotNetToolchain(csharpier = csharpier!!.absolutePath)
                }, selection = {
                    su.kidoz.jetaprog.build.dotnet
                        .DotNetWorkspace()
                })
            val editor =
                EditorViewModel(JvmFileSystem(), settings, languageRegistry = registry, workspacePath = root.path)
            try {
                plugin.activate(context)
                val source =
                    (
                        "using System;\n\n" +
                            "class   Sample{public  int  Value {get;set;}" +
                            " void M(){Console.WriteLine(1);}}\n"
                    )
                val file = root.resolve("Sample.cs").apply { writeText(source) }
                editor.perform(EditorIntent.OpenFile(file.path))
                assertTrue(
                    editor.state.value.content
                        .contains("class   Sample"),
                )

                editor.perform(EditorIntent.FormatDocument)
                withTimeout(30_000) {
                    editor.state.first { state ->
                        !state.content.contains("class   Sample") &&
                            "class Sample" in state.content
                    }
                }
                assertTrue("class Sample" in editor.state.value.content)
                assertTrue(
                    "    public int Value { get; set; }" in editor.state.value.content,
                    editor.state.value.content,
                )
            } finally {
                editor.dispose()
                plugin.deactivate()
                registry.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun pluginRegistersUsingAssistAndRazorCompletionsInLanguageRegistry() =
        runBlocking {
            val root = Files.createTempDirectory("csharp-assists").toRealPath().toFile()
            val settings = mockk<SettingsService>()
            every { settings.getCurrentSettings() } returns AllSettings()
            every { settings.settings } returns MutableStateFlow(AllSettings())
            val registry = LanguageRegistry(LanguageServerManager(), settings)
            val langService = LanguageServiceImpl(registry, root.path)
            val context = mockk<PluginContext>(relaxed = true)
            every { context.languages } returns langService
            val plugin =
                DotNetPlugin(
                    tools = { DotNetToolchain() },
                    selection = {
                        su.kidoz.jetaprog.build.dotnet
                            .DotNetWorkspace()
                    },
                )
            try {
                plugin.activate(context)
                val csText = "class Foo { List<string> items; }"
                val csDoc = SnapshotTextDocument.of(root.resolve("Foo.cs").absolutePath, LanguageId.CSHARP, csText)
                val actions =
                    registry.provideCodeActions(
                        csDoc,
                        TextRange(TextPosition(0, 14), TextPosition(0, 14)),
                        CodeActionContext(emptyList()),
                    )
                assertTrue(
                    actions.any { it.title == "Add using System.Collections.Generic" },
                    actions.map { it.title }.toString(),
                )

                val razorText = "@pa"
                val razorDoc =
                    SnapshotTextDocument.of(
                        root.resolve("Index.razor").absolutePath,
                        LanguageId.RAZOR,
                        razorText,
                    )
                val completions =
                    registry.provideCompletions(
                        razorDoc,
                        TextPosition(0, 3),
                        CompletionContext(CompletionTriggerKind.Invoked),
                    )
                assertTrue(completions.items.any { it.label == "page" }, completions.items.map { it.label }.toString())
            } finally {
                plugin.deactivate()
                registry.shutdown()
                root.deleteRecursively()
            }
        }
}
