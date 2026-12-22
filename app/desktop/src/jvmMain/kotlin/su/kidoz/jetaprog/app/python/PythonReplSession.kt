package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File
import java.io.IOException

private val PYTHON_REPL_BRIDGE_SCRIPT =
    """
import ast
import builtins
import contextlib
import io
import json
import sys
import traceback

NAMESPACE = {"__name__": "__main__", "__doc__": None}


def _displayhook(value):
    if value is not None:
        builtins._ = value
        sys.stdout.write(repr(value) + "\n")
        sys.stdout.flush()


def _unsupported_input(prompt=""):
    raise RuntimeError("input() is not supported in the JetaProg console; pass values directly")


def _repl_exit(code=None):
    raise SystemExit(code)


def _emit(obj):
    sys.__stdout__.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.__stdout__.flush()


def _execute_source(src):
    tree = ast.parse(src, "<console>", mode="exec")
    if tree.body and isinstance(tree.body[-1], ast.Expr):
        head = ast.Module(body=tree.body[:-1], type_ignores=[])
        if head.body:
            exec(compile(head, "<console>", "exec"), NAMESPACE)
        value = eval(compile(ast.Expression(tree.body[-1].value), "<console>", "eval"), NAMESPACE)
        sys.displayhook(value)
    else:
        exec(compile(tree, "<console>", "exec"), NAMESPACE)


def main():
    NAMESPACE["input"] = _unsupported_input
    NAMESPACE["exit"] = _repl_exit
    NAMESPACE["quit"] = _repl_exit
    sys.displayhook = _displayhook
    _emit({"type": "ready", "python": sys.version.split()[0]})
    while True:
        raw = sys.stdin.readline()
        if not raw:
            break
        raw = raw.strip()
        if not raw:
            continue
        try:
            msg = json.loads(raw)
        except Exception:
            continue
        if msg.get("type") == "exit":
            break
        src = msg.get("code", "")
        out = io.StringIO()
        err = io.StringIO()
        incomplete = False
        try:
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                _execute_source(src)
        except SystemExit:
            err.write("[SystemExit ignored in console]\n")
        except SyntaxError as exc:
            err.write("".join(traceback.format_exception_only(type(exc), exc)).strip() + "\n")
            incomplete = bool(exc.msg and ("indented block" in exc.msg or "EOF" in exc.msg or "unterminated" in exc.msg))
        except BaseException as exc:
            try:
                err.write("".join(traceback.format_exception(type(exc), exc, exc.__traceback__)[-8:]).strip() + "\n")
            except Exception:
                err.write("Console error: " + repr(exc) + "\n")
        _emit({
            "type": "result",
            "stdout": out.getvalue(),
            "stderr": err.getvalue(),
            "incomplete": incomplete,
        })


if __name__ == "__main__":
    main()
    """.trimIndent()

internal sealed interface PythonReplEvent {
    data class Ready(
        val version: String,
    ) : PythonReplEvent

    data class Reply(
        val entryId: String,
        val stdout: String,
        val stderr: String,
        val incomplete: Boolean,
    ) : PythonReplEvent

    data class Stderr(
        val text: String,
    ) : PythonReplEvent

    data class Closed(
        val exitCode: Int,
    ) : PythonReplEvent
}

/**
 * Persistent interactive Python REPL session over a line-delimited JSON protocol.
 * Each submitted code snippet gets exactly one reply matched FIFO to its entry ID.
 */
internal class PythonReplSession(
    private val executor: ProcessExecutor = JvmProcessExecutor(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val pendingLock = Any()
    private val pendingIds = ArrayDeque<String>()
    private var readerJob: Job? = null

    @Volatile
    private var process: RunningProcess? = null

    @Volatile
    private var running = false

    private val _events =
        MutableSharedFlow<PythonReplEvent>(
            extraBufferCapacity = 512,
            onBufferOverflow = BufferOverflow.SUSPEND,
        )
    val events: SharedFlow<PythonReplEvent> = _events

    val isRunning: Boolean
        get() = running && process?.isAlive == true

    private val bridgeFile: File by lazy {
        val file =
            File(System.getProperty("java.io.tmpdir"), "jetaprog-repl-bridge-${ProcessHandle.current().pid()}.py")
        file.writeText(PYTHON_REPL_BRIDGE_SCRIPT)
        file.deleteOnExit()
        file
    }

    suspend fun start(
        pythonExe: String,
        root: String,
    ) {
        stop()
        val proc =
            executor
                .start(
                    ProcessConfig(
                        command = listOf(pythonExe, "-u", bridgeFile.absolutePath),
                        workingDirectory = root,
                        environment = pythonToolEnvironment(pythonExe, root),
                        redirectErrorStream = true,
                        killDescendants = true,
                    ),
                ).getOrElse { throw IllegalStateException(it.message ?: "Could not start Python console", it) }
        process = proc
        running = true

        readerJob =
            scope.launch {
                val stdout = proc.inputStream
                if (stdout == null) {
                    running = false
                    _events.emit(PythonReplEvent.Closed(-1))
                    return@launch
                }
                try {
                    stdout.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (running) {
                            val line = reader.readLine() ?: break
                            if (line.trimStart().startsWith("{")) {
                                handleProtocolLine(line)
                            } else if (line.isNotBlank()) {
                                _events.emit(PythonReplEvent.Stderr(line + "\n"))
                            }
                        }
                    }
                } catch (_: IOException) {
                    // Stream closed on stop/restart.
                } finally {
                    if (running) {
                        running = false
                        _events.emit(PythonReplEvent.Closed(0))
                    }
                }
            }
    }

    private suspend fun handleProtocolLine(line: String) {
        val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "ready" -> {
                _events.emit(PythonReplEvent.Ready(obj["python"]?.jsonPrimitive?.contentOrNull.orEmpty()))
            }

            "result" -> {
                val entryId = synchronized(pendingLock) { if (pendingIds.isEmpty()) null else pendingIds.removeFirst() }
                if (entryId != null) {
                    _events.emit(
                        PythonReplEvent.Reply(
                            entryId = entryId,
                            stdout = obj["stdout"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            stderr = obj["stderr"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            incomplete = obj["incomplete"]?.jsonPrimitive?.contentOrNull.toBoolean(),
                        ),
                    )
                }
            }

            else -> {
                return
            }
        }
    }

    suspend fun execute(
        entryId: String,
        code: String,
    ) {
        val proc = process
        if (!isRunning || proc == null) {
            _events.emit(PythonReplEvent.Reply(entryId, "", "Python console is not running.", false))
            return
        }
        val line = buildJsonObject { put("code", code) }.toString()
        synchronized(pendingLock) { pendingIds.addLast(entryId) }
        try {
            proc.writeStdin(line + "\n")
        } catch (error: Exception) {
            synchronized(pendingLock) { pendingIds.remove(entryId) }
            _events.emit(PythonReplEvent.Reply(entryId, "", error.message ?: "Could not send code to console", false))
        }
    }

    fun stop() {
        running = false
        synchronized(pendingLock) { pendingIds.clear() }
        process?.kill()
        process = null
        readerJob?.cancel()
        readerJob = null
    }

    fun close() {
        stop()
        scope.cancel()
    }
}
