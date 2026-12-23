package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.java.JavaPlugin
import su.kidoz.jetaprog.plugins.kotlin.KotlinPlugin
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opt-in test requiring jdtls and kotlin-language-server. */
class JvmServerLiveTest {
    @Test
    fun openSourcesShareServersOnlyWithinTheirBuildAndLanguage() =
        runBlocking {
            val root = Files.createTempDirectory("jvm projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val first = build(root, "first")
                val second = build(root, "second")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )

                val java = session.openSource(first, "Alpha.java")
                assertEquals(java.pid(), session.openSource(first, "Beta.java").pid())
                val sibling = session.openSource(second, "Alpha.java")
                assertNotEquals(java.pid(), sibling.pid())
                val other = second.resolve("Alpha.java")
                assertNull(
                    session.languageRegistry.synchronizedServer(
                        serverName(first, "java"),
                        fileUri(other.path),
                        other.readText(),
                    ),
                )
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                session.closeSource(first.resolve("Alpha.java"))
                session.closeSource(first.resolve("Beta.java"))
                awaitExit(java)
                assertTrue(sibling.isAlive)

                val kotlin = session.openSource(first, "Sample.kt")
                assertTrue(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                val settings = app.settingsViewModel
                settings.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
                settings.perform(SettingsIntent.TogglePlugin(KotlinPlugin.PLUGIN_ID, false))
                settings.perform(SettingsIntent.Apply)
                awaitExit(kotlin)
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                assertFalse(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                assertTrue(sibling.isAlive)
                settings.perform(SettingsIntent.TogglePlugin(KotlinPlugin.PLUGIN_ID, true))
                settings.perform(SettingsIntent.Apply)
                val restarted = session.awaitServer(first, "Sample.kt")
                assertNotEquals(kotlin.pid(), restarted.pid())
                assertTrue(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                session.closeSource(first.resolve("Sample.kt"))
                awaitExit(restarted)
                assertFalse(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                app.closeProject()
                awaitExit(sibling)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun openJdkDefinitionAndFollowItsSuperinterface() =
        runBlocking {
            val root = Files.createTempDirectory("java library").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                WorkspaceTrust(root.path, { true }).allow()
                val source = root.resolve("Example.java")
                source.writeText("import java.util.List;\nclass Example { List<String> names; }")
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                session.openSource(root, source.name)
                val service = session.navigationService
                val list = assertNotNull(service.getDefinition(source.path, TextPosition(1, 17)))
                session.openLibrary(list, "List")
                val state = session.editorViewModel.state.value
                val line = state.content.lines()[state.cursor.position.line]
                val parent = "SequencedCollection"
                val column = line.indexOf(parent)
                assertTrue(column >= 0)
                val position = TextPosition(state.cursor.position.line, column)
                val next = service.libraryDefinitions(assertNotNull(list.library), position).single()
                session.openLibrary(next, parent)
                assertEquals(3, session.editorViewModel.state.value.tabs.size)
                assertEquals(list.library, service.goBack()?.library)
                assertEquals(next.library, service.goForward()?.library)
                assertEquals(listOf(source.path), service.getRecentFiles().map { it.filePath })
                assertEquals(setOf(fileUri(source.path)), session.languageRegistry.openDocuments.value.keys)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    /** Optional local Spring Web binary and sources, with no build or network lookup. */
    @Test
    fun openSpringAnnotationWithAndWithoutSources() =
        runBlocking {
            val jar = System.getenv("JETAPROG_TEST_SPRING_WEB")?.let(::File)
            val sources = System.getenv("JETAPROG_TEST_SPRING_SOURCES")?.let(::File)
            assumeTrue(jar != null && sources != null, "Supply the Spring Web and source JAR paths.")
            val entry = "org/springframework/web/bind/annotation/RestController.java"
            val original =
                ZipFile(requireNotNull(sources)).use { zip ->
                    zip.getInputStream(zip.getEntry(entry)).bufferedReader().use { it.readText() }
                }
            for (attached in listOf(true, false)) {
                val root = Files.createTempDirectory("spring library").toRealPath().toFile()
                val app = JetaProgApplication(mcpPort = 0)
                try {
                    WorkspaceTrust(root.path, { true }).allow()
                    requireNotNull(jar).copyTo(root.resolve("web.jar"))
                    if (attached) requireNotNull(sources).copyTo(root.resolve("source.jar"))
                    val attachment = if (attached) "sourcepath=\"source.jar\"" else ""
                    root.resolve(".project").writeText(
                        """<projectDescription><name>TestLib</name><projects/><buildSpec>
                            <buildCommand><name>org.eclipse.jdt.core.javabuilder</name><arguments/></buildCommand>
                            </buildSpec><natures><nature>org.eclipse.jdt.core.javanature</nature></natures>
                            </projectDescription>""",
                    )
                    root.resolve(".classpath").writeText(
                        """<classpath><classpathentry kind="src" path="src"/>
                            <classpathentry kind="con" path="org.eclipse.jdt.launching.JRE_CONTAINER"/>
                            <classpathentry kind="lib" path="web.jar" $attachment/>
                            <classpathentry kind="output" path="bin"/></classpath>""",
                    )
                    val source = root.resolve("src/Example.java")
                    source.parentFile.mkdirs()
                    source.writeText(
                        "import org.springframework.web.bind.annotation.RestController;\n@RestController class Example {}",
                    )
                    app.openProject(root.path)
                    val session = assertNotNull(app.session.value)
                    session.openSource(root, "src/Example.java")
                    val target =
                        withTimeout(20_000) {
                            var declaration: NavigationTarget? = null
                            while (declaration == null) {
                                declaration = session.navigationService.getDefinition(source.path, TextPosition(1, 2))
                                if (declaration == null) delay(150)
                            }
                            declaration
                        }
                    session.openLibrary(target, "RestController")
                    val content = session.editorViewModel.state.value.content
                    assertTrue("@interface RestController" in content)
                    assertEquals(attached, content.lines() == original.lines())
                } finally {
                    app.shutdown()
                    root.deleteRecursively()
                }
            }
        }

    private suspend fun ProjectSession.openLibrary(
        target: NavigationTarget,
        name: String,
    ) {
        val document = assertNotNull(target.library)
        editorViewModel.perform(EditorIntent.NavigateTo(target.filePath, target.position, library = document))
        val state =
            withTimeout(15_000) {
                editorViewModel.state.first { state ->
                    val caret = state.cursor.position
                    state.activeTab?.library == document &&
                        state.content
                            .lines()[caret.line]
                            .drop(caret.column)
                            .startsWith(name)
                }
            }
        val position = state.cursor.position
        if (target.position != TextPosition.Zero) assertEquals(target.position, position)
        println("JVM_LIBRARY ${document.displayPath} $position")
    }

    private fun build(
        root: File,
        name: String,
    ): File =
        root.resolve(name).apply {
            mkdir()
            resolve("settings.gradle").writeText("rootProject.name = '$name'")
            resolve("Alpha.java").writeText("public class Alpha {}")
            resolve("Beta.java").writeText("public class Beta {}")
            resolve("Sample.kt").writeText("class Sample")
        }

    private fun serverName(
        root: File,
        language: String,
    ): String {
        val server =
            if (language ==
                "java"
            ) {
                JavaPlugin.LANGUAGE_SERVER_NAME
            } else {
                KotlinPlugin.DEFAULT_KOTLIN_LSP_COMMAND
            }
        return "$server · ${root.path}"
    }

    private suspend fun ProjectSession.openSource(
        root: File,
        name: String,
    ): ProcessHandle {
        editorViewModel.perform(EditorIntent.OpenFile(root.resolve(name).path))
        return awaitServer(root, name)
    }

    private suspend fun ProjectSession.awaitServer(
        root: File,
        name: String,
    ): ProcessHandle {
        val file = root.resolve(name)
        val language = if (file.extension == "java") "java" else "kotlin"
        val serverName = serverName(root, language)
        val uri = fileUri(file.path)
        val report =
            withTimeout(60_000) {
                pluginReports.first {
                    it.servers.any { server ->
                        server.name == serverName
                    }
                }
            }
        val process = ProcessHandle.of(report.servers.single { it.name == serverName }.pid).orElseThrow()
        println("JVM_SERVER $serverName pid=${process.pid()}")
        withTimeout(45_000) {
            while (languageRegistry.synchronizedServer(serverName, uri, file.readText()) == null) delay(50)
            while (languageRegistry
                    .provideDocumentSymbols(
                        language,
                        uri,
                    ).none { it.name == file.nameWithoutExtension }
            ) {
                delay(150)
            }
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
        println("JVM_SERVER exited pid=${process.pid()}")
    }
}
