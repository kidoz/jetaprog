package su.kidoz.jetaprog.plugins.kotlin.lint

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinPsiAnalyzer
import kotlin.test.Test
import kotlin.test.assertEquals

class KotlinSyntaxLintTest {
    @Test
    fun removingTheFirstImportRetainsTheBom() {
        val source = "\uFEFFimport a.A\r\nval n = 1"
        val unused = KotlinUnusedImports.find(source).single()
        assertEquals("\uFEFFval n = 1", source.removeRange(unused.startOffset, unused.endOffset))
    }

    @Test
    fun mixedLineEndingsPreserveImportAndErrorRanges() =
        runBlocking {
            val prefix = "package demo\r\n\nimport kotlin.Int\r\n"
            val unused = "import kotlin.String\r\n"
            val suffix = "\nval number: Int = 1\r\nbadToken"
            val source = prefix + unused + suffix
            val context = DefaultLintContext("demo.kt", "kotlin", source, LintConfiguration())
            val analyzer = KotlinPsiAnalyzer()
            try {
                val error = KotlinSyntaxRule(analyzer).check(context).single()
                assertEquals(TextRange(TextPosition(6, 0), TextPosition(6, 8)), error.range)
                assertEquals("badToken", context.getText(error.range))
                val warning = KotlinUnusedImportRule().check(context).single()
                assertEquals(unused, context.getText(warning.range))
                val edit = KotlinUnusedImports.find(source).single()
                assertEquals(prefix + suffix, source.removeRange(edit.startOffset, edit.endOffset))
            } finally {
                analyzer.dispose()
            }
        }
}
