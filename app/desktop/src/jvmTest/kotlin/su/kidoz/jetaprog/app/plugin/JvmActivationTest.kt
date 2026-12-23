package su.kidoz.jetaprog.app.plugin

import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.java.JavaPlugin
import su.kidoz.jetaprog.plugins.java.spring.SpringPlugin
import su.kidoz.jetaprog.plugins.kotlin.KotlinPlugin
import su.kidoz.jetaprog.plugins.kotlin.mpp.KotlinMultiplatformPlugin
import su.kidoz.jetaprog.plugins.runtime.services.WorkspaceServiceImpl
import su.kidoz.jetaprog.plugins.support.DocumentSyncListener
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JvmActivationTest {
    @Test
    fun onlyAppleSiliconDefaultsToNativeJavaDiscovery() {
        val native = mapOf("JAVA_ARCH" to "arm64")
        assertEquals(native, javaServerEnvironment("Mac OS X", "aarch64", null))
        assertEquals(native, javaServerEnvironment("Mac OS X", "arm64", null))
        assertTrue(javaServerEnvironment("Mac OS X", "aarch64", "x86_64").isEmpty())
        assertTrue(javaServerEnvironment("Mac OS X", "x86_64", null).isEmpty())
        assertTrue(javaServerEnvironment("Linux", "aarch64", null).isEmpty())
        assertTrue(javaServerEnvironment("Windows 11", "aarch64", null).isEmpty())
    }

    @Test
    fun projectRootsRespectBuildBoundaries() {
        val root = Files.createTempDirectory("jvm roots").toFile()
        try {
            val child = root.resolve("child").apply { mkdir() }
            val source = child.resolve("src/Test.kt").path
            assertEquals(root.path, jvmProjectRoot(root.path, source))
            child.resolve("build.gradle.kts").createNewFile()
            assertEquals(child.path, jvmProjectRoot(root.path, source))
            root.resolve("settings.gradle").createNewFile()
            assertEquals(root.path, jvmProjectRoot(root.path, source))
            child.resolve("settings.gradle.kts").createNewFile()
            assertEquals(child.path, jvmProjectRoot(root.path, source))
            val nested = child.resolve("nested").apply { mkdir() }
            nested.resolve("pom.xml").createNewFile()
            assertEquals(nested.path, jvmProjectRoot(root.path, nested.resolve("Main.java").path))
            assertEquals(root.path, jvmProjectRoot(child.path, root.resolve("External.java").path))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun folderAndExplicitSolutionSkipFrameworkProbesWithoutDemand() =
        runBlocking {
            val root = Files.createTempDirectory("mixed build").toFile()
            try {
                val solution = root.resolve("App.sln").apply { createNewFile() }
                val sibling = root.resolve("tools").apply { mkdir() }
                sibling.resolve("build.gradle.kts").writeText("""plugins { kotlin("multiplatform") }""")
                sibling.resolve("pom.xml").writeText("<project/>")
                sibling.resolve("Sample.java").createNewFile()
                sibling.resolve("Sample.kt").createNewFile()
                val build = mockk<BuildModelService>()
                val scan =
                    ProjectPluginScan(
                        WorkspaceServiceImpl(JvmFileSystem(), root.path, mockk()),
                        build,
                        listOf(
                            JavaPlugin.descriptor(),
                            KotlinPlugin.descriptor(),
                            SpringPlugin.descriptor(),
                            KotlinMultiplatformPlugin.descriptor(),
                        ),
                    )
                assertEquals(ProjectFeatures(java = true, kotlin = true), scan.detect(null))
                val selected = DotNetWorkspace(entry = solution.path)
                assertEquals(ProjectFeatures(), scan.detect(selected, springConfigurationOpen = true))
                coVerify(exactly = 0) { build.hasDependency(any()) }
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun frameworkFeaturesWorkWithoutStartingLanguagePlugins() =
        runBlocking {
            val root = Files.createTempDirectory("jvm metadata").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                root.resolve("Main.java").writeText("class Main {}")
                root.resolve("Sample.kt").writeText("class Sample")
                val pom =
                    root.resolve("pom.xml").apply {
                        writeText("<project><groupId>org.springframework.boot</groupId></project>")
                    }
                val script = root.resolve("shared/build.gradle.kts")
                script.parentFile.mkdir()
                script.writeText(
                    """plugins { kotlin("multiplatform") }
                    |kotlin { jvm() }
                    """.trimMargin(),
                )
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val registry = session.languageRegistry
                val frameworks = setOf(SpringPlugin.PLUGIN_ID, KotlinMultiplatformPlugin.PLUGIN_ID)
                val languages = setOf(JavaPlugin.PLUGIN_ID, KotlinPlugin.PLUGIN_ID)
                registry.notifyDocumentOpened(fileUri(pom.path), "xml", pom.readText())
                val initial = session.pluginReports.first()
                assertTrue(initial.plugins.none { it.active && it.id in frameworks + languages })
                assertTrue(initial.servers.isEmpty())
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                assertFalse(session.kotlinIndex.started)

                val command = "kotlin.mpp.targets.list"
                assertEquals("shared: jvm", session.commandService.executeCommand(command))
                val config = fileUri(root.resolve("application-dev.yml").path)
                registry.notifyDocumentOpened(config, "yaml", "server:")
                val active =
                    withTimeout(10_000) {
                        session.pluginReports.first { status ->
                            status.plugins.any {
                                it.active &&
                                    it.id == SpringPlugin.PLUGIN_ID
                            }
                        }
                    }
                assertTrue(active.plugins.none { it.active && it.id in languages })
                assertTrue(active.servers.isEmpty())
                registry.notifyDocumentClosed(config, "yaml")
                withTimeout(10_000) {
                    session.pluginReports.first { status -> status.plugins.none { it.active && it.id in frameworks } }
                }
                script.writeText(script.readText().replace("jvm()", "iosArm64()"))
                assertEquals("shared: iosArm64", session.commandService.executeCommand(command))
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                assertFalse(session.kotlinIndex.started)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun lateRegistrationReceivesUnsavedTextAndCanDetach() =
        runBlocking {
            val registry = LanguageRegistry(mockk(), mockk(relaxed = true))
            val uri = "file:///test/Sample.kt"
            registry.notifyDocumentOpened(uri, "kotlin", "original")
            registry.notifyDocumentChanged(uri, "kotlin", "updated")
            registry.notifyDocumentOpened("file:///test/pom.xml", "xml", "")
            val listener = mockk<DocumentSyncListener>(relaxed = true)
            val subscription = registry.attachDocumentSyncListener("kotlin", listener)
            coVerify(exactly = 1) { listener.documentOpened(uri, "kotlin", "updated") }
            coVerify(exactly = 0) { listener.documentOpened(any(), "xml", any()) }
            subscription.dispose()
            registry.notifyDocumentClosed(uri, "kotlin")
            coVerify(exactly = 0) { listener.documentClosed(any(), any()) }
        }
}
