package su.kidoz.jetaprog.plugins.kotlin.analysis

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KotlinSemanticAnalyzerTest {
    // Seed the analyzer with the kotlin-stdlib jar from the test classpath so that
    // basic types and members resolve — exercising the classpath-aware path.
    private val stdlibPath: String =
        File(
            Unit::class.java.protectionDomain.codeSource.location
                .toURI(),
        ).absolutePath

    private val analyzer = KotlinSemanticAnalyzer(classpathProvider = { listOf(stdlibPath) })

    @Test
    fun compilerHierarchyDistinguishesOverloadsAndSubstitution() {
        val text =
            """
            interface Source<T> { fun load(value: T): T }
            class Store : Source<String> {
                override fun load(value: String) = value
                fun load(value: Int) = value
            }
            """.trimIndent()
        val base = text.indexOf("load")
        val child = text.indexOf("load", base + 1)
        assertEquals(child, assertNotNull(analyzer.hierarchy(text, base)).children.single().startOffset)
        assertEquals(base, assertNotNull(analyzer.hierarchy(text, child)).parents.single().startOffset)
        assertTrue(assertNotNull(analyzer.hierarchy(text, text.lastIndexOf("load"))).parents.isEmpty())
        val types = assertNotNull(analyzer.hierarchy(text, text.indexOf("Source")))
        assertEquals(text.indexOf("Store"), types.children.single().startOffset)
    }

    @AfterTest
    fun tearDown() {
        analyzer.dispose()
    }

    @Test
    fun resolvableCodeHasNoErrors() {
        val source =
            """
            package demo

            fun add(a: Int, b: Int): Int = a + b

            fun main() {
                val total = add(2, 3)
                println(total)
            }
            """.trimIndent()

        val errors = analyzer.diagnostics(source).filter { it.severity == KotlinDiagnosticSeverity.ERROR }

        assertTrue(errors.isEmpty(), "expected no errors but got: $errors")
    }

    @Test
    fun semanticDiagnosticsUseOriginalOffsetsEvenWhenNormalizedSourceIsReused() {
        val lf = "package demo\n\nfun test() {\n    println(missing)\n}\n"
        for (source in listOf(lf, lf.replace("\n", "\r\n"), lf.replace("\n\n", "\r\n\n"))) {
            val error = analyzer.diagnostics(source).single { it.severity == KotlinDiagnosticSeverity.ERROR }
            assertEquals("UNRESOLVED_REFERENCE", error.factoryName)
            assertEquals("missing", source.substring(error.startOffset, error.endOffset))
        }
    }

    @Test
    fun unresolvedReferenceIsReported() {
        val source =
            """
            fun broken() {
                println(doesNotExist)
            }
            """.trimIndent()

        val errors = analyzer.diagnostics(source).filter { it.severity == KotlinDiagnosticSeverity.ERROR }

        assertTrue(errors.isNotEmpty(), "expected an unresolved-reference error")
        assertTrue(errors.all { it.endOffset > it.startOffset })
    }

    @Test
    fun reusedEnvironmentProducesIndependentResults() {
        // Analyses share one reused compiler environment; each must reflect only
        // its own content with no state leaking between calls.
        val cleanFirst =
            analyzer
                .diagnostics(
                    "fun f(): Int = 1",
                ).filter { it.severity == KotlinDiagnosticSeverity.ERROR }
        val broken = analyzer.diagnostics("fun g() { nope() }").filter { it.severity == KotlinDiagnosticSeverity.ERROR }
        val cleanAgain =
            analyzer
                .diagnostics(
                    "fun h(): Int = 2",
                ).filter { it.severity == KotlinDiagnosticSeverity.ERROR }

        assertTrue(cleanFirst.isEmpty(), "first clean analysis should have no errors: $cleanFirst")
        assertTrue(broken.isNotEmpty(), "broken analysis should report an error")
        assertTrue(cleanAgain.isEmpty(), "later clean analysis should have no errors: $cleanAgain")
    }

    @Test
    fun multilineDefinitionsAndCompletionsUseEditorOffsets() {
        val lf = "package demo\nclass Box\n{\n    fun ping() = 1\n}\nfun f(b: Box) =\n    b.ping()"
        for (separator in listOf("\n", "\r\n", "\r")) {
            val text = lf.replace("\n", separator)
            val definition = assertNotNull(analyzer.definition(text, text.lastIndexOf("ping")))
            assertEquals(text.indexOf("ping"), definition.startOffset)
            assertEquals("ping", text.substring(definition.startOffset, definition.endOffset))
            val call = "\uFEFFpackage demo\nfun f(x: String) = x\n    .lowercase()".replace("\n", separator)
            assertTrue(analyzer.memberCompletions(call, call.length).any { it.name == "length" })
        }
    }

    @Test
    fun hierarchyRestoresOffsetsAfterBomAndMixedLineEndings() {
        val text = "\uFEFFpackage demo\r\ninterface Parent\nclass Child\r\n    : Parent"
        val hierarchy = assertNotNull(analyzer.hierarchy(text, text.indexOf("Child")))
        assertEquals(text.indexOf("Child"), hierarchy.root.startOffset)
        assertEquals(text.indexOf("Parent"), hierarchy.parents.single().startOffset)
    }

    @Test
    fun goToDefinitionResolvesSameFileDeclaration() {
        val source =
            """
            fun helper(): Int = 1
            fun caller(): Int = helper()
            """.trimIndent()
        val callOffset = source.lastIndexOf("helper") + 1

        val location = analyzer.definition(source, callOffset)

        assertNotNull(location, "expected the call to resolve to a declaration")
        assertEquals(source.indexOf("helper"), location.startOffset)
    }

    @Test
    fun memberCompletionResolvesClasspathTypeMembers() {
        val source = "val length = \"hello\".length"
        val offset = source.length // cursor at the end of `.length`

        val members = analyzer.memberCompletions(source, offset)
        val byName = members.associateBy { it.name }

        assertTrue("length" in byName, "expected String members from the classpath, got ${byName.keys}")
        assertEquals("Int", byName["length"]?.typeName)
    }

    @Test
    fun kotlin25FeaturesUseCompilerDiagnostics() {
        val source =
            """
            class Point(val line: Int, val column: Int)
            const val LABEL = " File ".trim()
            fun read(point: Point): Int {
                (val column, val line) = point
                return line + column
            }
            """.trimIndent()
        assertEquals(emptyList(), analyzer.diagnostics(source))
        val definition = assertNotNull(analyzer.definition(source, source.lastIndexOf("column")))
        assertEquals(source.indexOf("column, val line"), definition.startOffset)
        val invalid = source.replace("val column, val line", "val missing, val line")
        assertTrue(analyzer.diagnostics(invalid).any { it.severity == KotlinDiagnosticSeverity.ERROR })
    }

    @Test
    fun warnsAtIgnoredResultAndAcceptsConsumedResult() {
        val source =
            """
            @MustUseReturnValues
            class Position {
                fun offset(): Position = Position()
            }
            fun move(p: Position) { p.offset() }
            """.trimIndent()
        val warning = analyzer.diagnostics(source).single()
        assertEquals(KotlinDiagnosticSeverity.WARNING, warning.severity)
        assertTrue(warning.startOffset in source.lastIndexOf("p.offset")..source.lastIndexOf("offset"))
        assertEquals(emptyList(), analyzer.diagnostics(source.replace("{ p.offset() }", "= p.offset()")))
    }

    @Test
    fun completionUsesTheReceiverTypeAfterIdleRelease() {
        val text = "val pick = listOf(42).get(0)"
        val offset = text.indexOf("get")
        repeat(2) {
            val members = analyzer.memberCompletions(text, offset)
            assertEquals("Int", members.first { it.name == "get" }.typeName)
            analyzer.clearCaches()
        }
    }
}
