package su.kidoz.jetaprog.plugins.javascript

import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.support.formatters.CodeFormatter
import su.kidoz.jetaprog.plugins.support.formatters.ExternalStdioFormatter
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import java.io.File

/** Locate an open source file's project without scanning sibling packages. */
public object JavaScriptProjects {
    /** Metadata that can change the owning directory of an open file. */
    public val markers: Set<String> = setOf("tsconfig.json", "jsconfig.json", "package.json")

    /** Use the nearest package or compiler configuration within the workspace. */
    public fun root(
        workspace: String,
        path: String,
    ): String {
        val base = File(workspace).absoluteFile.normalize()
        val file = File(path).absoluteFile.normalize()
        if (!file.toPath().startsWith(base.toPath())) return file.parent
        var directory = file.parentFile
        while (directory != null && directory != base) {
            val current = directory
            if (markers.any { current.resolve(it).isFile }) return current.path
            directory = current.parentFile
        }
        return base.path
    }
}

/** Let Prettier infer syntax, overrides and configuration from the real filename. */
internal class PrettierFormatter(
    override val languageId: LanguageId,
    private val executable: String,
    private val workspace: String,
) : CodeFormatter {
    internal fun fileFor(options: FormattingOptions): File {
        val uri = options.documentUri
        if (uri != null && (uri.startsWith("file:") || File(uri).isAbsolute)) {
            return File(uri.filePath()).absoluteFile.normalize()
        }
        val suffix = if (languageId == LanguageId.TYPESCRIPT) "ts" else "js"
        return File(workspace, "untitled.$suffix").absoluteFile
    }

    override fun format(
        content: String,
        options: FormattingOptions,
    ): FormattingResult {
        val file = fileFor(options)
        return ExternalStdioFormatter(
            languageId = languageId,
            command = listOf(executable, "--stdin-filepath", file.path),
            displayName = "Prettier",
            workingDirectory = JavaScriptProjects.root(workspace, file.path),
        ).format(content, options)
    }

    override fun formatRange(
        content: String,
        range: TextRange,
        options: FormattingOptions,
    ): FormattingResult = format(content, options.copy(insertFinalNewline = false))
}
