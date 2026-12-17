package su.kidoz.jetaprog.plugins.python.lint

import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintFix
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

/**
 * Lint provider that integrates with the ruff Python linter.
 *
 * Runs `ruff check --output-format json` on Python files and
 * converts the output to LintResult objects.
 */
public class RuffLintProvider(
    processExecutor: ProcessExecutor = JvmProcessExecutor(),
    ruffPath: String = "ruff",
    extraArgs: List<String> = emptyList(),
    ruffForDocument: (String) -> String? = { null },
) : AbstractLintProvider(
        id = "python-ruff",
        name = "Ruff",
        languages = listOf("python"),
    ) {
    init {
        registerRules(
            RuffExternalRule(processExecutor, ruffPath, extraArgs, ruffForDocument),
        )
    }
}

/**
 * External lint rule that delegates to ruff.
 */
public class RuffExternalRule(
    private val processExecutor: ProcessExecutor,
    private val ruffPath: String,
    private val extraArgs: List<String>,
    private val ruffForDocument: (String) -> String? = { null },
) : AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("ruff", "check"),
            name = "Ruff Linter",
            description = "Run ruff check for Python linting (Pyflakes, pycodestyle, and more)",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            hasFix = true,
            languages = listOf("python"),
        ),
    ) {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun diagnostics(context: LintContext): List<RuffDiagnostic> {
        val path = context.uri.filePath()
        val executable = ruffForDocument(path) ?: ruffPath
        val config =
            ProcessConfig(
                command =
                    listOf(executable, "check", "--output-format", "json", "--stdin-filename", path) + extraArgs + "-",
                workingDirectory = File(path).parentFile?.takeIf { it.isDirectory }?.path,
                timeoutMillis = 30000,
                standardInput = context.content,
            )
        val result = processExecutor.executeRaw(config).getOrNull() ?: return emptyList()
        if (result.exitCode !in 0..1) return emptyList()
        return runCatching { json.decodeFromString<List<RuffDiagnostic>>(result.stdout) }.getOrDefault(emptyList())
    }

    override suspend fun check(context: LintContext): List<LintResult> =
        diagnostics(context).map { diagnostic ->
            val result = diagnostic.toLintResult(context.uri)
            result.copy(
                range = context.range(diagnostic.location, diagnostic.endLocation),
                data = result.data + ("fixRule" to descriptor.id.value),
            )
        }

    override suspend fun fix(
        context: LintContext,
        result: LintResult,
    ): LintFix? {
        if (result.data["hasFix"] != "true") return null
        // Recheck the current document so stale coordinates cannot apply an unrelated fix.
        val diagnostic =
            diagnostics(context).singleOrNull {
                it.code == result.data["code"] && it.message == result.message &&
                    context.range(it.location, it.endLocation) == result.range
            } ?: return null
        val fix = diagnostic.fix?.takeIf { it.applicability == "safe" } ?: return null
        val edits =
            fix.edits
                .orEmpty()
                .map {
                    LintFix.Replace(
                        description = fix.message ?: result.message,
                        uri = context.uri,
                        range = context.range(it.location, it.endLocation),
                        newText = it.content,
                    )
                }.sortedWith(
                    compareByDescending<LintFix.Replace> {
                        it.range.start.line
                    }.thenByDescending { it.range.start.column },
                )
        return when (edits.size) {
            0 -> null
            1 -> edits.single()
            else -> LintFix.Composite(fix.message ?: result.message, edits)
        }
    }

    private fun LintContext.range(
        start: RuffLocation,
        end: RuffLocation,
    ): TextRange = TextRange(position(start), position(end))

    private fun LintContext.position(location: RuffLocation): TextPosition {
        val line = lines.getOrNull(location.row - 1).orEmpty()
        val offset = line.offsetByCodePoints(0, (location.column - 1).coerceIn(0, line.codePointCount(0, line.length)))
        return TextPosition(location.row - 1, offset)
    }
}
