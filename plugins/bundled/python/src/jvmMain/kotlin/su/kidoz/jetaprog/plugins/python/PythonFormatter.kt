package su.kidoz.jetaprog.plugins.python

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.support.formatters.CodeFormatter
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import java.io.File

/** Runs Ruff against the current buffer using the document's own configuration. */
public class PythonFormatter(
    private val ruffPath: String = "ruff",
    private val useRuff: Boolean = true,
    private val executor: ProcessExecutor = JvmProcessExecutor(),
    private val ruffForDocument: (String) -> String? = { null },
) : CodeFormatter {
    override val languageId: LanguageId = LanguageId.PYTHON

    override fun format(
        content: String,
        options: FormattingOptions,
    ): FormattingResult = runBlocking { formatDocument(content, options) }

    override suspend fun formatDocument(
        content: String,
        options: FormattingOptions,
    ): FormattingResult {
        if (!useRuff) return FormattingResult.Failure("Ruff formatting is disabled.")
        val path = options.documentUri?.filePath() ?: "untitled.py"
        val config =
            ProcessConfig(
                command = listOf(ruffForDocument(path) ?: ruffPath, "format", "--stdin-filename", path, "-"),
                workingDirectory = File(path).parentFile?.takeIf { it.isDirectory }?.path,
                timeoutMillis = 10000,
                standardInput = content,
            )
        val result =
            executor.executeRaw(config).getOrElse {
                return FormattingResult.Failure("Unable to run Ruff. ${it.message}")
            }
        if (!result.isSuccess || (content.isNotBlank() && result.stdout.isBlank())) {
            return FormattingResult.Failure(result.stderr.ifBlank { "Ruff could not format this document." })
        }
        val formatted = result.stdout
        if (formatted == content) return FormattingResult.Success(content, emptyList())
        val lines = content.lines()
        val end = TextPosition(lines.lastIndex, lines.last().length)
        val edit = TextEdit(TextRange(TextPosition.Zero, end), formatted)
        return FormattingResult.Success(formatted, listOf(edit))
    }

    override fun formatRange(
        content: String,
        range: TextRange,
        options: FormattingOptions,
    ): FormattingResult = FormattingResult.Failure("Use Format Document for Python.")
}
