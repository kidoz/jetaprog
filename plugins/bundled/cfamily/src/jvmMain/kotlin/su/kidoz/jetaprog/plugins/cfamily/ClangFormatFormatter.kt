package su.kidoz.jetaprog.plugins.cfamily

import io.github.oshai.kotlinlogging.KotlinLogging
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

private val logger = KotlinLogging.logger {}

/**
 * Formats C and C++ sources with `clang-format`.
 *
 * The document is piped through clang-format's stdin with `--assume-filename` pointing
 * inside the workspace, so a project's own `.clang-format` is picked up. When clang-format
 * is unavailable the document is returned unchanged, which lets the editor fall through to
 * clangd's LSP formatting or the default formatter.
 *
 * @property languageId The language this instance is registered for.
 * @property workspacePath Workspace root, used to resolve the project's `.clang-format`.
 * @property executor Project process launcher.
 * @property timeoutMillis Maximum time to wait for formatting.
 * @property clangFormatPath Path or name of the clang-format executable.
 */
public class ClangFormatFormatter(
    override val languageId: LanguageId,
    private val workspacePath: String,
    private val clangFormatPath: String = DEFAULT_EXECUTABLE,
    private val executor: ProcessExecutor = JvmProcessExecutor(),
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) : CodeFormatter {
    override fun format(
        content: String,
        options: FormattingOptions,
    ): FormattingResult {
        val formatted =
            runClangFormat(content, options, ranges = emptyList())
                ?: return FormattingResult.Success(content, emptyList())

        return toResult(content, formatted, options)
    }

    override fun formatRange(
        content: String,
        range: TextRange,
        options: FormattingOptions,
    ): FormattingResult {
        val startOffset = offsetOf(content, range.start)
        val endOffset = offsetOf(content, range.end)
        val startByte = content.substring(0, startOffset).encodeToByteArray().size
        val length = content.substring(startOffset, maxOf(endOffset, startOffset)).encodeToByteArray().size

        val formatted =
            runClangFormat(content, options, ranges = listOf(startByte to length))
                ?: return FormattingResult.Success(content, emptyList())

        return toResult(content, formatted, options)
    }

    private fun toResult(
        original: String,
        formatted: String,
        options: FormattingOptions,
    ): FormattingResult {
        val finalContent =
            if (options.insertFinalNewline && formatted.isNotEmpty() && !formatted.endsWith("\n")) {
                formatted + "\n"
            } else {
                formatted
            }

        if (finalContent == original) {
            return FormattingResult.Success(original, emptyList())
        }

        val edit = minimalEdit(original, finalContent) ?: return FormattingResult.Success(original, emptyList())
        return FormattingResult.Success(finalContent, listOf(edit))
    }

    /**
     * Runs clang-format over [content], returning null when the tool is unavailable or fails.
     *
     * @param ranges Byte offset/length pairs to reformat; empty formats the whole document.
     */
    private fun runClangFormat(
        content: String,
        options: FormattingOptions,
        ranges: List<Pair<Int, Int>>,
    ): String? {
        val file = assumedFile(options)
        val command =
            buildList {
                add(clangFormatPath)
                add("--assume-filename=${file.path}")
                add(styleArgument(options, file))
                add("--fallback-style=$FALLBACK_STYLE")
                ranges.forEach { (offset, length) ->
                    add("--offset=$offset")
                    add("--length=$length")
                }
            }

        val directory = file.parentFile.takeIf { it.isDirectory } ?: File(workspacePath).takeIf { it.isDirectory }
        val config = ProcessConfig(command, directory?.path, timeoutMillis = timeoutMillis, standardInput = content)
        val result =
            runBlocking { executor.executeRaw(config) }.getOrElse {
                logger.debug { "clang-format unavailable at '$clangFormatPath': ${it.message}" }
                return null
            }
        if (result.exitCode != 0) {
            logger.warn { "clang-format failed (exit ${result.exitCode}): ${result.stderr.trim()}" }
            return null
        }
        return result.stdout.ifEmpty { null }
    }

    /**
     * Selects the style argument.
     *
     * A project `.clang-format` must win, so it is used when one exists anywhere above
     * the source. Otherwise the editor's indentation settings are passed inline —
     * `--fallback-style` only accepts a named style, not inline YAML.
     */
    private fun styleArgument(
        options: FormattingOptions,
        file: File,
    ): String = if (hasProjectStyleFile(file)) "--style=file" else "--style=${inlineStyle(options)}"

    private fun hasProjectStyleFile(file: File): Boolean =
        generateSequence(file.parentFile) { it.parentFile }
            .any { dir -> File(dir, ".clang-format").isFile || File(dir, "_clang-format").isFile }

    /**
     * A filename inside the workspace with an extension matching [languageId], so that
     * clang-format selects the right language and locates the project's `.clang-format`.
     */
    private fun assumedFile(options: FormattingOptions): File {
        val path = options.documentUri?.filePath()
        if (path != null && File(path).isAbsolute) return File(path)
        val extension = if (languageId == LanguageId.C) "c" else "cpp"
        return File(workspacePath, "jetaprog-format-probe.$extension").absoluteFile
    }

    /**
     * An inline style derived from the editor's indentation settings, used when the
     * project has no `.clang-format` of its own.
     */
    private fun inlineStyle(options: FormattingOptions): String =
        "{BasedOnStyle: LLVM, IndentWidth: ${options.tabSize}, " +
            "UseTab: ${if (options.insertSpaces) "Never" else "Always"}}"

    private fun offsetOf(
        content: String,
        position: TextPosition,
    ): Int {
        var offset = 0
        val lines = content.lines()
        for (index in 0 until position.line.coerceAtMost(lines.size - 1)) {
            offset += lines[index].length
            offset += if (content.startsWith("\r\n", offset)) 2 else 1
        }
        val lineLength = lines.getOrNull(position.line)?.length ?: 0
        return offset + position.column.coerceAtMost(lineLength)
    }

    private fun minimalEdit(
        original: String,
        formatted: String,
    ): TextEdit? {
        var prefix = 0
        val maxPrefix = minOf(original.length, formatted.length)
        while (prefix < maxPrefix && original[prefix] == formatted[prefix]) prefix++
        while (prefix > 0 && prefix < original.length && Character.isLowSurrogate(original[prefix])) prefix--
        while (prefix > 0 && prefix < formatted.length && Character.isLowSurrogate(formatted[prefix])) prefix--

        var suffix = 0
        while (suffix < maxPrefix - prefix &&
            original[original.length - 1 - suffix] == formatted[formatted.length - 1 - suffix]
        ) {
            suffix++
        }
        val originalEnd = original.length - suffix
        val formattedEnd = formatted.length - suffix
        val start = positionAtOffset(original, prefix)
        val end = positionAtOffset(original, originalEnd)
        if (original.substring(prefix, originalEnd) == formatted.substring(prefix, formattedEnd)) return null
        return TextEdit(TextRange(start, end), formatted.substring(prefix, formattedEnd))
    }

    private fun positionAtOffset(
        content: String,
        offset: Int,
    ): TextPosition {
        val bounded = offset.coerceIn(0, content.length)
        var line = 0
        var lineStart = 0
        var index = 0
        while (index < bounded) {
            if (content[index] == '\n') {
                line++
                lineStart = index + 1
            }
            index++
        }
        return TextPosition(line, bounded - lineStart)
    }

    private companion object {
        const val DEFAULT_EXECUTABLE = "clang-format"
        const val DEFAULT_TIMEOUT_MILLIS = 10_000L

        /** Named style used when `--style=file` finds no `.clang-format`. */
        const val FALLBACK_STYLE = "LLVM"
    }
}
