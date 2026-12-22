package su.kidoz.jetaprog.plugins.python

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import java.io.File

/** Whole-buffer Ruff fix modes. */
public enum class RuffBatchMode {
    /** Safe fixes across all enabled rules. */
    FixAllSafe,

    /** Import sorting only (flake8-imports `I` rules). */
    OrganizeImports,
}

/** Result of a whole-buffer Ruff run. */
public data class RuffBatchResult(
    val ok: Boolean,
    val source: String,
    val summary: String,
)

/** Compute one minimal contiguous replacement edit between two source snapshots, or null when unchanged. */
public fun minimalRuffEdit(
    original: String,
    updated: String,
): TextEdit? {
    if (original == updated) return null
    var prefix = 0
    val maxPrefix = minOf(original.length, updated.length)
    while (prefix < maxPrefix && original[prefix] == updated[prefix]) prefix++

    var suffix = 0
    while (suffix < maxPrefix - prefix &&
        original[original.length - 1 - suffix] == updated[updated.length - 1 - suffix]
    ) {
        suffix++
    }

    val origEnd = original.length - suffix
    val updEnd = updated.length - suffix
    val newText = updated.substring(prefix, updEnd)
    return TextEdit(TextRange(offsetToRuffPosition(original, prefix), offsetToRuffPosition(original, origEnd)), newText)
}

private fun offsetToRuffPosition(
    text: String,
    offset: Int,
): TextPosition {
    val safe = offset.coerceIn(0, text.length)
    val before = text.take(safe)
    val line = before.count { it == '\n' }
    return TextPosition(line, safe - before.lastIndexOf('\n') - 1)
}

/** Runs `ruff check --fix` over stdin and returns the full fixed buffer. */
public class RuffBatchRunner(
    private val executor: ProcessExecutor = JvmProcessExecutor(),
    private val ruffPath: String = "ruff",
    private val ruffForDocument: (String) -> String? = { null },
) {
    /** Build the Ruff CLI arguments for [path] and [mode], reading from stdin. */
    public fun commandArgs(
        path: String,
        mode: RuffBatchMode,
    ): List<String> {
        val executable = ruffForDocument(path) ?: ruffPath
        val rules = if (mode == RuffBatchMode.OrganizeImports) listOf("--select", "I") else emptyList()
        return listOf(
            executable,
            "check",
            "--fix",
            "--exit-zero",
            "--output-format",
            "concise",
            "--stdin-filename",
            path,
        ) +
            rules + "-"
    }

    /** Apply fixes to [source] of file [path] and return the updated buffer and summary. */
    public suspend fun apply(
        source: String,
        path: String,
        mode: RuffBatchMode,
    ): RuffBatchResult {
        val workingDir = File(path).parentFile?.takeIf { it.isDirectory }?.path
        val result =
            executor
                .executeRaw(
                    ProcessConfig(
                        command = commandArgs(path, mode),
                        workingDirectory = workingDir,
                        timeoutMillis = 30_000L,
                        standardInput = source,
                    ),
                ).getOrElse { error -> return RuffBatchResult(false, source, error.message ?: "Ruff could not run") }
        if (source.isNotEmpty() && result.stdout.isEmpty()) {
            val detail =
                result.stderr
                    .lineSequence()
                    .firstOrNull()
                    .orEmpty()
            return RuffBatchResult(false, source, detail.ifBlank { "Ruff returned no fixed source" })
        }
        val summary =
            result.stderr
                .lineSequence()
                .lastOrNull { it.trim().startsWith("Found ") }
                ?: if (result.stdout != source) "Updated file" else "No changes"
        return RuffBatchResult(true, result.stdout, summary)
    }
}
