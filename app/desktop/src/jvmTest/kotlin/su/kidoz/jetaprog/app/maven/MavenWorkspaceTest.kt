package su.kidoz.jetaprog.app.maven

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.build.maven.MavenOptions
import su.kidoz.jetaprog.build.maven.readMavenProject
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.mavenLaunch
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionTriggerKind
import su.kidoz.jetaprog.plugins.java.spring.SpringPlugin
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MavenWorkspaceTest {
    @Test
    fun cancelledSaveStopsBothMavenBuildPaths() =
        runBlocking {
            val dir = Files.createTempDirectory("maven-save").toFile()
            try {
                var saves = 0
                val session =
                    ProjectMaven(this, dir.path, mockk(), { true }, {}, {}, { false }) {
                        saves++
                        false
                    }
                session.build("package")
                assertEquals("Build cancelled", withTimeout(5000) { session.state.first { !it.busy } }.status)
                session.compileAndSync()
                assertEquals("Build cancelled", withTimeout(5000) { session.state.first { !it.busy } }.status)
                assertEquals(2, saves)
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun readingIsPassiveAndSyncRequiresTrust() =
        runBlocking {
            val dir = Files.createTempDirectory("passive maven").toFile()
            try {
                dir.resolve("pom.xml").writeText("<project><artifactId>app</artifactId></project>")
                var requests = 0
                val session =
                    ProjectMaven(this, dir.path, mockk(), {
                        requests++
                        false
                    }, {}, {}, { false })
                session.open()
                withTimeout(5000) { session.state.first { !it.busy } }
                assertEquals(0, requests)
                assertEquals(
                    "app",
                    session.state.value.module
                        ?.artifact,
                )
                session.sync()
                withTimeout(5000) { session.state.first { !it.busy } }
                assertEquals(1, requests)
                assertTrue(
                    session.state.value.status
                        .contains("disabled"),
                )
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_MAVEN_FIXTURE", matches = ".+")
    fun offlineSyncFeedsEditorAndRecoversSibling() {
        val fixture = System.getenv("JETAPROG_MAVEN_FIXTURE")?.let(::File) ?: return
        val root = Files.createTempDirectory("import Maven").toFile()
        val app = JetaProgApplication(mcpPort = 0)
        runBlocking {
            try {
                for (module in listOf(".", "boot", "plain", "micro")) {
                    val target = root.resolve(module).apply { mkdirs() }
                    fixture.resolve(module).resolve("pom.xml").copyTo(target.resolve("pom.xml"))
                    fixture
                        .resolve(module)
                        .resolve("src")
                        .takeIf(File::isDirectory)
                        ?.copyRecursively(target.resolve("src"))
                }
                val plain = root.resolve("plain/pom.xml")
                val profile =
                    "<profiles><profile><id>other</id><properties><maven.compiler.release>11</maven.compiler.release>" +
                        "</properties></profile></profiles>"
                plain.writeText(plain.readText().replace("</project>", profile + "</project>"))
                val pom = root.resolve("boot/pom.xml")
                val edge =
                    "<dependency><groupId>study</groupId>" +
                        "<artifactId>plain</artifactId><version>1</version></dependency>"
                val marker = "</dependencyManagement><dependencies>"
                pom.writeText(pom.readText().replace(marker, marker + edge))
                app.openProject(root.path)
                val session = requireNotNull(app.session.value)
                val maven = session.maven
                maven.configure(MavenOptions(offline = true, settings = fixture.resolve("settings.xml").path))
                maven.sync()
                withTimeout(10_000) { app.gradleApprovals.requests.first { it != null } }?.allow()
                val partial = withTimeout(60_000) { maven.state.first { !it.busy } }
                val boot = requireNotNull(partial.project).modules.single { it.artifact == "boot" }
                assertTrue(boot.tree.orEmpty().any { it.id == "study:plain" })
                assertTrue(partial.project.problems.isNotEmpty())
                maven.compileAndSync()
                val synced = withTimeout(90_000) { maven.state.first { !it.busy } }
                assertTrue(synced.status.startsWith("Synced"), synced.output.takeLast(20).toString())
                val registry = session.languageRegistry
                val bootPath = root.resolve("boot/src/main/resources/application.properties").path
                registry.notifyDocumentOpened(fileUri(bootPath), "properties", "")
                withTimeout(10000) {
                    session.pluginReports.first { snapshot ->
                        snapshot.plugins.any { it.active && it.id == SpringPlugin.PLUGIN_ID }
                    }
                }

                suspend fun properties(path: String): Set<String> {
                    val doc = SnapshotTextDocument.of(path, LanguageId("properties"), "")
                    val context = CompletionContext(CompletionTriggerKind.Invoked)
                    return registry
                        .provideCompletions(doc, TextPosition(0, 0), context)
                        .items
                        .map { it.label }
                        .toSet()
                }
                val bootKeys = properties(bootPath)
                val microKeys = properties(root.resolve("micro/src/main/resources/application.properties").path)
                assertTrue(bootKeys.size > 1000, "Boot keys: ${bootKeys.size}")
                assertTrue(microKeys.size > 50, "Micronaut keys: ${microKeys.size}")
                assertFalse("server.port" in microKeys)
                assertFalse("micronaut.server.port" in bootKeys)
                assertTrue(properties(root.resolve("plain/application.properties").path).isEmpty())
                maven.configure(
                    maven.state.value.options
                        .copy(profiles = "other"),
                )
                assertTrue(maven.state.value.stale)
                assertTrue(maven.state.value.resolved == null)
                assertTrue(properties(bootPath).size < bootKeys.size)
                maven.select(requireNotNull(synced.resolved).modules.single { it.artifact == "boot" })
                maven.preview("study:plain", remove = true)
                val preview = withTimeout(5000) { maven.state.first { !it.busy } }
                assertTrue(requireNotNull(preview.preview).removed.contains("<artifactId>plain</artifactId>"))
                assertTrue(pom.readText().contains(edge))
                maven.applyPreview()
                val updated = withTimeout(60000) { maven.state.first { !it.busy } }
                assertTrue(updated.status.startsWith("Synced"), updated.status)
                assertFalse(pom.readText().contains(edge))
                val modules = requireNotNull(updated.resolved).modules
                assertEquals("11", modules.single { it.artifact == "plain" }.release)
                assertEquals("17", modules.single { it.artifact == "boot" }.release)
                assertTrue(updated.changes.getValue(boot.directory).any { it.startsWith("- study:plain:") })
            } finally {
                app.shutdown()
                withContext(Dispatchers.IO) { root.deleteRecursively() }
            }
        }
    }

    @Test
    fun separateModuleKeysAndLaunchProfiles() =
        runBlocking {
            val root = Files.createTempDirectory("maven modules").toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                root.resolve("pom.xml").writeText(
                    "<project><artifactId>root</artifactId><modules><module>boot</module><module>micro</module>" +
                        "<module>plain</module></modules></project>",
                )

                fun module(
                    name: String,
                    group: String,
                    artifact: String,
                ) {
                    val dir = root.resolve(name).apply { mkdir() }
                    dir.resolve("pom.xml").writeText(
                        "<project><artifactId>$name</artifactId><dependencies><dependency><groupId>$group</groupId>" +
                            "<artifactId>$artifact</artifactId></dependency></dependencies></project>",
                    )
                }
                module("plain", "org.springframework", "spring-context")
                module("boot", "org.springframework.boot", "spring-boot-starter")
                module("micro", "io.micronaut", "micronaut-context")
                module("tests", "org.springframework.boot", "spring-boot")
                val testPom = root.resolve("tests/pom.xml")
                testPom.writeText(testPom.readText().replace("</dependency>", "<scope>test</scope></dependency>"))
                module("bom", "org.springframework.boot", "spring-boot")
                val bom = root.resolve("bom/pom.xml")
                bom.writeText(
                    bom
                        .readText()
                        .replace("<dependencies>", "<dependencyManagement><dependencies>")
                        .replace("</dependencies>", "</dependencies></dependencyManagement>"),
                )
                root.resolve("other").mkdir()
                root.resolve("other/build.gradle.kts").writeText("""implementation("io.micronaut:micronaut-runtime")""")
                app.openProject(root.path)
                val session = requireNotNull(app.session.value)
                val registry = session.languageRegistry
                val uri = fileUri(root.resolve("micro/application.yml").path)
                registry.notifyDocumentOpened(uri, "yaml", "")
                withTimeout(15000) {
                    session.pluginReports.first { snapshot ->
                        snapshot.plugins.any { it.active && it.id == SpringPlugin.PLUGIN_ID }
                    }
                }

                suspend fun keys(
                    name: String,
                    ext: String = "properties",
                    source: String = "main",
                ): Set<String> {
                    val path = root.resolve("$name/src/$source/resources/application-local.$ext").path
                    val language = if (ext == "properties") LanguageId("properties") else LanguageId.YAML
                    assertEquals(language, LanguageDefinitionRegistry.detect(path))
                    val doc = SnapshotTextDocument.of(path, language, "")
                    val context = CompletionContext(CompletionTriggerKind.Invoked)
                    return registry
                        .provideCompletions(doc, TextPosition(0, 0), context)
                        .items
                        .map { it.label }
                        .toSet()
                }
                assertTrue("micronaut.server.port" in keys("micro"))
                assertTrue("micronaut" in keys("micro", "yaml"))
                assertFalse("server.port" in keys("micro"))
                assertTrue("server.port" in keys("boot"))
                assertFalse("micronaut.server.port" in keys("boot"))
                assertFalse("server.port" in keys("bom"))
                assertFalse("server.port" in keys("tests"))
                assertTrue("server.port" in keys("tests", source = "test"))
                assertTrue("micronaut.server.port" in keys("other"))
                assertFalse("server.port" in keys("other"))
                assertFalse("server.port" in keys("plain"))
                assertFalse("micronaut.server.port" in keys("plain"))
                val boot = readMavenProject(root).modules.single { it.artifact == "boot" }
                val run =
                    boot.launch(
                        root,
                        MavenOptions("ci", offline = true, settings = "settings.xml"),
                        "spring-boot:run",
                        "dev",
                        "",
                        false,
                    )
                val command = (run.settings as ConfigurationSettings.Java).mavenLaunch(root.path).command
                assertTrue("-Pci" in command && "-Dspring-boot.run.profiles=dev" in command)
                assertTrue(boot.directory.resolve("pom.xml").path in command)
                assertFalse("-am" in command)
                assertTrue(root.resolve("settings.xml").path in command)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
