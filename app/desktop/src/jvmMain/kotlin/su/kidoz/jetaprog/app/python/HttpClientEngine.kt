package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.IOException

private val HTTP_EXEC_SCRIPT =
    """
import json
import sys
import time
import urllib.error
import urllib.request

req = json.loads(sys.stdin.read() or "{}")
url = req.get("url", "")
method = req.get("method", "GET").upper()
headers = dict(req.get("headers") or {})
body_text = req.get("body") or ""
data = body_text.encode("utf-8") if body_text else None
if data is not None and not any(k.lower() == "content-type" for k in headers):
    headers["Content-Type"] = "application/json"
timeout = float(req.get("timeout", 30))
t0 = time.perf_counter()
opener = urllib.request.build_opener()
try:
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    with opener.open(request, timeout=timeout) as resp:
        raw = resp.read(2000000)
        elapsed = int((time.perf_counter() - t0) * 1000)
        out = {
            "status": int(resp.status),
            "reason": str(getattr(resp, "reason", "") or ""),
            "headers": {k: v for k, v in resp.headers.items()},
            "body": raw.decode("utf-8", errors="replace"),
            "elapsed_ms": elapsed,
        }
except urllib.error.HTTPError as e:
    raw = e.read(2000000)
    elapsed = int((time.perf_counter() - t0) * 1000)
    out = {
        "status": int(e.code),
        "reason": str(e.reason or ""),
        "headers": {k: v for k, v in e.headers.items()} if e.headers else {},
        "body": raw.decode("utf-8", errors="replace"),
        "elapsed_ms": elapsed,
    }
except Exception as exc:
    out = {"error": type(exc).__name__ + ": " + str(exc)}
sys.stdout.write(json.dumps(out, ensure_ascii=False))
    """.trimIndent()

/** Executes HTTP requests through Python stdlib urllib inside the project environment. */
internal class HttpClientEngine(
    private val executor: ProcessExecutor,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun send(
        pythonExe: String,
        root: String,
        spec: HttpRequestSpec,
        timeoutSeconds: Int = 30,
    ): Result<HttpResponseData> =
        withContext(Dispatchers.IO) {
            val payload =
                buildJsonObject {
                    put("url", spec.url)
                    put("method", spec.method.uppercase())
                    put("body", spec.body)
                    put("timeout", timeoutSeconds)
                    put("headers", buildJsonObject { spec.headers.forEach { (k, v) -> put(k, v) } })
                }
            val requestJson = json.encodeToString(JsonObject.serializer(), payload)
            val result =
                executor
                    .executeRaw(
                        ProcessConfig(
                            command = listOf(pythonExe, "-u", "-c", HTTP_EXEC_SCRIPT),
                            workingDirectory = root,
                            environment = pythonToolEnvironment(pythonExe, root),
                            timeoutMillis = (timeoutSeconds + 15) * 1000L,
                            standardInput = requestJson,
                        ),
                    ).getOrElse {
                        return@withContext Result.failure(
                            IOException(it.message ?: "HTTP process failed", it),
                        )
                    }

            val rootObj =
                runCatching { json.parseToJsonElement(result.stdout).jsonObject }.getOrElse {
                    return@withContext Result.failure(
                        IOException("Invalid HTTP engine output: ${result.stderr.ifBlank { result.stdout }.take(500)}"),
                    )
                }
            val errorMsg = rootObj["error"]?.jsonPrimitive?.contentOrNull
            if (errorMsg != null) {
                return@withContext Result.failure(IOException(errorMsg))
            }
            val status = rootObj["status"]?.jsonPrimitive?.intOrNull ?: -1
            val reason = rootObj["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val body = rootObj["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val elapsed = rootObj["elapsed_ms"]?.jsonPrimitive?.longOrNull ?: 0L
            val responseHeaders = linkedMapOf<String, String>()
            (rootObj["headers"] as? JsonObject)?.forEach { (k, v) ->
                responseHeaders[k] = v.jsonPrimitive.contentOrNull.orEmpty()
            }
            Result.success(HttpResponseData(status, reason, responseHeaders, body, elapsed))
        }
}
