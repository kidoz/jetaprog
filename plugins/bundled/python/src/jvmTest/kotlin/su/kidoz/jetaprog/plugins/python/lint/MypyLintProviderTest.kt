package su.kidoz.jetaprog.plugins.python.lint

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MypyOutputParserTest {
    @Test
    fun largeBufferUsesAPrivateShadowFile() =
        runBlocking {
            val source = "x: int = 'a'\n#" + "x".repeat(200 * 1024)
            var shadow: File? = null
            val executor =
                object : ProcessExecutor by JvmProcessExecutor() {
                    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
                        if ("--version" in config.command) return Result.success(ProcessResult(0, "mypy", ""))
                        assertTrue(config.command.none { it.length > 4096 })
                        assertTrue("-I" in config.command)
                        val index = config.command.indexOf("--shadow-file")
                        assertTrue(index >= 0)
                        shadow = File(config.command[index + 2])
                        assertEquals(source, shadow.readText())
                        return Result.success(ProcessResult(1, "sample.py:1:1: error: Incompatible types", ""))
                    }
                }
            val provider = MypyLintProvider({ "python" }, { MypyLintOptions(enabled = true) }, executor = executor)
            val context =
                DefaultLintContext(File("sample.py").toURI().toString(), "python", source, LintConfiguration.DEFAULT)
            assertEquals(
                1,
                provider
                    .getRules()
                    .single()
                    .check(context)
                    .size,
            )
            assertTrue(shadow?.exists() == false)
        }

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
            file.writeText("x = 0")
            val buffer = code + "#" + "x".repeat(200 * 1024)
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
                        DefaultLintContext(file.toURI().toString(), "python", buffer, LintConfiguration.DEFAULT),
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
                            DefaultLintContext(file.toURI().toString(), "python", buffer, LintConfiguration.DEFAULT),
                        ).isEmpty(),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
