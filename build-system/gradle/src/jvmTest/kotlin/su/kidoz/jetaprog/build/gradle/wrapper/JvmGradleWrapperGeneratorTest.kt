package su.kidoz.jetaprog.build.gradle.wrapper

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.build.gradle.importer.GradleProjectImporter
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmGradleWrapperGeneratorTest {
    private lateinit var projectDir: File

    @BeforeTest
    fun setUp() {
        projectDir = createTempDirectory("gradle-wrapper-generator").toFile()
    }

    @AfterTest
    fun tearDown() {
        projectDir.deleteRecursively()
    }

    @Test
    fun toolingReleasesItsOwnDaemonsAfterGenerationAndImport(): Unit =
        runBlocking {
            val registry = File(projectDir, "daemons")
            File(projectDir, "gradle.properties").writeText(
                "org.gradle.daemon.registry.base=${registry.invariantSeparatorsPath}\norg.gradle.daemon.idletimeout=30000",
            )
            val pid = File(projectDir, "daemon.pid")
            File(projectDir, "settings.gradle").writeText(
                "rootProject.name = 'probe'\nfile('daemon.pid').text = ProcessHandle.current().pid().toString()",
            )
            JvmGradleWrapperGenerator().generate(projectDir.path, GradleWrapperSpec("9.7.0")).getOrThrow()
            awaitDaemonExit(pid)
            pid.delete()
            assertEquals("probe", GradleProjectImporter().import(projectDir.path).getOrThrow().rootName)
            awaitDaemonExit(pid)
        }

    @Test
    fun mixedDslImportModelsOnlyOpenBuildScripts() =
        runBlocking {
            projectDir.resolve("settings.gradle").writeText("rootProject.name = 'mixed'\ninclude 'lib'")
            val script = projectDir.resolve("lib/build.gradle.kts")
            script.parentFile.mkdirs()
            script.writeText("plugins { java }\ntasks.register(\"probe\")")
            val other = projectDir.resolve("unused.gradle.kts").apply { writeText("error(\"unused\")") }
            JvmGradleWrapperGenerator().generate(projectDir.path, GradleWrapperSpec("9.7.0")).getOrThrow()
            val importer = GradleProjectImporter { listOf(script.path, other.path) }
            val model = importer.import(projectDir.path).getOrThrow()
            assertEquals("mixed", model.rootName)
            assertTrue(model.tasks.any { it.path == ":lib:probe" && it.description == null })
            assertEquals(setOf(script.path), model.scripts.keys)
            val inputs = model.scripts.getValue(script.path)
            assertTrue(inputs.classpath.isNotEmpty())
            assertContains(inputs.implicitImports, "org.gradle.api.Project")
        }

    private suspend fun awaitDaemonExit(pid: File) {
        val daemon = ProcessHandle.of(pid.readText().trim().toLong()).orElse(null) ?: return
        withTimeout(10_000) {
            while (daemon.isAlive) delay(50)
        }
    }

    @Test
    fun `generates complete wrapper with checksum`() =
        runBlocking {
            val spec =
                GradleWrapperSpec(
                    gradleVersion = "9.7.0",
                    distributionSha256Sum = GRADLE_9_7_CHECKSUM,
                )

            JvmGradleWrapperGenerator().generate(projectDir.absolutePath, spec).getOrThrow()

            assertTrue(File(projectDir, "gradlew").isFile)
            assertTrue(File(projectDir, "gradlew.bat").isFile)
            assertTrue(File(projectDir, "gradle/wrapper/gradle-wrapper.jar").isFile)
            val properties = File(projectDir, "gradle/wrapper/gradle-wrapper.properties").readText()
            assertContains(properties, "gradle-9.7.0-bin.zip")
            assertContains(properties, "distributionSha256Sum=$GRADLE_9_7_CHECKSUM")
        }

    private companion object {
        const val GRADLE_9_7_CHECKSUM = "84fbba45c7f4c64abc77460e1c00f541e9f960e3c7ed2538f1ede19eacd873ae"
    }
}
