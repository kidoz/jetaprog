package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.javascript.JavaScriptTypeScriptPlugin
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opt-in test requiring typescript-language-server, TypeScript and Prettier on PATH. */
class FrontendServerLiveTest {
    @Test
    fun metadataStaysColdAndEachFrontendReleasesIndependently() =
        runBlocking {
            val root = Files.createTempDirectory("frontend projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val solution = createSolution(root)
                val web = root.resolve("web").apply { mkdir() }
                val admin = root.resolve("admin").apply { mkdir() }
                val manifest = web.resolve("package.json").apply { writeText("""{"name":"web"}""") }
                val config =
                    web.resolve("tsconfig.json").apply {
                        writeText(
                            """
                            {
                              "compilerOptions": {
                                "allowJs": true,
                                "jsx": "preserve",
                                "paths": {"@shared": ["./shared.ts"]}
                              }
                            }
                            """.trimIndent(),
                        )
                    }
                admin.resolve("jsconfig.json").writeText("{}")
                web.resolve(".prettierrc").writeText("""{"singleQuote":true,"semi":false}""")
                admin.resolve(".prettierrc").writeText("""{"singleQuote":false,"semi":true}""")
                val shared = web.resolve("shared.ts").apply { writeText("export const message = 'hello';\n") }
                web.resolve("model.ts").writeText("export interface Row { title: string }\n")
                web.resolve("barrel.ts").writeText("export * from './model'\n")
                val ts =
                    web.resolve("component.tsx").apply {
                        writeText(
                            "import { message } from '@shared';\nexport const View = () => <div>{message}</div>;\n" +
                                "import { Row } from './barrel';\n" +
                                "const rows: Row[] = [{title: message}];\n" +
                                "export const names = rows.map(row => row.title);\n",
                        )
                    }
                val js = web.resolve("helper.js").apply { writeText("export const helper = 1;\n") }
                val other = admin.resolve("admin.js").apply { writeText("export const admin = 2;\n") }
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                // Only this generated fixture needs permission to start its test server.
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                val editor = session.editorViewModel
                val registry = session.languageRegistry
                for (file in listOf(manifest, config)) {
                    editor.perform(EditorIntent.OpenFile(file.path))
                    withTimeout(5000) { registry.openDocuments.first { fileUri(file.path) in it } }
                    val report = session.pluginReports.first()
                    assertFalse(report.plugins.single { it.id == JavaScriptTypeScriptPlugin.PLUGIN_ID }.active)
                    assertTrue(report.servers.isEmpty())
                }

                val first = session.openSource(ts, "typescript", "View")
                val definitions =
                    registry.provideDefinition(
                        TextDocumentAdapter(editor.state.value),
                        TextPosition(0, 10),
                    )
                assertTrue(
                    definitions.any { it.uri.filePath() == shared.path },
                    "Missing tsconfig path alias in $definitions",
                )
                assertEquals(
                    shared.path,
                    session.navigationService.getDefinition(ts.path, TextPosition(0, 10))?.filePath,
                )
                val title = TextPosition(4, ts.readLines()[4].indexOf("title") + 1)
                val model = registry.provideDefinition(TextDocumentAdapter(editor.state.value), title)
                assertTrue(model.any { it.uri.filePath() == web.resolve("model.ts").path })
                assertEquals(first.pid(), session.openSource(js, "javascript", "helper").pid())
                val second = session.openSource(other, "javascript", "admin")
                assertNotEquals(first.pid(), second.pid())
                assertEquals(
                    2,
                    session.pluginReports
                        .first()
                        .servers.size,
                )
                assertNull(registry.synchronizedServer(serverName(web), fileUri(other.path), other.readText()))

                val formatter = assertNotNull(registry.formatters.getFormatter(LanguageId.JAVASCRIPT))

                suspend fun formatted(file: File): String {
                    val options = FormattingOptions(documentUri = fileUri(file.path))
                    val result = formatter.formatDocument("const value=\"test\"", options)
                    return assertIs<FormattingResult.Success>(result).formattedText
                }
                assertEquals("const value = 'test'\n", formatted(js))
                assertEquals("const value = \"test\";\n", formatted(other))

                suspend fun close(file: File) {
                    val index =
                        editor.state.value.tabs
                            .indexOfFirst { it.uri.value == fileUri(file.path) }
                    editor.perform(EditorIntent.CloseTab(index))
                    withTimeout(5000) { registry.openDocuments.first { fileUri(file.path) !in it } }
                }
                close(ts)
                delay(1500)
                assertTrue(first.isAlive)
                close(js)
                awaitExit(first)
                assertTrue(second.isAlive)
                assertEquals(
                    listOf(second.pid()),
                    session.pluginReports
                        .first()
                        .servers
                        .map { it.pid },
                )
                assertTrue(
                    registry.provideDocumentSymbols("javascript", fileUri(other.path)).any { it.name == "admin" },
                )
                val restarted = session.openSource(js, "javascript", "helper")
                assertNotEquals(first.pid(), restarted.pid())
                close(other)
                close(js)
                awaitExit(second)
                awaitExit(restarted)
                withTimeout(5000) {
                    session.pluginReports.first { report ->
                        report.servers.isEmpty() &&
                            report.plugins.none { it.id == JavaScriptTypeScriptPlugin.PLUGIN_ID && it.active }
                    }
                }
                val formatters = registry.formatters.getAllFormatters()
                assertFalse(LanguageId.JAVASCRIPT in formatters)
                assertFalse(LanguageId.TYPESCRIPT in formatters)
                assertTrue(fileUri(manifest.path) in registry.openDocuments.value)
                val afterIdle = session.openSource(ts, "typescript", "View")
                app.closeProject()
                awaitExit(afterIdle)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun serverName(root: File) = "${JavaScriptTypeScriptPlugin.LANGUAGE_SERVER_NAME} · ${root.path}"

    private suspend fun ProjectSession.openSource(
        file: File,
        language: String,
        symbol: String,
    ): ProcessHandle {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        val name = serverName(file.parentFile)
        val uri = fileUri(file.path)
        val report = withTimeout(30_000) { pluginReports.first { it.servers.any { server -> server.name == name } } }
        val process = ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
        println("FRONTEND_SERVER $name pid=${process.pid()}")
        withTimeout(15_000) {
            while (languageRegistry.synchronizedServer(name, uri, file.readText()) == null) delay(50)
        }
        val symbols = languageRegistry.provideDocumentSymbols(language, uri)
        assertTrue(symbols.any { it.name == symbol }, "Expected $symbol in $symbols")
        return process
    }

    private suspend fun awaitExit(process: ProcessHandle) {
        withTimeout(15_000) { while (process.isAlive) delay(100) }
        println("FRONTEND_SERVER exited pid=${process.pid()}")
    }
}
