package su.kidoz.jetaprog.plugins.python.lint

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MypyOutputParserTest {
    @Test
    fun parsesErrorsWarningsCodesAndIgnoresNotes() {
        val out =
            """
            /proj/<string>:4:10: error: Incompatible types in assignment (expression has type "int", variable has type "str")  [assignment]
            /proj/<string>:5:1: note: Revealed type is "builtins.int"
            C:\work\app.py:7:3: warning: Unused type ignore comment  [unused-ignore]
            """.trimIndent()
        val parsed = MypyOutputParser.parse(out)
        assertEquals(2, parsed.size)
        assertEquals(4, parsed[0].line)
        assertEquals(10, parsed[0].column)
        assertEquals("assignment", parsed[0].code)
        assertEquals("warning", parsed[1].severity)
        assertEquals("unused-ignore", parsed[1].code)
    }
}

class MypyLintProviderLiveTest {
    @Test
    fun realMypyFindsTypeErrorsWhenEnabledAndStaysSilentWhenDisabled() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val dir = Files.createTempDirectory("jp-mypy-lint").toRealPath().toFile()
        try {
            val file = File(dir, "sample.py")
            val code = "def add(a: int) -> int:\n    return a\n\nx: str = add(1)\n"
            file.writeText(code)
            val provider =
                MypyLintProvider(
                    pythonForDocument = { python },
                    optionsFor = { MypyLintOptions(enabled = true) },
                    projectRootFor = { dir.path },
                )
            val rule = provider.getRules().single()
            runBlocking {
                val results =
                    rule.check(
                        DefaultLintContext(file.toURI().toString(), "python", code, LintConfiguration.DEFAULT),
                    )
                assertTrue(
                    results.any { "Incompatible types" in it.message },
                    "Expected mypy assignment error, got $results",
                )
                val lineNumber =
                    results
                        .first()
                        .range.start.line
                assertEquals(3, lineNumber)

                val disabled =
                    MypyLintProvider(
                        pythonForDocument = { python },
                        optionsFor = { MypyLintOptions(enabled = false) },
                        projectRootFor = { dir.path },
                    ).getRules().single()
                assertTrue(
                    disabled
                        .check(
                            DefaultLintContext(file.toURI().toString(), "python", code, LintConfiguration.DEFAULT),
                        ).isEmpty(),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
