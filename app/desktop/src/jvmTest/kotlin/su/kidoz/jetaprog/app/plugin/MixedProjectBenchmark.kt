package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** Compare two entry points into the same tree, then keep a C# tab open across unrelated edits. */
class MixedProjectBenchmark {
    private data class Source(
        val path: String,
        val text: String,
        val plugin: String,
        val servers: Set<String> = emptySet(),
    )

    private val sources =
        listOf(
            Source("pyproject.toml", "[project]\nname = 'demo'", "pyproject"),
            Source("main.py", "value = 42", "python", setOf("pyright", "pylsp")),
            Source("web/index.js", "export const x = 1", "javascript-typescript", setOf("typescript-language-server")),
            Source(
                "web/index.ts",
                "export const x: number = 1",
                "javascript-typescript",
                setOf("typescript-language-server"),
            ),
            Source("native/main.c", "int main(void) { return 0; }", "c", setOf("clangd")),
            Source("native/app.cpp", "int answer() { return 42; }", "cpp", setOf("clangd")),
            Source("cli/main.go", "package main\nfunc main() {}", "go", setOf("gopls")),
            Source("lib/src/lib.rs", "pub fn example() {}", "rust", setOf("rust-analyzer")),
            Source("gui/main.vala", "int main() { return 0; }", "vala", setOf("vala-language-server", "vls")),
            Source("gui/api.vapi", "namespace Demo {}", "vala", setOf("vala-language-server", "vls")),
            Source("jvm/Main.java", "class Main {}", "java", setOf("eclipse-jdt-language-server")),
            Source("jvm/Sample.kt", "class Sample", "kotlin", setOf("kotlin-language-server")),
            Source("jvm/application.yml", "server:\n  port: 8080", "spring"),
            Source("Justfile", "hello:\n    echo hello\n", "just"),
        )
    private val commands =
        mapOf(
            "kotlin.mpp.targets.list" to "kotlin.multiplatform",
            "meson.compile" to "meson",
            "dotnet.ef.dbcontext.list" to "dotnet.ef",
            "dotprolog.projects.list" to "dotnet.prolog",
        )

    @Test
    fun openMixedWorkspace() =
        runBlocking {
            val root = Files.createTempDirectory("mixed plugins").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val solution = createSolution(root)
                populate(root)
                app.measureStartup(root, solution, "MIXED_FOLDER_SAMPLE")
                app.measureStartup(solution, solution, "MIXED_SOLUTION_SAMPLE")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                assertNotNull(app.session.value).exercisePlugins(root)
                app.closeProject()
                assertNull(app.session.value)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun populate(root: File) {
        for (source in sources) {
            val file = root.resolve(source.path)
            file.parentFile.mkdirs()
            file.writeText(source.text)
        }
        root.resolve("web/package.json").writeText("""{"name":"web"}""")
        root.resolve("native/CMakeLists.txt").writeText("project(native LANGUAGES C CXX)")
        root.resolve("cli/go.mod").writeText("module example.org/cli\n\ngo 1.22\n")
        root.resolve("lib/Cargo.toml").writeText("[package]\nname = 'demo'\nversion = '0.1.0'\nedition = '2021'\n")
        root.resolve("gui/meson.build").writeText("project('gui', 'vala', 'c')")
        root.resolve("jvm/pom.xml").writeText("<project><groupId>org.springframework.boot</groupId></project>")
        root.resolve("shared").mkdir()
        root.resolve("shared/build.gradle.kts").writeText("plugins { kotlin(\"multiplatform\") }\nkotlin { jvm() }")
        root.resolve("Rules.dplproj").writeText("""<Project Sdk="DotProlog.Sdk" />""")
    }

    private suspend fun ProjectSession.exercisePlugins(root: File) {
        val anchor = setOf("dotnet")
        val covered = anchor + sources.map { it.plugin } + commands.values
        assertEquals(
            covered,
            pluginReports
                .first()
                .plugins
                .map { it.id.removePrefix(PREFIX) }
                .toSet(),
        )
        val program = root.resolve("Program.cs")
        open(program)
        awaitPlugins(anchor)
        for (source in sources) {
            val file = root.resolve(source.path)
            val expected = anchor + source.plugin
            val owner = root.resolve(source.path.substringBefore('/', ""))
            val allowed = source.servers.map { "$it · ${owner.path}" }.toSet()
            if (source.plugin == "java") assertFalse(javaLevelsStarted, source.path)
            if (source.plugin == "kotlin") assertNull(currentKotlinSymbolIndex, source.path)
            val activation =
                measureTime {
                    open(file)
                    awaitPlugins(expected, allowed)
                }
            // Sample again after asynchronous document routing and server startup have had time to run.
            delay(1000)
            val report = pluginReports.first()
            assertEquals(expected, report.activeIds(), source.path)
            report.checkServers(allowed)
            assertEquals(source.plugin == "kotlin", embeddedServerRegistry.hasActiveServer("kotlin"), source.path)
            if (source.plugin == "java") assertTrue(javaLevelsStarted, source.path)
            if (source.plugin == "kotlin") assertNotNull(currentKotlinSymbolIndex, source.path)
            assertFalse(kotlinAnalyzerInitialized, source.path)
            if (source.plugin != "python") assertNull(pythonTools.value, source.path)
            val release =
                measureTime {
                    close(file)
                    awaitPlugins(anchor, allowed, closing = source.plugin)
                }
            val servers = report.servers.map { it.name }
            println(
                "MIXED_EDIT file=${source.path} activate_ms=${activation.inWholeMilliseconds} " +
                    "release_ms=${release.inWholeMilliseconds} servers=$servers",
            )
        }
        for ((command, plugin) in commands) {
            commandService.executeCommand(command)
            awaitPlugins(anchor + plugin)
            awaitPlugins(anchor, closing = plugin)
            println("MIXED_COMMAND command=$command plugin=$plugin")
        }
        close(program)
        awaitPlugins(emptySet(), closing = "dotnet")
        assertFalse(embeddedServerRegistry.hasActiveServer("kotlin"))
        assertFalse(kotlinAnalyzerInitialized)
        assertNull(pythonTools.value)
    }

    private suspend fun ProjectSession.open(file: File) {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        withTimeout(10_000) { languageRegistry.openDocuments.first { fileUri(file.path) in it } }
    }

    private suspend fun ProjectSession.close(file: File) {
        val uri = fileUri(file.path)
        val index =
            editorViewModel.state.value.tabs
                .indexOfFirst { it.uri.value == uri }
        assertTrue(index >= 0, file.path)
        editorViewModel.perform(EditorIntent.CloseTab(index))
        withTimeout(10_000) { languageRegistry.openDocuments.first { uri !in it } }
    }

    private suspend fun ProjectSession.awaitPlugins(
        expected: Set<String>,
        servers: Set<String> = emptySet(),
        closing: String? = null,
    ) {
        val allowed = if (closing == null) expected else expected + closing
        val settled =
            withTimeoutOrNull(30_000) {
                pluginReports.first { report ->
                    report.checkServers(servers)
                    val active = report.activeIds()
                    assertTrue(allowed.containsAll(active), "Unexpected plugins $active, allowed $allowed")
                    if (closing != null) {
                        assertTrue(active.containsAll(expected), "Lost $expected while releasing $closing")
                    }
                    if (active != expected) return@first false
                    if (closing == null) return@first true
                    // A stopping plugin is already absent from activeIds while its providers are being disposed.
                    val status = report.plugins.single { it.id == PREFIX + closing }
                    status.detail.startsWith("Inactive") && report.servers.isEmpty() && pythonTools.value == null
                }
            }
        if (settled == null) error("Timed out waiting for $expected. Current state ${pluginReports.first()}")
    }

    private fun PluginReport.activeIds(): Set<String> =
        plugins.filter { it.active }.map { it.id.removePrefix(PREFIX) }.toSet()

    private fun PluginReport.checkServers(allowed: Set<String>) {
        assertTrue(
            servers.size <= 1 && servers.all { it.name in allowed },
            "Unexpected servers $servers, allowed $allowed",
        )
    }

    private companion object {
        const val PREFIX = "su.kidoz.jetaprog."
    }
}
