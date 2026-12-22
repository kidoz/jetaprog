package su.kidoz.jetaprog.build.maven

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MavenTest {
    @Test
    fun reactor() {
        val root = Files.createTempDirectory("maven test").toFile()
        try {
            root.resolve("pom.xml").writeText(
                "<project><artifactId>base</artifactId><subprojects><subproject>app</subproject></subprojects></project>",
            )
            val module = root.resolve("app").apply { mkdir() }
            module.resolve("pom.xml").writeText(
                """
                <project><artifactId>child</artifactId>
                 <dependencyManagement><dependencies><dependency><groupId>org.springframework.boot</groupId>
                 <artifactId>spring-boot</artifactId></dependency></dependencies></dependencyManagement>
                 <dependencies><dependency><groupId>io.micronaut</groupId><artifactId>micronaut-context</artifactId>
                 <scope>test</scope></dependency></dependencies></project>
                """.trimIndent(),
            )
            val child = requireNotNull(readMavenProject(root).owner(module.resolve("src/main/java/App.java")))
            assertEquals("child", child.artifact)
            assertFalse(child.runtime("org.springframework.boot", "spring-boot"))
            assertFalse(child.runtime("io.micronaut", "micronaut-context"))
            assertEquals(1, child.managed.size)
            root.resolve("mvnw").createNewFile()
            root.resolve("mvnw.cmd").createNewFile()
            assertTrue(mavenLauncher(root, os = "Windows").endsWith("mvnw.cmd"))
            assertTrue(mavenLauncher(root, os = "Darwin").endsWith("mvnw"))
            assertEquals("custom", mavenLauncher(root, "custom"))
            val relative = MavenOptions(executable = "bin/custom")
            assertEquals(root.resolve("bin/custom").path, relative.launcher(root))
            root.resolve("pom.xml").writeText("<!DOCTYPE project><project/>")
            assertFails { readMavenProject(root) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun changesOnlyDirectDependencies() {
        val root = Files.createTempDirectory("pom-edit").toFile()
        try {
            val file = root.resolve("pom.xml")
            val managed = "<dependency><groupId>a</groupId><artifactId>b</artifactId><version>1</version></dependency>"
            file.writeText(
                "<project><artifactId>p</artifactId><!-- note --><dependencyManagement><dependencies>" +
                    managed + "</dependencies></dependencyManagement></project>",
            )
            val module = readMavenModule(root)
            module.previewDependency("a:b:9").apply()
            assertFalse(file.readText().contains("<version>9"))
            assertTrue(file.readText().contains(managed))
            module.previewDependency("c:d:1").apply()
            module.previewDependency("c:d:2").apply()
            assertTrue(file.readText().contains("<version>2"))
            module.previewDependency("c:d", remove = true).apply()
            assertTrue(file.readText().contains("<!-- note -->"))
            assertEquals("a:b", readMavenModule(root).declared.single().id)
            val stale = module.previewDependency("x:y:1")
            file.appendText("\n")
            assertFails { stale.apply() }
            assertFails { module.previewDependency("a:b:<bad>") }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nestedTree() {
        val tree =
            dependencyTree(
                """{"children":[{"groupId":"a","artifactId":"b","children":[{"artifactId":"c","optional":"true"}]}]}""",
            )
        assertEquals(listOf("b", "c"), tree.single().flatten().map { it.artifact })
        assertTrue(
            tree
                .single()
                .children
                .single()
                .optional,
        )
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_MAVEN_FIXTURE", matches = ".+")
    fun offlineReactor() {
        val path = System.getenv("JETAPROG_MAVEN_FIXTURE") ?: return
        val root = File(path)
        val options = MavenOptions(offline = true, settings = root.resolve("settings.xml").path)
        val cli = MavenCli(JvmProcessExecutor(), root, options, ::println)
        val project = runBlocking { cli.sync() }
        assertTrue(project.problems.isEmpty(), project.problems.toString())
        val boot = project.modules.single { it.artifact == "boot" }
        assertTrue(boot.runtime("org.springframework.boot", "spring-boot"))
        assertTrue(boot.classpaths.getValue("runtime").none { "junit" in it })
        assertTrue(boot.classpaths.getValue("test").any { "junit" in it })
        assertTrue(project.modules.single { it.artifact == "micro" }.runtime("io.micronaut", "micronaut-context"))
        assertEquals(0, runBlocking { cli.run(listOf("package"), boot.directory) })
    }
}
