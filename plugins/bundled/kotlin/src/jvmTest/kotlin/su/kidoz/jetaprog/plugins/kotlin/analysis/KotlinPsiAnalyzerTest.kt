package su.kidoz.jetaprog.plugins.kotlin.analysis

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KotlinPsiAnalyzerTest {
    private val analyzer = KotlinPsiAnalyzer()

    @AfterTest
    fun tearDown() {
        analyzer.dispose()
    }

    @Test
    fun validSourceHasNoSyntaxErrors() {
        val source =
            """
            package demo

            class Greeter(val name: String) {
                fun greet(): String = "Hello, ${'$'}name"
            }
            """.trimIndent()

        assertEquals(emptyList(), analyzer.syntaxErrors(source))
    }

    @Test
    fun windowsAndMixedLineEndingsKeepSyntaxErrorsOnTheOriginalToken() {
        val lf = "package demo\n\nimport kotlin.String\nimport kotlin.Int\n\n"
        for (prefix in listOf(lf, lf.replace("\n", "\r\n"), lf.replace("\n\n", "\r\n\r"))) {
            assertEquals(emptyList(), analyzer.syntaxErrors(prefix + "val number: Int = 1"))
            val error = analyzer.syntaxErrors(prefix + "badToken\r\n").single()
            assertEquals(prefix.length, error.startOffset)
            assertEquals(prefix.length + "badToken".length, error.endOffset)
        }
        assertEquals(emptyList(), analyzer.syntaxErrors("val n = 1\r\nprintln(n)\r\n", script = true))
    }

    @Test
    fun gradleStatementsAreValidOnlyInScriptMode() {
        val script = "plugins { java }\ndependencies { implementation(libs.example) }"
        assertTrue(analyzer.syntaxErrors(script).isNotEmpty())
        assertTrue(analyzer.syntaxErrors(script, script = true).isEmpty())
        assertTrue(analyzer.syntaxErrors("plugins { id( }", script = true).isNotEmpty())
    }

    @Test
    fun invalidSourceReportsSyntaxError() {
        val source =
            """
            fun broken( {
            """.trimIndent()

        val errors = analyzer.syntaxErrors(source)

        assertTrue(errors.isNotEmpty(), "expected at least one syntax error")
        assertTrue(errors.all { it.endOffset > it.startOffset })
    }

    @Test
    fun declarationsAreExtractedWithKinds() {
        val source =
            """
            package demo

            class Service
            interface Repo
            object Registry
            fun compute(value: Int): Int = value
            val constant = 42
            """.trimIndent()

        val declarations = analyzer.declarations(source)
        val byName = declarations.associate { it.name to it.kind }

        assertEquals(KotlinSymbolKind.CLASS, byName["Service"])
        assertEquals(KotlinSymbolKind.INTERFACE, byName["Repo"])
        assertEquals(KotlinSymbolKind.OBJECT, byName["Registry"])
        assertEquals(KotlinSymbolKind.FUNCTION, byName["compute"])
        assertEquals(KotlinSymbolKind.PROPERTY, byName["constant"])
        assertEquals(KotlinSymbolKind.PARAMETER, byName["value"])

        val byDecl = declarations.associateBy { it.name }
        assertEquals("Int", byDecl["compute"]?.typeName)
        assertEquals("(value: Int)", byDecl["compute"]?.signature)
        assertEquals("Int", byDecl["constant"]?.typeName)
        assertEquals("Int", byDecl["value"]?.typeName)
        assertEquals("Registry", byDecl["Registry"]?.typeName)
    }
}
