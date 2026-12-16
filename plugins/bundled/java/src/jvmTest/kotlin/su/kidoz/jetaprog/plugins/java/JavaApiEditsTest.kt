package su.kidoz.jetaprog.plugins.java

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.editor.quickfix.applyReplacements
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.PlatformApi
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import javax.tools.ToolProvider
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JavaApiEditsTest {
    private val java8 = LanguageLevel("8", false, "Gradle", ".", "main", platformApi = PlatformApi(8))

    private suspend fun rewrite(
        source: String,
        token: String,
    ): String {
        val offset = source.indexOf(token)
        require(offset >= 0) { "Missing call $token" }
        val issues = inspectJavaApis(source, java8, offset).issues
        val fix = issues.mapNotNull { it.fix }.single()
        return applyReplacements(source, fix.edits)
    }

    @Test
    fun rewritesOnlyTheSelectedCallAndRetainsTypesAndComments() =
        runTest {
            val code =
                """
                import java.util.List;
                class C {
                    Object a = List.<String>of(/* keep */);
                    Object b = java.util.List.of("x", /* second */ "y");
                }
                """.trimIndent()
            val first = rewrite(code, "of(")
            assertContains(first, "java.util.Collections.unmodifiableList(java.util.Arrays.<String>asList(/* keep */))")
            assertContains(first, """java.util.List.of("x", /* second */ "y")""")
            val second = rewrite(first, "of(")
            assertContains(second, """java.util.Arrays.asList("x", /* second */ "y")""")
            assertTrue(inspectJavaApis(second, java8).issues.isEmpty())
        }

    @Test
    fun checksNullableParametersAndKeepsUnrelatedDiagnostics() =
        runTest {
            val code =
                """
                import java.util.List;
                class C {
                    Object list(String x, String y) { return List.of(x, y); }
                    MissingDependency unresolved;
                }
                """.trimIndent()
            val fixed = rewrite(code, "of(")
            assertContains(fixed, "asList(java.util.Objects.requireNonNull(x), java.util.Objects.requireNonNull(y))")
            assertContains(fixed, "MissingDependency unresolved;")
        }

    @Test
    fun skipsArrayVarargsMethodReferencesShadowedNamesAndUnsafeEvaluationOrder() =
        runTest {
            val examples =
                listOf(
                    "class C { String[] x; Object a = java.util.List.of(x); }",
                    "class C { String next(){return null;} Object a = java.util.List.of(next(),next()); }",
                    "class C { java.util.function.Predicate<String> p = String::isBlank; }",
                    "class C { int java; boolean a = \"text\".isBlank(); }",
                    "class List { static int of(){return 1;} int a = List.of(); }",
                    "class C { Object a = java.nio.file.Path.of(\"x\"); }",
                )
            for (code in examples) {
                val offset = maxOf(code.lastIndexOf("isBlank"), code.lastIndexOf("of("))
                assertTrue(inspectJavaApis(code, java8, offset).issues.none { it.fix != null }, code)
            }
        }

    @Test
    fun fixesAreRequestedAtTheCaretAndOnlyForUnsupportedCalls() =
        runTest {
            val code = "class C { Object a = java.util.List.of(); }"
            assertNull(inspectJavaApis(code, java8).issues.single().fix)
            assertNull(inspectJavaApis(code, java8, 0).issues.single().fix)
            val java9 = java8.copy(version = "9", platformApi = PlatformApi(9))
            assertTrue(inspectJavaApis(code, java9, code.indexOf("of(")).issues.isEmpty())
        }

    @Test
    fun rewrittenJava8CodePreservesWhitespaceNullsImmutabilityAndSingleEvaluation() =
        runTest {
            val code =
                """
                public class Sample {
                    public static int calls;
                    static String once(String value) { calls++; return value; }
                    public static boolean blank(String s) { return once(s).isBlank(/* keep */); }
                    public static java.util.List<String> values(String s) {
                        return java.util.List.of(once(s));
                    }
                }
                """.trimIndent()
            val fixed = rewrite(rewrite(code, "isBlank"), "of(")
            assertContains(fixed, "once(s).codePoints(/* keep */).allMatch(java.lang.Character::isWhitespace)")
            assertContains(fixed, "java.util.Objects.requireNonNull(once(s))")
            withCompiledSample(fixed) { sample ->
                val blank = sample.getMethod("blank", String::class.java)
                val values = sample.getMethod("values", String::class.java)
                val inputs = listOf("", " ", "\t\n", "\u2003", "\u0000", "\u00A0", "x")
                val expected = listOf(true, true, true, true, false, false, false)
                assertEquals(expected, inputs.map { blank.invoke(null, it) as Boolean })
                val result = assertIs<MutableList<*>>(values.invoke(null, "value"))
                assertEquals("value", result.single())
                assertFailsWith<UnsupportedOperationException> { result.clear() }
                val error = assertFailsWith<InvocationTargetException> { values.invoke(null, null as Any?) }
                assertIs<NullPointerException>(error.cause)
                assertEquals(inputs.size + 2, sample.getField("calls").getInt(null))
            }
        }

    private fun withCompiledSample(
        fixed: String,
        verify: (Class<*>) -> Unit,
    ) {
        val dir = createTempDirectory("java-api-edit").toFile()
        try {
            val file = dir.resolve("Sample.java").apply { writeText(fixed) }
            val javac = requireNotNull(ToolProvider.getSystemJavaCompiler())
            assertEquals(
                0,
                javac.run(null, null, null, "-proc:none", "-Xlint:-options", "--release", "8", file.path),
            )
            URLClassLoader(arrayOf(dir.toURI().toURL()), null).use { loader ->
                val sample = loader.loadClass("Sample")
                verify(sample)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rewritesEmptyAndTypedFactoriesAndRetainsComments() =
        runTest {
            val cases =
                listOf(
                    "Set.of()" to "emptySet()",
                    "Set.<String>of(/* keep */ \"a\")" to "<String>singleton(/* keep */ \"a\")",
                    "Map.<String, Integer>of()" to "<String, Integer>emptyMap()",
                    "Map.of(\"a\", /* value */ 1)" to "singletonMap(\"a\", /* value */ 1)",
                    "Set.of(\"a\", /* keep */ \"b\")" to "asList(\"a\", /* keep */ \"b\")",
                )
            for ((call, expected) in cases) {
                val fixed = rewrite("import java.util.*; class C { Object result = $call; }", "of(")
                assertContains(fixed, expected)
                assertTrue(inspectJavaApis(fixed, java8).issues.isEmpty())
            }
        }

    @Test
    fun skipsUnprovenUniquenessAndReorderedSideEffects() =
        runTest {
            val calls =
                listOf(
                    "Set.of(1, 0x1)" to "of",
                    "Set.of(a, b)" to "of",
                    "Set.of(array)" to "of",
                    "Map.of(\"x\", 1, \"x\", 2)" to "of",
                    "Map.of(a, 1, b, 2)" to "of",
                    "Map.of(a, next())" to "of",
                    "next().repeat(count())" to "repeat",
                    "next().repeat(n)" to "repeat",
                )
            for ((call, token) in calls) {
                val source =
                    """
                    import java.util.*;
                    class C {
                        String next() { return "x"; }
                        int count() { return 1; }
                        Object result(String a, String b, String[] array, int n) { return $call; }
                    }
                    """.trimIndent()
                val report = inspectJavaApis(source, java8, source.lastIndexOf(token))
                assertNull(report.issues.single().fix, call)
            }
        }

    @Test
    fun collectionsRejectNullAndRemainUnmodifiableAfterRewriting() =
        runTest {
            val code =
                """
                import java.util.*;
                public class Sample {
                    public static Set<String> names() { return Set.of("a", "b"); }
                    public static Set<String> single(String x) { return Set.of(x); }
                    public static Map<String, Integer> scores(Integer n) { return Map.of("a", 1, "b", n); }
                    public static Map<String, String> pair(String k, String v) { return Map.of(k, v); }
                }
                """.trimIndent()
            val calls = listOf("of(\"a\", \"b\")", "of(x)", "of(\"a\", 1", "of(k, v)")
            val fixed = calls.fold(code) { current, token -> rewrite(current, token) }
            withCompiledSample(fixed) { sample ->
                val names = assertIs<MutableSet<*>>(sample.getMethod("names").invoke(null))
                assertEquals(setOf("a", "b"), names.toSet())
                assertFailsWith<UnsupportedOperationException> { names.clear() }
                val scores = sample.getMethod("scores", Int::class.javaObjectType)
                val result = assertIs<MutableMap<*, *>>(scores.invoke(null, 2))
                assertEquals(1, result["a"])
                assertEquals(2, result["b"])
                assertFailsWith<UnsupportedOperationException> { result.clear() }
                val single = sample.getMethod("single", String::class.java)
                val pair = sample.getMethod("pair", String::class.java, String::class.java)

                fun rejectsNull(block: () -> Unit) {
                    assertIs<NullPointerException>(assertFailsWith<InvocationTargetException> { block() }.cause)
                }
                rejectsNull { single.invoke(null, null as Any?) }
                rejectsNull { scores.invoke(null, null as Any?) }
                rejectsNull { pair.invoke(null, null, "value") }
                rejectsNull { pair.invoke(null, "key", null) }
            }
        }

    @Test
    fun repeatAndStreamRewritesPreserveOrderNullsAndSingleEvaluation() =
        runTest {
            val code =
                """
                import java.util.*;
                import java.util.stream.Stream;
                public class Sample {
                    public static int calls;
                    static String text() { calls++; return "ab"; }
                    static Stream<String> items() { calls++; return Stream.of("one", null, "one"); }
                    public static String triple() { return text().repeat(3); }
                    public static String times(String s, int n) { return s.repeat(n); }
                    public static List<String> list() { return items().toList(/* keep */); }
                }
                """.trimIndent()
            val fixed = rewrite(rewrite(rewrite(code, "repeat("), "repeat("), "toList(")
            assertContains(fixed, "/* keep */")
            withCompiledSample(fixed) { sample ->
                assertEquals("ababab", sample.getMethod("triple").invoke(null))
                val times = sample.getMethod("times", String::class.java, Integer.TYPE)
                assertEquals("", times.invoke(null, "abc", 0))
                assertEquals("éé", times.invoke(null, "é", 2))
                assertIs<IllegalArgumentException>(
                    assertFailsWith<InvocationTargetException> {
                        times.invoke(null, "abc", -1)
                    }.cause,
                )
                assertIs<NullPointerException>(
                    assertFailsWith<InvocationTargetException> {
                        times.invoke(null, null, 0)
                    }.cause,
                )
                val list = assertIs<MutableList<*>>(sample.getMethod("list").invoke(null))
                assertEquals(listOf("one", null, "one"), list.toList())
                assertFailsWith<UnsupportedOperationException> { list.clear() }
                assertEquals(2, sample.getField("calls").getInt(null))
            }
        }
}
