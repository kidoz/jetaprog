package su.kidoz.jetaprog.app.dotnet

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Live Roslyn LSP test for C# semantic tokens/inlay hints/usings, Razor symbols, and VB via visualbasic ID. */
@EnabledIfEnvironmentVariable(named = "JETAPROG_ROSLYN", matches = ".+")
class DotNetRoslynFeaturesLiveTest {
    @Test
    fun roslynServesCSharpRazorAndVisualBasicInOneSolution() =
        runBlocking<Unit> {
            val executable = requireNotNull(System.getenv("JETAPROG_ROSLYN"))
            val root = Files.createTempDirectory("roslyn-mixed-sln").toRealPath().toFile()
            val settings = mockk<SettingsService>()
            every { settings.getCurrentSettings() } returns AllSettings()
            every { settings.settings } returns MutableStateFlow(AllSettings())
            val registry = LanguageRegistry(LanguageServerManager(), settings)
            try {
                val csDir = root.resolve("cs").apply { mkdirs() }
                val webDir = root.resolve("web").apply { mkdirs() }
                val vbDir = root.resolve("vb").apply { mkdirs() }
                csDir.resolve("CsApp.csproj").writeText(
                    "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>",
                )
                webDir.resolve("WebApp.csproj").writeText(
                    """<Project Sdk="Microsoft.NET.Sdk.Razor"><PropertyGroup><TargetFramework>net10.0</TargetFramework><Nullable>enable</Nullable><ImplicitUsings>enable</ImplicitUsings></PropertyGroup><ItemGroup><FrameworkReference Include="Microsoft.AspNetCore.App" /></ItemGroup></Project>""",
                )
                vbDir.resolve("VbLib.vbproj").writeText(
                    "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>",
                )
                val solution = root.resolve("Mixed.slnx")
                solution.writeText(
                    """<Solution><Project Path="cs/CsApp.csproj"/><Project Path="web/WebApp.csproj"/><Project Path="vb/VbLib.vbproj"/></Solution>""",
                )
                val csFile = csDir.resolve("Greeter.cs")
                val csSource =
                    "using System.IO;\nusing System;\n\npublic class Greeter {\n    public string Hello(int count) {\n        var path = Path.Combine(\"a\", \"b\");\n        return $\"{count}:{path}\";\n    }\n}\n"
                csFile.writeText(csSource)
                val razorFile = webDir.resolve("Pages").apply { mkdirs() }.resolve("Widget.razor")
                razorFile.writeText(
                    "@page \"/widget\"\n<h1>Hello @name</h1>\n@code { private string name = \"World\"; public int Count { get; set; } }\n",
                )
                val vbFile = vbDir.resolve("Greeter.vb")
                vbFile.writeText(
                    "Public Class Greeter\n    Public Function Greet() As String\n        Return \"hi\"\n    End Function\nEnd Class\n",
                )
                root.dotnet("build", solution.absolutePath, "-v:q")

                val name = "roslyn-language-server"
                val config =
                    LspServerConfig(
                        name = name,
                        languageId = "csharp",
                        command = listOf(executable, "--stdio", "--telemetryLevel", "off", "--logLevel", "Warning"),
                        workingDirectory = root.path,
                        initializationOptions = mapOf("autoLoadProjects" to 0),
                        languageIds = listOf("csharp", "razor", "vb"),
                        pullDiagnostics = true,
                        settings = mapOf("csharp" to emptyMap<String, Any>()),
                        languageIdOverrides = mapOf("vb" to "visualbasic"),
                    )
                registry.registerLspServer(config, fileUri(root.path), listOf(root.path))
                registry.notifyExtension(
                    name,
                    "solution/open",
                    buildJsonObject { put("solution", JsonPrimitive(fileUri(solution.path))) },
                )

                val csUri = fileUri(csFile.path)
                registry.notifyDocumentOpened(csUri, "csharp", csSource)
                withTimeout(60_000) {
                    while (registry.provideDocumentSymbols("csharp", csUri).isEmpty()) delay(300)
                }

                val semantic =
                    withTimeout(45_000) {
                        var tokens: Pair<List<Int>, List<String>>? = null
                        while (tokens == null) {
                            tokens = registry.semanticTokens(csUri, "csharp")
                            if (tokens == null) delay(300)
                        }
                        tokens
                    }
                assertTrue(semantic.first.isNotEmpty())
                assertTrue(semantic.second.isNotEmpty())

                val csDoc = SnapshotTextDocument.of(csFile.path, LanguageId.CSHARP, csSource)
                val hints = registry.provideInlayHints(csDoc, TextRange(TextPosition(4, 0), TextPosition(5, 0)))
                assertTrue(hints.isNotEmpty(), "expected Roslyn inlay hints on local declaration")

                val codeActions =
                    registry.provideLspCodeActions(
                        csDoc,
                        TextRange(TextPosition(0, 0), TextPosition(6, 0)),
                        CodeActionContext(emptyList()),
                    )
                assertTrue(
                    codeActions.none { it.title.startsWith("Fix All:") },
                    "client-only Fix All commands must be filtered",
                )
                val sortUsings = codeActions.first { it.title == "Sort Usings" }
                val edit = assertNotNull(sortUsings.resolveEdit?.invoke() ?: sortUsings.edit)
                val sortedText =
                    edit.changes.getValue(csUri).fold(csSource) { acc, e ->
                        val start = csDoc.offsetAt(e.range.start)
                        val end = csDoc.offsetAt(e.range.end)
                        acc.replaceRange(start, end, e.newText)
                    }
                assertTrue(sortedText.startsWith("using System;\nusing System.IO;"), sortedText.take(80))

                val razorUri = fileUri(razorFile.path)
                registry.notifyDocumentOpened(razorUri, "razor", razorFile.readText())
                withTimeout(60_000) {
                    while (registry.provideDocumentSymbols("razor", razorUri).none { it.name == "Count" }) delay(300)
                }

                val vbUri = fileUri(vbFile.path)
                registry.notifyDocumentOpened(vbUri, "vb", vbFile.readText())
                withTimeout(60_000) {
                    while (registry.provideDocumentSymbols("vb", vbUri).none { it.name.contains("Greet") }) delay(300)
                }

                assertNotNull(registry.synchronizedServer(name, csUri, csSource))
            } finally {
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
