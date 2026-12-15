package su.kidoz.jetaprog.plugins.java

import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JavaLevelTest {
    @Test
    fun previewFeaturesBelongToSpecificReleases() {
        assertFalse(JavaFeature.DIAMOND.available(6, false))
        assertTrue(JavaFeature.DIAMOND.available(7, false))
        assertFalse(JavaFeature.ANONYMOUS_DIAMOND.available(8, false))
        assertFalse(JavaFeature.RECORDS.available(13, true))
        assertTrue(JavaFeature.RECORDS.available(14, true))
        assertFalse(JavaFeature.RECORDS.available(15, false))
        assertTrue(JavaFeature.RECORDS.available(16, false))
    }

    @Test
    fun parserIgnoresCommentsAndStringsAndRespectsAnonymousDiamond() {
        val level = LanguageLevel("7", false, "Gradle", ".", "main")
        val code =
            """
            class A {
                // () -> {}
                String text = "record R() {}";
                Runnable task = () -> {};
                Object list = new java.util.ArrayList<>();
                Object anonymous = new java.util.ArrayList<>() {};
            }
            """.trimIndent()
        val findings = unsupportedJavaFeatures(code, level)
        assertEquals(listOf(JavaFeature.LAMBDAS, JavaFeature.ANONYMOUS_DIAMOND), findings.map { it.feature })
        assertTrue(unsupportedJavaFeatures(code, level.copy(version = "9")).isEmpty())
        assertEquals(JavaFeature.MODULES, unsupportedJavaFeatures("module demo {}", level, true).single().feature)
        assertEquals(JavaFeature.RECORDS, unsupportedJavaFeatures("record R() {}", level).single().feature)
    }

    @Test
    fun templatesFollowSourceAndDescriptor() {
        val level = LanguageLevel("8", false, "Gradle", ".", "main")
        assertEquals("lambda", javaTemplates(level, "lam", false).single().label)
        assertTrue(javaTemplates(level.copy(version = "7"), "lam", false).isEmpty())
        assertTrue(javaTemplates(level, "mod", true).isEmpty())
        assertTrue(javaTemplates(level.copy(version = "9"), "mod", false).isEmpty())
        assertEquals("module", javaTemplates(level.copy(version = "9"), "mod", true).single().label)
        assertTrue(javaTemplates(level.copy(stale = true), "lam", false).isEmpty())
    }
}
