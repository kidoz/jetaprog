package su.kidoz.jetaprog.plugins.java

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.editor.quickfix.applyReplacements
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JavaLevelInspectionTest {
    private val level = LanguageLevel("8", false, "Gradle", "lib", "main")

    @Test
    fun ruleHighlightsKeywordAndReportsPreviewOptionOnlyWhenSupported() =
        runTest {
            val build = mockk<BuildModelService>()
            val code = """@A("record") public /* record */ record Point(int x) {}"""
            val context = DefaultLintContext("file:///lib/Point.java", "java", code, LintConfiguration.DEFAULT)
            val rule =
                JavaLevelLintProvider(build).getRules().single {
                    it.descriptor.id ==
                        LintRuleId.of("java", "language-level")
                }
            every { build.languageLevel(any(), "java") } returns level.copy(estimated = true)
            val issue = rule.check(context).single()
            assertEquals(code.lastIndexOf("record"), issue.range.start.column)
            assertEquals("record", context.getText(issue.range))
            assertEquals(LintSeverity.WARNING, issue.severity)
            assertContains(issue.message, "Java 16")
            assertContains(issue.message, "Java 8 from Gradle (estimated)")
            val old = level.copy(version = "15")
            every { build.languageLevel(any(), "java") } returns old
            val preview = rule.check(context).single()
            assertEquals(LintSeverity.ERROR, preview.severity)
            assertContains(preview.message, "Java 15 preview")
            every { build.languageLevel(any(), "java") } returns old.copy(preview = true)
            assertTrue(rule.check(context).isEmpty())
            every { build.languageLevel(any(), "java") } returns level.copy(stale = true)
            assertTrue(rule.check(context).isEmpty())
            every { build.languageLevel(any(), "java") } returns null
            assertTrue(rule.check(context).isEmpty())
        }

    @Test
    fun checksRulesLambdaParametersAndExistingResources() {
        val code =
            """
            class X {
                void run(int n, AutoCloseable in) throws Exception {
                    try (in) {}
                    java.util.function.Function<Integer,Integer> f = (var x) -> x;
                    for (var item : items) {}
                    switch (n) { case 1, 2 -> run(); default -> {} }
                }
            }
            """.trimIndent()
        val findings = unsupportedJavaFeatures(code, level)
        assertEquals(
            listOf(JavaFeature.EXISTING_RESOURCE, JavaFeature.LAMBDA_VAR, JavaFeature.VAR, JavaFeature.SWITCH),
            findings.map { it.feature },
        )
        assertTrue(unsupportedJavaFeatures(code, level.copy(version = "14")).isEmpty())
    }

    @Test
    fun operatorsAreTargetedAndOnlyUnambiguousDiamondsExpand() {
        val code = "class A { Runnable r = () /* -> */ -> {}; Box<String> b = new Box<>(); List<X> l = new Other<>(); }"
        val findings = unsupportedJavaFeatures(code, level.copy(version = "6"))
        assertEquals(
            listOf("->", "<>", "<>"),
            findings.map { code.substring(it.range.startOffset, it.range.endOffset) },
        )
        assertEquals(code.indexOf("-> {}"), findings.first().range.startOffset)
        val fix = requireNotNull(findings[1].fix)
        assertEquals(code.replace("new Box<>", "new Box<String>"), applyReplacements(code, fix.edits))
        assertNull(findings.last().fix)
    }

    @Test
    fun rewritesPrimitiveVarAndEscapesDecodedTextBlock() {
        val block = "\"\"\"\n    a \"b\"\n    c\\\\d\n    \"\"\""
        val code = "class X { void f() { final var count = 42L; var obj = get(); String s = $block; } }"
        val issues = unsupportedJavaFeatures(code, level)
        assertEquals(listOf(JavaFeature.VAR, JavaFeature.VAR, JavaFeature.TEXT_BLOCKS), issues.map { it.feature })
        assertNull(issues[1].fix)
        val updated = applyReplacements(code, issues.flatMap { it.fix?.edits.orEmpty() })
        assertContains(updated, "final long count = 42L")
        assertContains(updated, "var obj = get()")
        assertContains(updated, """String s = "a \"b\"\nc\\d\n";""")
        assertEquals(listOf(JavaFeature.VAR), unsupportedJavaFeatures(updated, level).map { it.feature })
    }
}
