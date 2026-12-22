package su.kidoz.jetaprog.plugins.dotnet

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.MsBuildDiagnostic
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DotNetEditingTest {
    private val root = Files.createTempDirectory("editor tests ").toFile()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun sdkDiagnosticsUseSavedSourceAndAreRemovedOnEdit() =
        runTest {
            val project = root.resolve("App.csproj").apply { writeText("<Project>\n</Project>") }
            val issue = MsBuildDiagnostic(project.path, 2, 4, true, "MSB1234: sample")
            val provider = DotNetEditing(root.path) { DotNetWorkspace(diagnostics = listOf(issue)) }
            val rule = provider.getRules().single()

            suspend fun lint(text: String) =
                rule.check(DefaultLintContext(fileUri(project.path), "msbuild", text, LintConfiguration()))
            val result = lint(project.readText()).single()
            assertEquals(TextPosition(1, 3), result.range.start)
            assertEquals(LintSeverity.WARNING, result.severity)
            assertTrue(lint("<Project/>").isEmpty())
            assertEquals(LintSeverity.ERROR, lint("<Solution/>").single().severity)
            val windows = lint("<Project>\r\n  <PropertyGrop/>\r\n</Project>").single()
            assertEquals(TextPosition(1, 3), windows.range.start)
        }

    @Test
    fun registeredProvidersResolveLinksAndOfferOnlyLocalFixes() =
        runTest {
            val context = mockk<PluginContext>(relaxed = true)
            val definition = slot<DefinitionProvider>()
            val actions = slot<CodeActionProvider>()
            val hover = slot<HoverProvider>()
            every { context.languages.registerDefinitionProvider(any(), capture(definition)) } returns mockk()
            every { context.languages.registerCodeActionProvider(any(), capture(actions)) } returns mockk()
            every { context.languages.registerHoverProvider(any(), capture(hover)) } returns mockk()
            DotNetEditing(root.path, null).register(context)
            val project = root.resolve("App.csproj").apply { writeText("<Project/>") }
            val content = """<Solution><Project Path="App.csproj"/><Projec/></Solution>"""
            val document = mockk<TextDocument>()
            every { document.uri } returns DocumentUri.file(root.resolve("Work.slnx").path)
            every { document.languageId } returns LanguageId.SLNX
            every { document.getText() } returns content
            every { document.offsetAt(any()) } answers { firstArg<TextPosition>().column }
            every { document.positionAt(any()) } answers { TextPosition(0, firstArg()) }
            val position = TextPosition(0, content.indexOf("App"))
            assertEquals(
                fileUri(project.path),
                definition.captured
                    .provideDefinition(document, position)
                    .single()
                    .uri,
            )
            assertNotNull(hover.captured.provideHover(document, TextPosition(0, 3)))
            val request = CodeActionContext(emptyList())
            val range = TextRange.at(TextPosition(0, content.lastIndexOf("Projec")))
            val action = actions.captured.provideCodeActions(document, range, request).single()
            val edit = requireNotNull(action.edit).changes.getValue(document.uri.value).single()
            assertEquals("Project", edit.newText)
            assertEquals("Projec", content.substring(edit.range.start.column, edit.range.end.column))
            assertTrue(actions.captured.provideCodeActions(document, TextRange.at(position), request).isEmpty())
        }

    @Test
    fun solutionCompletionsDependOnLanguageAndContext() {
        assertTrue("Path" in candidates(LanguageId.SLNX, "<Project "))
        assertTrue("projects" in candidates(LanguageId.SLNF, "{\"solution\": {\""))
        assertTrue("NestedProjects" in candidates(LanguageId.SLN, "GlobalSection("))
        assertTrue("Project" in candidates(LanguageId.MSBUILD, "<Import "))
    }
}
