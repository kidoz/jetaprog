package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor

/** Formats C# sources using CSharpier (stdin/stdout) and provides `dotnet format` command arguments. */
public class DotNetFormatRunner(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
) {
    /**
     * Format C# source with CSharpier without writing to disk.
     * Passes `--no-msbuild-check` so a project referencing another CSharpier version still formats.
     */
    public suspend fun formatCSharpier(
        filePath: String,
        content: String,
    ): Result<String> =
        withContext(Dispatchers.IO) {
            val command =
                buildList {
                    addAll(tools.csharpier.split(" ").filter { it.isNotBlank() })
                    addAll(listOf("--loglevel", "None", "--no-msbuild-check"))
                }
            val config =
                ProcessConfig(
                    command = command,
                    workingDirectory = java.io.File(filePath).parent ?: ".",
                    environment = tools.environment,
                    timeoutMillis = 60_000L,
                    standardInput = content,
                )
            processes.executeRaw(config).mapCatching { result ->
                if (!result.isSuccess) {
                    error(
                        (result.stderr.ifBlank { result.stdout }).trim().takeLast(1500).ifBlank { "CSharpier failed" },
                    )
                }
                result.stdout
            }
        }

    /** Arguments for `dotnet format` on a project or solution (whitespace/style/analyzers). */
    public fun dotnetFormatArguments(
        targetPath: String,
        style: Boolean = true,
        analyzers: Boolean = false,
    ): List<String> =
        buildList {
            add("format")
            add(targetPath)
            if (style) add("style")
            if (!analyzers && !style) add("whitespace")
            addAll(listOf("--verbosity", "minimal"))
        }

    /** Run `dotnet format style` on a project or solution path. */
    public suspend fun runDotNetFormat(
        workingDirectory: String,
        targetPath: String,
        analyzers: Boolean = false,
    ): Result<String> =
        withContext(Dispatchers.IO) {
            val config =
                ProcessConfig(
                    command =
                        listOf(
                            tools.cli,
                        ) + dotnetFormatArguments(targetPath, style = true, analyzers = analyzers),
                    workingDirectory = workingDirectory,
                    environment = tools.environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                    timeoutMillis = 180_000L,
                )
            processes.executeRaw(config).mapCatching { result ->
                if (!result.isSuccess) error((result.stderr + result.stdout).takeLast(3000))
                (result.stdout + result.stderr).trim().takeLast(3000).ifBlank { "Formatting completed" }
            }
        }
}
