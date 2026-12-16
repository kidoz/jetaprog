package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.build.WorkspaceBuildModelService
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.gradle.importer.GradleJavaCompilation
import su.kidoz.jetaprog.build.gradle.importer.GradleModuleModel
import su.kidoz.jetaprog.plugins.api.services.PlatformApi
import su.kidoz.jetaprog.project.config.ModuleConfig
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JavaLevelsTest {
    @Test
    fun editorOverridesDoNotChangeOrInventPlatformApis() {
        val scope = standardScope(".", "main").copy(version = 8, api = 8, toolchain = 25, estimated = false)
        val overrides = mapOf(PROJECT_LEVEL to JavaLevelOverride(21, preview = true))
        assertEquals(PlatformApi(8), scope.effective(overrides)?.platformApi)
        assertNull(scope.copy(stale = true).effective(overrides)?.platformApi)
        assertNull(standardScope(".", "main").effective(overrides)?.platformApi)
        val sourceOnly = scope.copy(api = null, target = 7)
        assertEquals(PlatformApi(8, inferredFromSource = true), sourceOnly.effective(overrides)?.platformApi)
    }

    @Test
    fun projectAndModuleOverridesAreScopedToTheFile() {
        val root = standardScope(".", "main").copy(version = 21)
        val nested = standardScope("lib", "main").copy(version = 8)
        val levels = JavaLevels("/repo", listOf(root, nested))
        val overrides = mapOf(PROJECT_LEVEL to JavaLevelOverride(17), "lib" to JavaLevelOverride(15, true))
        val service = WorkspaceBuildModelService("/repo", { levels.forFile(it)?.effective(overrides) }) { null }
        val lib = service.languageLevel("/repo/lib/src/main/A.java", "java")
        assertEquals("15", lib?.version)
        assertEquals(true, lib?.preview)
        assertEquals("17", service.languageLevel("/repo/library/A.java", "java")?.version)
        assertNull(service.languageLevel("/repo/lib/A.kt", "kotlin"))
        assertNull(service.languageLevel("/repo-other/A.java", "java"))
        assertEquals("8", nested.effective(emptyMap())?.version)
    }

    @Test
    fun unmanagedModulesKeepTheirOwnOverrides() =
        fixture { dir ->
            val index =
                JavaLevelIndex(dir.path) {
                    listOf(ModuleConfig("api", "api", language = "java", testRoots = listOf("spec")))
                }
            index.refresh()
            val file = dir.resolve("api/spec/Test.java")
            val scope = requireNotNull(index.levels.value.forFile(file.path))
            assertEquals("test", scope.name)
            assertNull(scope.effective(emptyMap()))
            assertEquals("17", scope.effective(mapOf("api" to JavaLevelOverride(17)))?.version)
        }

    @Test
    fun sharedRootsStayAmbiguousAndMoreSpecificRootsWin() {
        val main = standardScope(".", "main").copy(roots = listOf("java"), version = 8)
        val test = main.copy(name = "test", version = 17)
        val custom = main.copy(name = "integration", roots = listOf("java/nested"), version = 21)
        val levels = JavaLevels("/repo", listOf(main, test, custom))
        assertNull(levels.forFile("/repo/java/Shared.java")?.version)
        assertEquals(21, levels.forFile("/repo/java/nested/Custom.java")?.version)
    }

    @Test
    fun readsOnlyExplicitGradleLanguageSettings() {
        val source =
            """
            // options.release.set(11)
            java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))
            tasks.named<JavaCompile>("compileJava") { options.release.set(8) }
            compileTestJava.options.release.set(17)
            compileTestJava.options.compilerArgs.add("--enable-preview")
            """.trimIndent()
        val dynamic = "JavaLanguageVersion.of(25)\noptions.release.set(versions.java)"
        assertNull(gradleHints(".", dynamic).first().version)
        val hints = gradleHints(".", source)
        assertEquals(listOf(8, 17), hints.map { it.version })
        assertFalse(hints.first().preview)
        assertTrue(hints.last().preview)
        assertEquals(8, gradleHints(".", "sourceCompatibility = JavaVersion.VERSION_1_8").first().version)
        assertEquals(21, gradleHints(".", "languageVersion.set(JavaLanguageVersion.of(21))").first().version)
        assertNull(gradleHints(".", "targetCompatibility = 17\nimplementation('version:java:21')").first().version)
    }

    @Test
    fun trustedTaskSettingsSupersedeHintsAndSurviveFailedSync() =
        fixture { dir ->
            dir.resolve("build.gradle").writeText("sourceCompatibility = 11")
            val index = JavaLevelIndex(dir.path)
            index.refresh()

            fun scope(path: String) = requireNotNull(index.levels.value.forFile(dir.resolve(path).path))
            assertEquals(11, scope("src/main/java/A.java").version)
            val sets =
                listOf(
                    GradleJavaCompilation(":", "main", listOf(dir.resolve("src/main/java").path), "8", "25"),
                    GradleJavaCompilation(":", "test", listOf(dir.resolve("spec").path), "17", preview = true),
                )
            val module = GradleModuleModel(".", "app", javaCompilations = sets)
            val model = GradleImportModel("app", listOf(module), languageLevel = "JDK_25")
            index.imported(Result.success(model))
            assertEquals(8, scope("src/main/java/A.java").version)
            assertEquals(PlatformApi(8), scope("src/main/java/A.java").effective(emptyMap())?.platformApi)
            assertEquals(17, scope("spec/Test.java").version)
            assertTrue(scope("spec/Test.java").preview)
            assertFalse(scope("spec/Test.java").estimated)
            index.gradleChanged()
            assertTrue(scope("spec/Test.java").stale)
            index.imported(Result.success(model))
            index.imported(Result.failure(IllegalStateException("sync failed")))
            assertTrue(scope("spec/Test.java").stale)
            index.imported(Result.success(model))
            assertFalse(scope("spec/Test.java").stale)
        }

    @Test
    fun mavenResolvesParentPropertyAndTestExecutionWithoutRunningMaven() =
        fixture { dir ->
            dir.resolve("pom.xml").writeText(
                """
                <project><properties>
                  <base>8</base><maven.compiler.release>${'$'}{base}</maven.compiler.release>
                  <maven.compiler.testRelease>17</maven.compiler.testRelease>
                </properties></project>
                """.trimIndent(),
            )
            val child = dir.resolve("child").apply { mkdir() }
            child.resolve("pom.xml").writeText(
                """
                <project><parent><artifactId>parent</artifactId></parent>
                  <build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId>
                    <executions><execution><id>default-testCompile</id>
                      <configuration><enablePreview>true</enablePreview></configuration>
                    </execution></executions>
                  </plugin></plugins></build>
                </project>
                """.trimIndent(),
            )
            val scopes = readJavaBuildFiles(dir).filter { it.module == "child" }
            assertEquals(listOf(8, 17), scopes.map { it.version })
            assertEquals(listOf(8, 17), scopes.map { it.effective(emptyMap())?.platformApi?.release })
            assertEquals(listOf(false, true), scopes.map { it.preview })
            assertTrue(scopes.all { it.estimated })
        }

    @Test
    fun rejectsDoctypesAndIgnoresUnrelatedDependencyVersions() =
        fixture { dir ->
            val file = dir.resolve("pom.xml")
            file.writeText(
                """
                <!DOCTYPE project [<!ENTITY x "17">]>
                <project><properties><maven.compiler.release>&x;</maven.compiler.release></properties></project>
                """.trimIndent(),
            )
            assertNull(readJavaBuildFiles(dir).first().version)
            file.writeText(
                "<project><dependencies><dependency><version>21</version></dependency></dependencies></project>",
            )
            assertNull(readJavaBuildFiles(dir).first().version)
        }

    private fun fixture(block: suspend (File) -> Unit) {
        val directory = createTempDirectory("java-levels").toFile().canonicalFile
        try {
            runBlocking { block(directory) }
        } finally {
            directory.deleteRecursively()
        }
    }
}
