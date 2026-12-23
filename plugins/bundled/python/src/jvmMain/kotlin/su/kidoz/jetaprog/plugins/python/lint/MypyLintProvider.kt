package su.kidoz.jetaprog.plugins.python.lint

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/** Options for running mypy alongside Pyright. */
public data class MypyLintOptions(
    val enabled: Boolean = false,
    val extraArgs: List<String> = emptyList(),
)

private class MypyTypeRule(
    private val pythonForDocument: suspend (String) -> String?,
    private val optionsFor: (String) -> MypyLintOptions,
    private val projectRootFor: suspend (String) -> String?,
    private val executor: ProcessExecutor,
) : AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("mypy", "typecheck"),
            name = "mypy type checker",
            description = "Run mypy alongside Pyright for plugin-based or mypy-specific typing checks",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            hasFix = false,
            languages = listOf("python"),
        ),
    ) {
    private val availability = ConcurrentHashMap<String, Pair<Long, Boolean>>()

    override suspend fun check(context: LintContext): List<su.kidoz.jetaprog.lint.model.LintResult> {
        val path = context.uri.filePath()
        val options = optionsFor(path)
        if (!options.enabled) return emptyList()
        val python = pythonForDocument(path) ?: return emptyList()
        if (!mypyAvailable(python)) return emptyList()

        val root = projectRootFor(path) ?: File(path).parentFile?.path ?: "."
        val fileDir = File(path).parentFile?.path ?: root
        val srcDir = File(root, "src")
        val searchPaths =
            listOfNotNull(
                fileDir,
                root.takeIf { it != fileDir },
                srcDir.path.takeIf { srcDir.isDirectory },
            ).distinct()

        val result =
            withContext(Dispatchers.IO) {
                val shadow = Files.createTempFile("jetaprog-mypy-", ".py")
                try {
                    Files.writeString(shadow, context.content)
                    val args =
                        options.extraArgs +
                            listOf(
                                "--show-column-numbers",
                                "--no-error-summary",
                                "--no-color-output",
                                "--follow-imports=silent",
                                "--cache-dir",
                                File(root, ".mypy_cache").path,
                                "--shadow-file",
                                path,
                                shadow.toString(),
                                path,
                            )
                    executor.executeRaw(
                        ProcessConfig(
                            command = listOf(python, "-I", "-m", "mypy") + args,
                            workingDirectory = root,
                            environment = mapOf("MYPYPATH" to searchPaths.joinToString(File.pathSeparator)),
                            timeoutMillis = 45_000L,
                            standardInput = "",
                            redirectErrorStream = true,
                        ),
                    )
                } finally {
                    Files.deleteIfExists(shadow)
                }
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                return failure(error.message ?: "Process failed")
            }
        if (result.exitCode !in 0..1) return failure(result.stdout.take(300).ifBlank { "Exit code ${result.exitCode}" })

        val lines = context.content.lines()
        return MypyOutputParser.parse(result.stdout).mapNotNull { diag ->
            if (diag.line > lines.size) return@mapNotNull null
            val lineText = lines[diag.line - 1]
            val startCol = (diag.column - 1).coerceIn(0, lineText.length)
            val tokenLength = lineText.drop(startCol).takeWhile { !it.isWhitespace() && it != ')' && it != ',' }.length
            val endCol = (startCol + tokenLength).coerceAtLeast(startCol + 1).coerceAtMost(lineText.length)
            createResult(
                message = diag.message + (diag.code?.let { " [$it]" } ?: ""),
                range = TextRange(TextPosition(diag.line - 1, startCol), TextPosition(diag.line - 1, endCol)),
                severity = if (diag.severity == "warning") LintSeverity.WARNING else LintSeverity.ERROR,
                data = diag.code?.let { mapOf("code" to it) }.orEmpty(),
            )
        }
    }

    private fun failure(reason: String) =
        listOf(
            createResult(
                message = "mypy could not complete its checks. $reason",
                range = TextRange(TextPosition(0, 0), TextPosition(0, 0)),
                severity = LintSeverity.WARNING,
            ),
        )

    private suspend fun mypyAvailable(python: String): Boolean {
        val now = System.currentTimeMillis()
        availability[python]?.let { (at, ok) ->
            if (now - at < AVAILABILITY_TTL_MS) return ok
        }
        val ok =
            executor
                .executeRaw(
                    ProcessConfig(
                        listOf(python, "-I", "-m", "mypy", "--version"),
                        timeoutMillis = 10_000L,
                        standardInput = "",
                    ),
                ).getOrNull()
                ?.exitCode == 0
        availability[python] = now to ok
        return ok
    }

    private companion object {
        const val AVAILABILITY_TTL_MS: Long = 60_000L
    }
}

/** Lint provider running mypy in a project virtual environment alongside Pyright. */
public class MypyLintProvider(
    private val pythonForDocument: suspend (String) -> String?,
    private val optionsFor: (String) -> MypyLintOptions,
    private val projectRootFor: suspend (String) -> String? = { null },
    private val executor: ProcessExecutor = JvmProcessExecutor(),
) : AbstractLintProvider(
        id = "python-mypy",
        name = "mypy",
        languages = listOf("python"),
    ) {
    init {
        registerRules(MypyTypeRule(pythonForDocument, optionsFor, projectRootFor, executor))
    }
}
