package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.configuration.DotEnv
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean

private const val PYTEST_RUNNER_SCRIPT =
    """
import json
import os
import sys

import pytest


class JetaprogReporter:
    def __init__(self, report_path):
        self.report_path = report_path
        self._collected = set()
        self.closed = False

    def _emit(self, payload):
        with open(self.report_path, "a", encoding="utf-8") as handle:
            handle.write(json.dumps(payload, ensure_ascii=False) + "\n")
            handle.flush()

    def pytest_collection_modifyitems(self, session, config, items):
        for item in items:
            nodeid = item.nodeid
            if nodeid in self._collected:
                continue
            self._collected.add(nodeid)
            path, lineno, _ = item.location
            self._emit({
                "type": "collect",
                "nodeid": nodeid,
                "name": item.name,
                "file": os.path.abspath(path),
                "line": int(lineno),
            })

    def pytest_collectreport(self, report):
        if report.failed:
            self._emit({"type": "collect_error", "message": (report.longreprtext or "")[-8000:]})

    def pytest_runtest_logreport(self, report):
        if report.when == "call" or (report.when == "setup" and (report.failed or report.skipped)):
            longrepr = report.longreprtext or ""
            crash = getattr(report.longrepr, "reprcrash", None) if report.longrepr is not None else None
            if crash is not None and getattr(crash, "message", None):
                message = crash.message
            else:
                lines = [line for line in longrepr.splitlines() if line.strip()]
                message = lines[-1] if lines else ""
            self._emit({
                "type": "result",
                "nodeid": report.nodeid,
                "outcome": report.outcome,
                "duration_ms": int(report.duration * 1000),
                "message": message,
                "traceback": longrepr[-16000:],
            })

    def pytest_sessionfinish(self, session, exitstatus):
        self.closed = True
        self._emit({"type": "done", "exitstatus": int(exitstatus)})


def main():
    args = list(sys.argv[1:])
    idx = args.index("--report")
    report_path = args[idx + 1]
    del args[idx:idx + 2]
    plugin = JetaprogReporter(report_path)
    exit_status = 2
    try:
        exit_status = int(pytest.main(args, plugins=[plugin]))
    except BaseException as exc:
        plugin._emit({"type": "collect_error", "message": repr(exc)})
    finally:
        if not plugin.closed:
            plugin._emit({"type": "done", "exitstatus": exit_status})
    sys.exit(exit_status)


if __name__ == "__main__":
    main()
    """.trimIndent()

/** A discovered pytest test item, including parametrized node IDs. */
internal data class PytestTestCase(
    val nodeId: String,
    val name: String,
    val filePath: String,
    val line: Int,
) {
    /** Class or package qualifiers between file path and test method. */
    val owner: String
        get() =
            nodeId
                .split("::")
                .drop(1)
                .dropLast(1)
                .joinToString(".")

    val shortLabel: String
        get() = name
}

/** Terminal or last known state of one test case. */
internal enum class PytestOutcome {
    PASSED,
    FAILED,
    SKIPPED,
    RUNNING,
    NOT_RUN,
}

/** Structured outcome reported for one test node ID. */
internal data class PytestCaseResult(
    val nodeId: String,
    val outcome: PytestOutcome,
    val durationMs: Long,
    val message: String,
    val traceback: String,
)

/** Events emitted by the JetaProg pytest bridge script. */
internal sealed interface PytestRunnerEvent {
    data class Collected(
        val case: PytestTestCase,
    ) : PytestRunnerEvent

    data class Result(
        val result: PytestCaseResult,
    ) : PytestRunnerEvent

    data class CollectError(
        val message: String,
    ) : PytestRunnerEvent

    data class Done(
        val exitStatus: Int,
    ) : PytestRunnerEvent
}

@Serializable
private data class PytestWireEvent(
    val type: String,
    val nodeid: String? = null,
    val name: String? = null,
    val file: String? = null,
    val line: Int? = null,
    val outcome: String? = null,
    @SerialName("duration_ms")
    val durationMs: Long? = null,
    val message: String? = null,
    val traceback: String? = null,
    val exitstatus: Int? = null,
)

/** Pure parser for NDJSON lines produced by the pytest bridge. */
internal object PytestReportParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(
        line: String,
        root: String,
    ): PytestRunnerEvent? {
        val trimmed = line.trim()
        if (!trimmed.startsWith('{')) return null
        val wire =
            runCatching { json.decodeFromString(PytestWireEvent.serializer(), trimmed) }.getOrNull() ?: return null
        return when (wire.type) {
            "collect" -> {
                val nodeId = wire.nodeid ?: return null
                val name = wire.name ?: nodeId.substringAfterLast("::")
                val rawPath = wire.file ?: nodeId.substringBefore("::")
                val path = File(rawPath).let { if (it.isAbsolute) it else File(root, rawPath) }.normalize().absolutePath
                PytestRunnerEvent.Collected(
                    PytestTestCase(nodeId, name, path, (wire.line ?: 0).coerceAtLeast(0)),
                )
            }

            "result" -> {
                val nodeId = wire.nodeid ?: return null
                val outcome =
                    when (wire.outcome) {
                        "passed" -> PytestOutcome.PASSED
                        "skipped" -> PytestOutcome.SKIPPED
                        else -> PytestOutcome.FAILED
                    }
                PytestRunnerEvent.Result(
                    PytestCaseResult(
                        nodeId,
                        outcome,
                        wire.durationMs ?: 0L,
                        wire.message.orEmpty(),
                        wire.traceback.orEmpty(),
                    ),
                )
            }

            "collect_error" -> {
                PytestRunnerEvent.CollectError(wire.message.orEmpty())
            }

            "done" -> {
                PytestRunnerEvent.Done(wire.exitstatus ?: 0)
            }

            else -> {
                null
            }
        }
    }
}

/** Result of a pytest --collect-only discovery pass. */
internal data class PytestDiscovery(
    val cases: List<PytestTestCase>,
    val errors: List<String>,
    val output: String,
    val exitCode: Int,
)

/**
 * Runs pytest with the stdlib-only NDJSON bridge. Collection and execution report exact
 * pytest node IDs (including parametrized cases and unittest.TestCase methods).
 */
internal class PytestRunner(
    private val executor: ProcessExecutor,
) {
    @Volatile
    private var active: RunningProcess? = null

    private val scriptFile: File by lazy {
        val file =
            File(System.getProperty("java.io.tmpdir"), "jetaprog-pytest-runner-${ProcessHandle.current().pid()}.py")
        file.writeText(PYTEST_RUNNER_SCRIPT)
        file.deleteOnExit()
        file
    }

    fun stop() {
        active?.kill()
        active = null
    }

    suspend fun discover(
        python: String,
        root: String,
        extraArgs: List<String> = emptyList(),
    ): PytestDiscovery =
        withContext(Dispatchers.IO) {
            val report = newReportFile()
            try {
                val command =
                    listOf(python, "-u", scriptFile.absolutePath, "--report", report.absolutePath) +
                        listOf("--collect-only", "-q") + extraArgs
                val env = pythonToolEnvironment(python, root)
                val result =
                    executor.executeRaw(
                        ProcessConfig(
                            command = command,
                            workingDirectory = root,
                            environment = env,
                            timeoutMillis = 120_000L,
                            redirectErrorStream = true,
                            standardInput = "",
                            killDescendants = true,
                        ),
                    )
                val output = result.getOrNull()?.stdout.orEmpty()
                val code = result.getOrNull()?.exitCode ?: -1
                val cases = LinkedHashMap<String, PytestTestCase>()
                val errors = mutableListOf<String>()
                if (report.isFile) {
                    report.forEachLine(Charsets.UTF_8) { line ->
                        when (val event = PytestReportParser.parse(line, root)) {
                            is PytestRunnerEvent.Collected -> cases[event.case.nodeId] = event.case
                            is PytestRunnerEvent.CollectError -> errors.add(event.message)
                            else -> Unit
                        }
                    }
                }
                PytestDiscovery(cases.values.toList(), errors, output.takeLast(12000), code)
            } finally {
                report.delete()
            }
        }

    suspend fun run(
        python: String,
        root: String,
        args: List<String>,
        onEvent: suspend (PytestRunnerEvent) -> Unit,
        onLog: (String) -> Unit,
    ): Int =
        coroutineScope {
            val report = newReportFile()
            report.writeText("", Charsets.UTF_8)
            try {
                val command =
                    listOf(python, "-u", scriptFile.absolutePath, "--report", report.absolutePath) + args
                val env = pythonToolEnvironment(python, root)
                val process =
                    executor
                        .start(
                            ProcessConfig(
                                command = command,
                                workingDirectory = root,
                                environment = env,
                                redirectErrorStream = true,
                                killDescendants = true,
                            ),
                        ).getOrElse { error ->
                            throw IllegalStateException(error.message ?: "Could not start pytest", error)
                        }
                active = process
                val exited = AtomicBoolean(false)
                val exitCodeHolder = intArrayOf(-1)
                val exitJob =
                    launch(Dispatchers.IO) {
                        val code = runCatching { process.waitFor() }.getOrDefault(-1)
                        exitCodeHolder[0] = code
                        exited.set(true)
                    }
                val readerJob =
                    launch(Dispatchers.IO) {
                        val stdout = process.inputStream ?: return@launch
                        try {
                            stdout.bufferedReader(Charsets.UTF_8).use { reader ->
                                val buffer = CharArray(4096)
                                while (true) {
                                    val count = reader.read(buffer)
                                    if (count < 0) break
                                    onLog(String(buffer, 0, count))
                                }
                            }
                        } catch (_: IOException) {
                            // Stream closed when the run stopped or was cancelled.
                        }
                    }

                var emittedDone = false
                val carry = StringBuilder()
                val raf = RandomAccessFile(report, "r")
                raf.use { fileIn ->
                    val buffer = ByteArray(8192)
                    while (currentCoroutineContext().isActive) {
                        val remaining = fileIn.length() - fileIn.filePointer
                        if (remaining > 0) {
                            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                            fileIn.readFully(buffer, 0, toRead)
                            carry.append(String(buffer, 0, toRead, Charsets.UTF_8))
                            var newline = carry.indexOf("\n")
                            while (newline >= 0) {
                                val line = carry.substring(0, newline)
                                carry.delete(0, newline + 1)
                                val event = PytestReportParser.parse(line, root)
                                if (event != null) {
                                    onEvent(event)
                                    if (event is PytestRunnerEvent.Done) emittedDone = true
                                }
                                newline = carry.indexOf("\n")
                            }
                        } else if (exited.get()) {
                            break
                        } else {
                            delay(50L)
                        }
                    }
                }
                val finalCode =
                    if (exitCodeHolder[0] != -1 || exited.get()) {
                        exitCodeHolder[0]
                    } else {
                        process.waitFor()
                    }
                exitJob.cancel()
                try {
                    process.inputStream?.close()
                } catch (_: IOException) {
                    // Already closed by reader coroutine.
                }
                readerJob.cancel()
                active = null
                if (!emittedDone) onEvent(PytestRunnerEvent.Done(finalCode))
                finalCode
            } catch (cancelled: CancellationException) {
                stop()
                throw cancelled
            } catch (error: Exception) {
                stop()
                throw error
            } finally {
                active = null
                report.delete()
            }
        }

    private fun newReportFile(): File {
        val file = File(System.getProperty("java.io.tmpdir"), "jp-pytest-${System.nanoTime()}.jsonl")
        if (file.exists()) file.delete()
        file.deleteOnExit()
        return file
    }
}

/** Environment overrides for Python child tools: .env values plus venv VIRTUAL_ENV and PATH. */
internal fun pythonToolEnvironment(
    pythonExe: String?,
    root: String,
): Map<String, String> {
    val envFile = File(root, ".env")
    val dotEnv = if (envFile.isFile) DotEnv.readFile(envFile) else emptyMap()
    val binDir =
        pythonExe
            ?.let { File(it).absoluteFile.parentFile }
            ?.takeIf { File(it.parentFile, "pyvenv.cfg").isFile }
            ?: return dotEnv
    val pathKey = System.getenv().keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
    val currentPath = System.getenv(pathKey).orEmpty()
    val newPath = if (currentPath.isBlank()) binDir.path else binDir.path + File.pathSeparator + currentPath
    return dotEnv + mapOf("VIRTUAL_ENV" to binDir.parentFile.path, pathKey to newPath)
}
