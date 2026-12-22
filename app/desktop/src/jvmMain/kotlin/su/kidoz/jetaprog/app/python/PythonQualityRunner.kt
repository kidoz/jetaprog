package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.nio.file.Files

internal data class CoverageRunResult(
    val summary: CoverageSummary?,
    val testExitCode: Int,
    val testOutput: String,
)

internal data class ProfileRunResult(
    val rows: List<ProfileRow>,
    val scriptExitCode: Int,
    val scriptOutput: String,
)

private val PSTATS_TO_JSON_SCRIPT =
    """
import json
import pstats
import sys

stats = pstats.Stats(sys.argv[1])
rows = []
for (file, line, name), value in stats.stats.items():
    cc, nc, tt, ct = value[0], value[1], value[2], value[3]
    rows.append({
        "file": file,
        "line": line,
        "func": name,
        "calls": nc,
        "total_ms": round(tt * 1000, 4),
        "cumulative_ms": round(ct * 1000, 4),
    })
rows.sort(key=lambda r: r["cumulative_ms"], reverse=True)
print(json.dumps(rows[:80]))
    """.trimIndent()

/** Executes coverage.py, cProfile, pip-audit and remote-target runs in a project venv. */
internal class PythonQualityRunner(
    private val executor: ProcessExecutor,
) {
    suspend fun runCoverage(
        pythonExe: String,
        root: String,
        source: String,
        testArgs: List<String>,
    ): CoverageRunResult =
        withContext(Dispatchers.IO) {
            val tempDir = Files.createTempDirectory("jp-coverage").toRealPath().toFile()
            val dataFile = File(tempDir, ".coverage")
            val jsonFile = File(tempDir, "coverage.json")
            try {
                val env = pythonToolEnvironment(pythonExe, root)
                val sourceArg = source.trim().ifBlank { "." }
                val run1 =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                command =
                                    listOf(pythonExe, "-m", "coverage", "run", "--data-file=${dataFile.absolutePath}") +
                                        listOf("--source=$sourceArg", "-m", "pytest") + testArgs,
                                workingDirectory = root,
                                environment = env,
                                timeoutMillis = 300_000L,
                                standardInput = "",
                            ),
                        ).getOrNull()

                val runExit = run1?.exitCode ?: -1
                val runOut = ((run1?.stdout.orEmpty()) + "\n" + (run1?.stderr.orEmpty())).trim()
                if (runExit == -1) {
                    return@withContext CoverageRunResult(null, -1, runOut)
                }

                executor.executeRaw(
                    ProcessConfig(
                        command =
                            listOf(
                                pythonExe,
                                "-m",
                                "coverage",
                                "json",
                                "--data-file=${dataFile.absolutePath}",
                                "-o",
                                jsonFile.absolutePath,
                            ),
                        workingDirectory = root,
                        environment = env,
                        timeoutMillis = 60_000L,
                        standardInput = "",
                    ),
                )
                val summary = jsonFile.takeIf { it.isFile }?.let { parseCoverageJson(it.readText()) }
                CoverageRunResult(summary, runExit, runOut.takeLast(10_000))
            } finally {
                tempDir.deleteRecursively()
            }
        }

    suspend fun runProfile(
        pythonExe: String,
        scriptPath: String,
        args: List<String>,
        workingDir: String,
    ): ProfileRunResult =
        withContext(Dispatchers.IO) {
            val profFile = File(Files.createTempDirectory("jp-prof").toRealPath().toFile(), "run.prof")
            try {
                val run1 =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                command =
                                    listOf(pythonExe, "-m", "cProfile", "-o", profFile.absolutePath, scriptPath) + args,
                                workingDirectory = workingDir,
                                environment = pythonToolEnvironment(pythonExe, workingDir),
                                timeoutMillis = 180_000L,
                                standardInput = "",
                            ),
                        ).getOrNull()
                        ?: return@withContext ProfileRunResult(emptyList(), -1, "Failed to start cProfile")
                val outText = (run1.stdout + "\n" + run1.stderr).trim()
                if (run1.exitCode != 0 || !profFile.isFile) {
                    return@withContext ProfileRunResult(emptyList(), run1.exitCode, outText)
                }
                val parseResult =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                command = listOf(pythonExe, "-c", PSTATS_TO_JSON_SCRIPT, profFile.absolutePath),
                                timeoutMillis = 30_000L,
                                standardInput = "",
                            ),
                        ).getOrNull()
                val rows = parseResult?.stdout?.let { parseProfileJson(it) }.orEmpty()
                ProfileRunResult(rows, run1.exitCode, outText)
            } finally {
                profFile.parentFile?.deleteRecursively()
            }
        }

    suspend fun listDockerContainers(): Result<List<DockerContainerInfo>> {
        val res =
            executor
                .executeRaw(
                    ProcessConfig(
                        listOf("docker", "ps", "--format", "{{json .}}"),
                        timeoutMillis = 15_000L,
                        standardInput = "",
                    ),
                ).getOrElse { return Result.failure(it) }
        return if (res.exitCode == 0) {
            Result.success(parseDockerPsJsonLines(res.stdout))
        } else {
            Result.failure(
                IllegalStateException(
                    res.stderr
                        .ifBlank {
                            res.stdout
                        }.lineSequence()
                        .firstOrNull()
                        .orEmpty()
                        .ifBlank { "Docker unavailable" },
                ),
            )
        }
    }

    suspend fun runTargetCommand(
        target: PythonExecTarget,
        baseCommand: List<String>,
        localWorkingDir: String,
        timeoutSeconds: Int = 180,
    ): ProcessResult =
        executor
            .executeRaw(
                ProcessConfig(
                    command = target.wrapCommand(baseCommand),
                    workingDirectory = localWorkingDir,
                    timeoutMillis = timeoutSeconds * 1000L,
                    standardInput = "",
                ),
            ).getOrElse { ProcessResult(-1, "", it.message ?: "Target command failed") }

    suspend fun runPipAudit(
        pythonExe: String,
        root: String,
    ): Result<String> {
        val res =
            executor
                .executeRaw(
                    ProcessConfig(
                        listOf(pythonExe, "-m", "pip_audit", "--format=json", "--progress-spinner=off"),
                        workingDirectory = root,
                        environment = pythonToolEnvironment(pythonExe, root),
                        timeoutMillis = 150_000L,
                        standardInput = "",
                    ),
                ).getOrElse { return Result.failure(it) }
        return if (parsePipAuditJson(res.stdout) != null) {
            Result.success(res.stdout)
        } else {
            Result.failure(IllegalStateException((res.stderr + "\n" + res.stdout).trim().take(800)))
        }
    }
}
