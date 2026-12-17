package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class JavaAgentValidationTest {
    private val level = LanguageLevel("8", false, "Gradle", ".", "main")

    @Test
    fun mergesApiAndSyntaxFindingsInSourceOrderWithoutEchoingTheBuffer() =
        runTest {
            val source = "class C {\n Object x = java.util.List.of(1234);\n record R() {}\n}"
            val scope = standardScope(".", "main").copy(version = 8, api = 8, estimated = false)
            val result = validateAgentJava("C.java", source, scope.effective(emptyMap()))
            val warning = requireNotNull(result.warning)
            assertContains(warning, "2:28  java.util.List.of unavailable in the Java 8 API")
            assertContains(warning, "3:2  Records · Java 16+")
            assertFalse("1234" in warning)
            val api = result.diagnostics.first().finding
            assertEquals(
                "java.util.List.of(1234)",
                source.substring(api.highlightRange.startOffset, api.highlightRange.endOffset),
            )
            assertEquals("of", source.substring(api.range.startOffset, api.range.endOffset))
            assertEquals("java.util.List.of unavailable in the Java 8 API", api.editorHint)
            val sourceOnly = scope.copy(api = null).effective(emptyMap())
            assertContains(validateAgentJava("C.java", source, sourceOnly).summary, "portability inferred from source")
            assertContains(validateAgentJava("C.java", source, level).summary, "Platform APIs unchecked")
        }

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
    fun fullExpressionHighlightsKeepQuickFixOffsetsAndPreviewAlternatives() =
        runTest {
            val source = "class C { Runnable r = () -> { work(); }; Object a = new Box<>(); }"
            val result = validateAgentJava("C.java", source, level.copy(version = "6"))
            val lambda = result.diagnostics.first().finding
            assertEquals("->", source.substring(lambda.range.startOffset, lambda.range.endOffset))
            assertEquals(
                "() -> { work(); }",
                source.substring(lambda.highlightRange.startOffset, lambda.highlightRange.endOffset),
            )
            assertContains(lambda.editorHint, "Requires Java 8+")
            val diamond =
                result.diagnostics
                    .last()
                    .finding.highlightRange
            assertEquals("<>", source.substring(diamond.startOffset, diamond.endOffset))
            val preview = validateAgentJava("R.java", "record R() {}", level.copy(version = "15", estimated = true))
            val hint =
                preview.diagnostics
                    .single()
                    .finding.editorHint
            assertContains(hint, "Requires Java 16+ or Java 15 preview")
            assertContains(hint, "Build level Java 15 (estimated)")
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
