package su.kidoz.jetaprog.app.build.java

import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class JavaAgentContextTest {
    private val main =
        standardScope("lib", "main").copy(
            version = 8,
            origin = "Gradle options.release",
            toolchain = 25,
            api = 8,
            target = 8,
            estimated = false,
        )
    private val test = standardScope("lib", "test").copy(version = 15, origin = "pom.xml", preview = true)
    private val levels = JavaLevels("/repo", listOf(main, test))

    @Test
    fun projectSeparatesBuildAndEditorAndListsFeaturesOncePerRelease() {
        val text = requireNotNull(levels.agentContext(emptyList(), mapOf("lib" to JavaLevelOverride(21))))
        assertContains(text, "lib / main — Java 8, preview off (Gradle options.release)")
        assertContains(text, "platform API 8, bytecode 8, JDK toolchain 25")
        assertContains(text, "lib / test — Java 15, preview on (pom.xml, estimated)")
        assertContains(text, "API portability baseline 15 inferred from source")
        assertContains(text, "Module override (editor only): Java 21")
        assertContains(text, "Java 8 features: Diamond operator")
        assertContains(text, "Lambdas and method references")
        assertContains(text, "Java 15 preview features")
        assertContains(text, "Records")
        assertFalse("Java 21 features" in text)
    }

    @Test
    fun fileAndSelectionUseOnlyTheirOwnScopeAndNeverLeakAbsolutePaths() {
        val path = "/repo/lib/src/main/App.java"
        val text = requireNotNull(levels.agentContext(listOf(path, path, "/repo/Other.kt"), emptyMap()))
        assertEquals(1, text.lines().count { "App.java" in it })
        assertFalse("/repo" in text)
        assertFalse("Records" in text)
        assertFalse("Java modules" in text)
        assertNull(levels.agentContext(listOf("/outside/App.java"), emptyMap()))
        assertNull(levels.agentContext(listOf("/repo/Main.kt"), emptyMap()))
        assertNull(JavaLevels("/repo").agentContext(emptyList(), emptyMap()))
    }

    @Test
    fun projectSummaryIsBoundedAndExactFileQueryStillWorks() {
        val scopes = (1..30).map { standardScope("lib$it", "main").copy(version = it + 5) }
        val project = JavaLevels("/repo", scopes)
        val text = requireNotNull(project.agentContext(emptyList(), emptyMap()))
        assertContains(text, "Additional scopes omitted")
        assertFalse("lib30" in text)
        val exact = requireNotNull(project.agentContext(listOf("/repo/lib30/src/main/App.java"), emptyMap()))
        assertContains(exact, "lib30 / main")
    }

    @Test
    fun staleLevelsAndLargeProjectsDoNotAdvertiseUnsupportedFeatures() {
        val scopes = (1..30).map { main.copy(module = "lib$it", stale = true) }
        val text = requireNotNull(JavaLevels("/repo", scopes).agentContext(emptyList(), emptyMap()))
        assertContains(text, "stale")
        assertContains(text, "30 modules / main")
        assertFalse("lib30" in text)
        assertFalse("features:" in text)
    }
}
