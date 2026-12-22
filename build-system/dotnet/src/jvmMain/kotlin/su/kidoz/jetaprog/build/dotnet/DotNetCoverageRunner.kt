package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File
import java.nio.file.Files

/** Runs `dotnet test` with the XPlat Coverlet collector and parses the produced report. */
public class DotNetCoverageRunner(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
) {
    /** Run coverage for a test project target and return merged line coverage. */
    public suspend fun run(
        entry: String,
        target: DotNetTarget,
        filter: String? = null,
    ): Result<DotNetCoverageReport> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = File(entry).canonicalFile.let { if (it.isDirectory) it else it.parentFile ?: File(".") }
                val resultsDir = Files.createTempDirectory("jetaprog-coverage-").toFile()
                try {
                    val args =
                        buildList {
                            addAll(listOf("test", target.path))
                            target.framework?.let { addAll(listOf("--framework", it)) }
                            addAll(
                                listOf("--results-directory", resultsDir.absolutePath, "--collect:XPlat Code Coverage"),
                            )
                            if (!filter.isNullOrBlank()) addAll(listOf("--filter", filter))
                        }
                    val config =
                        ProcessConfig(
                            command = listOf(tools.cli) + args,
                            workingDirectory = root.absolutePath,
                            environment =
                                tools.environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                            timeoutMillis = COVERAGE_TIMEOUT_MS,
                        )
                    val result = processes.executeRaw(config).getOrThrow()
                    val reportFiles =
                        Files.walk(resultsDir.toPath()).use { paths ->
                            paths.filter { Files.isRegularFile(it) }.map { it.toFile() }.toList()
                        }
                    val cobertura =
                        reportFiles.firstOrNull { it.name.equals("coverage.cobertura.xml", ignoreCase = true) }
                            ?: reportFiles.firstOrNull {
                                it.name.contains("cobertura", ignoreCase = true) &&
                                    it.extension.equals("xml", true)
                            }
                    val jsonReport =
                        reportFiles.firstOrNull {
                            it.extension.equals("json", true) &&
                                it.name.contains("coverage", ignoreCase = true)
                        }
                    val report =
                        when {
                            cobertura != null -> parseCoberturaCoverage(cobertura.readText())
                            jsonReport != null -> parseCoverletJsonCoverage(jsonReport.readText())
                            else -> null
                        }
                    if (report == null) {
                        val output = (result.stderr + "\n" + result.stdout).trim().takeLast(3000)
                        error(
                            "No coverage report produced. Ensure coverlet.collector or Microsoft.CodeCoverage is referenced.\n$output",
                        )
                    }
                    report
                } finally {
                    resultsDir.deleteRecursively()
                }
            }
        }

    private companion object {
        const val COVERAGE_TIMEOUT_MS = 600_000L
    }
}
