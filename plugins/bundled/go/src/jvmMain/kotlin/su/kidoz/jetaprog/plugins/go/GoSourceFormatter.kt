package su.kidoz.jetaprog.plugins.go

import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.support.formatters.CodeFormatter
import su.kidoz.jetaprog.plugins.support.formatters.ExternalStdioFormatter
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import java.io.File

/**
 * Formats Go source with goimports when that command is installed, and with gofmt otherwise.
 */
internal class GoSourceFormatter(
    private val workspace: String,
    private val importsCommand: String,
    private val formatterCommand: String,
) : CodeFormatter {
    override val languageId: LanguageId = LanguageId.GO

    override fun format(
        content: String,
        options: FormattingOptions,
    ): FormattingResult {
        val path = options.documentUri?.filePath()?.takeIf { File(it).isAbsolute } ?: "$workspace/untitled.go"
        val roots = GoRoots.resolve(workspace, path)
        val preferred =
            ExternalStdioFormatter(
                languageId = languageId,
                command = listOf(importsCommand, "-srcdir", path),
                displayName = "goimports",
                workingDirectory = roots.directory,
                environment = mapOf("GOWORK" to roots.goWork),
            )
        val result = preferred.format(content, options)
        if (result is FormattingResult.Success) return result
        return ExternalStdioFormatter(
            languageId = languageId,
            command = listOf(formatterCommand),
            displayName = "gofmt",
            workingDirectory = roots.directory,
        ).format(content, options)
    }

    override fun formatRange(
        content: String,
        range: TextRange,
        options: FormattingOptions,
    ): FormattingResult = format(content, options.copy(insertFinalNewline = false))
}
