package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.cfamily.CPlugin
import su.kidoz.jetaprog.plugins.cfamily.CppPlugin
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

/** Requires CMake and Meson with C and C++ compilers, clangd and clang-format on PATH. */
class ClangdLiveTest {
    @Test
    fun languagesShareOneServerPerProjectAndReleaseIndependently() =
        runBlocking {
            val root = Files.createTempDirectory("native projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val engine = cmakeProject(root)
                val tools = mesonProject(root)
                val c = engine.resolve("entry.c")
                val cpp = engine.resolve("entry.cpp")
                val sibling = tools.resolve("entry.cpp")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val registry = session.languageRegistry
                session.open(engine.resolve("CMakeLists.txt"))
                val ids = setOf(CPlugin.PLUGIN_ID, CppPlugin.PLUGIN_ID)
                assertFalse(
                    session.pluginReports
                        .first()
                        .plugins
                        .any { it.id in ids && it.active },
                )
                session.configure("c")
                val database = engine.resolve("build/compile_commands.json")
                session.open(database)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )

                session.open(c)
                val shared = session.awaitSource(c, "engine_c")
                session.open(cpp)
                assertEquals(shared.pid(), session.awaitSource(cpp, "engine_cpp").pid())
                session.open(sibling)
                val fallback = session.awaitSource(sibling, "unconfigured")
                assertNotEquals(shared.pid(), fallback.pid())
                session.configure("cpp")
                assertTrue(tools.resolve("builddir/compile_commands.json").isFile)
                awaitExit(fallback)
                val other = session.awaitSource(sibling, "tools_cpp")
                assertTrue(shared.isAlive)
                assertEquals(
                    2,
                    session.pluginReports
                        .first()
                        .servers.size,
                )
                assertNull(registry.synchronizedServer(serverName(engine), fileUri(sibling.path), sibling.readText()))
                session.checkStyle(cpp, 2)
                session.checkStyle(sibling, 6)

                val settings = app.settingsViewModel
                settings.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
                settings.perform(SettingsIntent.TogglePlugin(CPlugin.PLUGIN_ID, false))
                settings.perform(SettingsIntent.Apply)
                withTimeout(10_000) {
                    while (registry.synchronizedServer(serverName(engine), fileUri(c.path), c.readText()) !=
                        null
                    ) {
                        delay(50)
                    }
                }
                assertEquals(shared.pid(), session.awaitSource(cpp, "engine_cpp").pid())
                settings.perform(SettingsIntent.TogglePlugin(CPlugin.PLUGIN_ID, true))
                settings.perform(SettingsIntent.Apply)
                assertEquals(shared.pid(), session.awaitSource(c, "engine_c").pid())
                session.closeSource(cpp)
                delay(1500)
                assertTrue(shared.isAlive)
                session.closeSource(c)
                awaitExit(shared)
                assertEquals(other.pid(), session.awaitSource(sibling, "tools_cpp").pid())
                session.closeSource(sibling)
                awaitExit(other)
                withTimeout(5000) {
                    session.pluginReports.first { report ->
                        report.servers.isEmpty() &&
                            report.plugins.none { it.id in ids && it.active }
                    }
                }
                assertTrue(fileUri(database.path) in registry.openDocuments.value)
                assertFalse(LanguageId.CPP in registry.formatters.getAllFormatters())
                session.open(cpp)
                val restarted = session.awaitSource(cpp, "engine_cpp")
                assertNotEquals(shared.pid(), restarted.pid())
                app.closeProject()
                awaitExit(restarted)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun cmakeProject(root: File): File {
        val dir = project(root, "engine", 2)
        dir.resolve("CMakeLists.txt").writeText(
            """
            cmake_minimum_required(VERSION 3.20)
            project(engine LANGUAGES C CXX)
            set(CMAKE_C_STANDARD 17)
            set(CMAKE_CXX_STANDARD 17)
            add_library(engine STATIC entry.c entry.cpp)
            target_compile_definitions(engine PRIVATE SELECT_engine=1)
            """.trimIndent(),
        )
        return dir
    }

    private fun mesonProject(root: File): File {
        val dir = project(root, "tools", 6)
        dir.resolve("meson.build").writeText(
            """
            project('tools', 'c', 'cpp')
            static_library('tools', 'entry.cpp', cpp_args: ['-DSELECT_tools=1'])
            """.trimIndent(),
        )
        return dir
    }

    private fun project(
        root: File,
        name: String,
        indent: Int,
    ): File {
        val dir = root.resolve(name).apply { mkdir() }
        val style = "BasedOnStyle: LLVM\nIndentWidth: $indent\nAllowShortFunctionsOnASingleLine: None\n"
        dir.resolve(".clang-format").writeText(style)
        for (ext in listOf("c", "cpp")) {
            dir.resolve("entry.$ext").writeText(
                """
                #ifdef SELECT_$name
                int ${name}_$ext(void) { return 42; }
                #else
                int unconfigured(void) { return 0; }
                #endif
                """.trimIndent() + "\n",
            )
        }
        return dir
    }

    private suspend fun ProjectSession.configure(language: String) {
        val output = withTimeout(60_000) { commandService.executeCommand("$language.configure").toString() }
        assertTrue("SUCCESS" in output, output)
    }

    private suspend fun ProjectSession.checkStyle(
        file: File,
        indent: Int,
    ) {
        val formatter = assertNotNull(languageRegistry.formatters.getAllFormatters()[LanguageId.CPP])
        val result =
            formatter.formatDocument(
                "int answer(){return 42;}",
                FormattingOptions(documentUri = fileUri(file.path)),
            )
        assertTrue("\n${" ".repeat(indent)}return 42;" in assertIs<FormattingResult.Success>(result).formattedText)
    }

    private suspend fun ProjectSession.open(file: File) {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        withTimeout(5000) { languageRegistry.openDocuments.first { fileUri(file.path) in it } }
    }

    private fun serverName(root: File) = "clangd · ${root.path}"

    private suspend fun ProjectSession.awaitSource(
        file: File,
        symbol: String,
    ): ProcessHandle {
        val name = serverName(file.parentFile)
        val uri = fileUri(file.path)
        val report = withTimeout(30_000) { pluginReports.first { it.servers.any { server -> server.name == name } } }
        val process = ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
        println("CLANGD_SERVER $name pid=${process.pid()} symbol=$symbol")
        withTimeout(15_000) {
            while (languageRegistry.synchronizedServer(name, uri, file.readText()) == null) delay(50)
            while (languageRegistry.provideDocumentSymbols(file.extension, uri).none { it.name == symbol }) delay(100)
        }
        return process
    }

    private suspend fun ProjectSession.closeSource(file: File) {
        val uri = fileUri(file.path)
        val index =
            editorViewModel.state.value.tabs
                .indexOfFirst { it.uri.value == uri }
        editorViewModel.perform(EditorIntent.CloseTab(index))
        withTimeout(5000) { languageRegistry.openDocuments.first { uri !in it } }
    }

    private suspend fun awaitExit(process: ProcessHandle) {
        withTimeout(15_000) { while (process.isAlive) delay(100) }
        println("CLANGD_SERVER exited pid=${process.pid()}")
    }
}
