package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val NOTEBOOK_BRIDGE_SCRIPT =
    """
import ast
import base64
import contextlib
import io
import json
import sys
import traceback

NS = {"__name__": "__main__", "__doc__": None}


def _emit(obj):
    sys.__stdout__.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.__stdout__.flush()


def _capture_matplotlib():
    outputs = []
    plt = sys.modules.get("matplotlib.pyplot")
    if plt is None:
        return outputs
    try:
        for num in list(plt.get_fignums()):
            fig = plt.figure(num)
            buf = io.BytesIO()
            fig.savefig(buf, format="png", dpi=100)
            outputs.append({"kind": "png", "data": base64.b64encode(buf.getvalue()).decode("ascii")})
            plt.close(fig)
    except Exception as exc:
        outputs.append({"kind": "error", "text": "Plot capture failed: " + repr(exc)})
    return outputs


def _run_cell(src):
    outputs = []
    value = None
    has_value = False
    try:
        tree = ast.parse(src, "<cell>", mode="exec")
        if tree.body and isinstance(tree.body[-1], ast.Expr):
            head = ast.Module(body=tree.body[:-1], type_ignores=[])
            if head.body:
                exec(compile(head, "<cell>", "exec"), NS)
            value = eval(compile(ast.Expression(tree.body[-1].value), "<cell>", "eval"), NS)
            has_value = value is not None
        else:
            exec(compile(tree, "<cell>", "exec"), NS)
    except SystemExit:
        pass
    except BaseException as exc:
        tb = "".join(traceback.format_exception(type(exc), exc, exc.__traceback__)[-12:]).strip() + "\n"
        outputs.append({"kind": "error", "text": tb})
        return outputs

    if has_value:
        try:
            if hasattr(value, "_repr_html_"):
                html = value._repr_html_()
                if html:
                    outputs.append({"kind": "html", "text": str(html)})
            elif hasattr(value, "_repr_png_"):
                png = value._repr_png_()
                if isinstance(png, bytes):
                    outputs.append({"kind": "png", "data": base64.b64encode(png).decode("ascii")})
                elif isinstance(png, str) and png:
                    outputs.append({"kind": "png", "data": png.replace("\n", "")})
            else:
                outputs.append({"kind": "result", "text": repr(value)})
        except Exception:
            outputs.append({"kind": "result", "text": repr(value)})

    outputs.extend(_capture_matplotlib())
    return outputs


def main():
    _emit({"type": "ready"})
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
        req_id = msg.get("id", "")
        src = msg.get("code", "")
        out = io.StringIO()
        err = io.StringIO()
        captured = []
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            captured = _run_cell(src)
        items = []
        if out.getvalue():
            items.append({"kind": "stdout", "text": out.getvalue()})
        if err.getvalue():
            items.append({"kind": "stderr", "text": err.getvalue()})
        items.extend(captured)
        _emit({"type": "cell_result", "id": req_id, "outputs": items})


if __name__ == "__main__":
    main()
    """.trimIndent()

/** Persistent notebook kernel process executing code cells in a shared namespace. */
internal class NotebookKernelSession(
    private val executor: ProcessExecutor = JvmProcessExecutor(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val pending = ConcurrentHashMap<String, CompletableDeferred<List<NotebookOutput>>>()
    private var readerJob: Job? = null

    @Volatile
    private var process: RunningProcess? = null

    @Volatile
    private var running = false

    var onKernelClosed: (() -> Unit)? = null

    val isRunning: Boolean
        get() = running && process?.isAlive == true

    private val bridgeFile: File by lazy {
        val file = File(System.getProperty("java.io.tmpdir"), "jetaprog-nb-bridge-${ProcessHandle.current().pid()}.py")
        file.writeText(NOTEBOOK_BRIDGE_SCRIPT)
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
                        environment = pythonToolEnvironment(pythonExe, root) + mapOf("MPLBACKEND" to "Agg"),
                        redirectErrorStream = true,
                        killDescendants = true,
                    ),
                ).getOrElse { throw IllegalStateException(it.message ?: "Could not start notebook kernel", it) }
        process = proc
        running = true

        readerJob =
            scope.launch {
                val stdout = proc.inputStream
                if (stdout == null) {
                    running = false
                    failAllPending("Notebook kernel stream unavailable")
                    return@launch
                }
                try {
                    stdout.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (running) {
                            val line = reader.readLine() ?: break
                            if (!line.trimStart().startsWith("{")) continue
                            val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                            if (obj["type"]?.jsonPrimitive?.contentOrNull != "cell_result") continue
                            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: continue
                            val deferred = pending.remove(id)
                            deferred?.complete(parseKernelOutputs(obj["outputs"] as? JsonArray))
                        }
                    }
                } catch (_: IOException) {
                    // Process terminated.
                } finally {
                    if (running) {
                        running = false
                        failAllPending("Notebook kernel exited")
                        onKernelClosed?.invoke()
                    }
                }
            }
    }

    suspend fun execute(
        code: String,
        timeoutMs: Long = 60_000L,
    ): List<NotebookOutput> {
        val proc = process
        if (!isRunning || proc == null) {
            return listOf(NotebookOutput(NotebookOutputKind.Error, text = "Notebook kernel is not running."))
        }
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<List<NotebookOutput>>()
        pending[id] = deferred
        val request =
            buildJsonObject {
                put("id", id)
                put("code", code)
            }.toString()
        return try {
            proc.writeStdin(request + "\n")
            withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: run {
                    pending.remove(id)
                    listOf(
                        NotebookOutput(
                            NotebookOutputKind.Error,
                            text = "Cell execution timed out after ${timeoutMs / 1000}s.",
                        ),
                    )
                }
        } catch (error: Exception) {
            pending.remove(id)
            listOf(NotebookOutput(NotebookOutputKind.Error, text = error.message ?: "Kernel execution failed"))
        }
    }

    fun stop() {
        running = false
        process?.kill()
        process = null
        readerJob?.cancel()
        readerJob = null
        failAllPending("Kernel stopped")
    }

    fun close() {
        stop()
        scope.cancel()
    }

    private fun failAllPending(message: String) {
        val output = listOf(NotebookOutput(NotebookOutputKind.Error, text = message))
        pending.values.forEach { it.complete(output) }
        pending.clear()
    }

    private fun parseKernelOutputs(array: JsonArray?): List<NotebookOutput> {
        if (array == null) return emptyList()
        return array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
                "stdout" -> {
                    NotebookOutput(
                        NotebookOutputKind.Stdout,
                        text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }

                "stderr" -> {
                    NotebookOutput(
                        NotebookOutputKind.Stderr,
                        text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }

                "result" -> {
                    NotebookOutput(
                        NotebookOutputKind.Result,
                        text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }

                "error" -> {
                    NotebookOutput(
                        NotebookOutputKind.Error,
                        text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }

                "png" -> {
                    NotebookOutput(NotebookOutputKind.Png, pngBase64 = obj["data"]?.jsonPrimitive?.contentOrNull)
                }

                "html" -> {
                    NotebookOutput(
                        NotebookOutputKind.Html,
                        text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }

                else -> {
                    null
                }
            }
        }
    }
}
