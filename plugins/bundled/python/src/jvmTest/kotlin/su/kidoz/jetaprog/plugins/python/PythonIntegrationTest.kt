package su.kidoz.jetaprog.plugins.python

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.engine.LintInput
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.python.lint.RuffExternalRule
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PythonIntegrationTest {
    @Test
    fun projectCompletionRespectsItsTable() {
        assertTrue("requires-python" in pyprojectKeys("[project]\nreq"))
        assertTrue("members" in pyprojectKeys("[tool.uv.workspace]\n"))
        assertTrue("project.scripts" in pyprojectKeys("[proj"))
        assertTrue(pyprojectKeys("[project]\nname = 'req").isEmpty())
    }

    @Test
    fun ruffUsesUnsavedSourceAndNearestConfiguration() =
        runBlocking {
            val ruff = System.getenv("JETAPROG_TEST_RUFF").orEmpty()
            assumeTrue(ruff.isNotBlank(), "Set JETAPROG_TEST_RUFF to a Ruff executable for integration checks.")
            val root = Files.createTempDirectory("ruff fixture").toFile()
            try {
                root.resolve("pyproject.toml").writeText("[tool.ruff.format]\nquote-style = 'single'\n")
                val file = root.resolve("unsaved code.py")
                file.writeText("raise Exception()\n")
                val uri = fileUri(file.path)
                val formatter = PythonFormatter(ruff)
                val options = FormattingOptions(documentUri = uri)
                val result = formatter.formatDocument("print( \"π\" )", options)
                assertEquals("print('π')\n", assertIs<FormattingResult.Success>(result).formattedText)
                assertIs<FormattingResult.Failure>(formatter.formatDocument("if:", options))
                val engine = DefaultLintEngine()
                engine.registerRule(RuffExternalRule(JvmProcessExecutor(), ruff, emptyList()))
                val input = LintInput(uri, "python", "import os\nprint('π')\n")
                val config = LintConfiguration()
                val issue = engine.lint(input, config).results.single { it.data["code"] == "F401" }
                assertEquals("F401", issue.data["code"])
                val fix = assertNotNull(engine.getFix(input, issue, config))
                assertEquals("print('π')\n", engine.applyFix(input.content, fix))
                assertNull(engine.getFix(input.copy(content = "print('π')\n"), issue, config))
                assertEquals("raise Exception()\n", file.readText())
            } finally {
                root.deleteRecursively()
            }
        }
}
