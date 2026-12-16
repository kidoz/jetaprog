package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertNull

class JavaAgentValidationTest {
    private val level = LanguageLevel("8", false, "Gradle", ".", "main")

    @Test
    fun fullFileFindingsAreBoundedLocatedAndDoNotIncludeSource() =
        runTest {
            val source = "// record Ignore() {}\r\n" + (1..7).joinToString("\r\n") { "  record PrivateName$it() {}" }
            val result = validateAgentJava("Test.java", source, level.copy(estimated = true))
            val warning = requireNotNull(result.warning)
            assertContains(warning, "Java 8 (estimated) · main · full file")
            assertContains(warning, "2:3  Records · Java 16+")
            assertContains(warning, "2 more findings")
            assertFalse("PrivateName" in warning)
        }

    @Test
    fun respectsReleaseSpecificPreviewsAndModuleDescriptors() =
        runTest {
            val source = "record R() {}"
            val java15 = level.copy(version = "15")
            assertContains(validateAgentJava("R.java", source, java15).summary, "or Java 15 preview")
            assertNull(validateAgentJava("R.java", source, java15.copy(preview = true)).warning)
            assertContains(
                validateAgentJava("module-info.java", "module example {}", level).summary,
                "Java modules · Java 9+",
            )
            assertNull(validateAgentJava("R.java", "class R { String s = \"record A() {}\"; }", level).warning)
        }

    @Test
    fun skippedChecksNeverClaimCompatibility() =
        runTest {
            val source = "record R() {}"
            for (target in listOf(null, level.copy(version = "?"), level.copy(stale = true))) {
                val result = validateAgentJava("R.java", source, target)
                assertContains(result.summary, "unchecked")
                assertNull(result.warning)
            }
            val large = validateAgentJava("R.java", " ".repeat(MAX_JAVA_REVIEW_CHARS + 1), level)
            assertContains(large.summary, "File too large")
            assertNull(large.warning)
        }
}
