package su.kidoz.jetaprog.app.python

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor

internal data class FastApiAppCandidate(
    val module: String,
    val objectName: String,
    val factory: Boolean,
    val filePath: String,
    val line: Int,
) {
    val displayLabel: String get() = "$module:$objectName" + if (factory) " (factory)" else ""
    val uvicornTarget: String get() = "$module:$objectName"
}

internal data class FastApiEndpointItem(
    val method: String,
    val path: String,
    val routePath: String,
    val filePath: String,
    val line: Int,
    val handler: String,
    val missingParams: List<String>,
)

internal class PythonAstRunner(
    private val processExecutor: ProcessExecutor,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val prettyJson = Json { prettyPrint = true }

    suspend fun scan(
        interpreter: String,
        rootDir: String,
    ): Pair<List<FastApiAppCandidate>, List<FastApiEndpointItem>> {
        val root = runScript(interpreter, listOf("scan", rootDir), workingDirectory = rootDir).jsonObject
        val apps =
            root["apps"]?.jsonArray.orEmpty().map { element ->
                val obj = element.jsonObject
                FastApiAppCandidate(
                    module = obj.str("module"),
                    objectName = obj.str("object"),
                    factory = obj["factory"]?.jsonPrimitive?.booleanOrNull ?: false,
                    filePath = obj.str("file"),
                    line = obj["line"]?.jsonPrimitive?.intOrNull ?: 1,
                )
            }
        val endpoints =
            root["routes"]?.jsonArray.orEmpty().map { element ->
                val obj = element.jsonObject
                FastApiEndpointItem(
                    method = obj.str("method"),
                    path = obj.str("path"),
                    routePath = obj.str("route_path"),
                    filePath = obj.str("file"),
                    line = obj["line"]?.jsonPrimitive?.intOrNull ?: 1,
                    handler = obj.str("handler"),
                    missingParams = obj["missing_params"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content },
                )
            }
        return apps to endpoints
    }

    suspend fun pydanticJsonSchema(
        interpreter: String,
        filePath: String,
        className: String,
        workingDirectory: String,
        extraPaths: List<String>,
        environment: Map<String, String>,
    ): String {
        val result =
            runScript(
                interpreter,
                listOf("json-schema", filePath, className, extraPaths.joinToString(java.io.File.pathSeparator)),
                workingDirectory = workingDirectory,
                environment = environment,
            ).jsonObject
        if (result["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(result.str("error").trim().takeLast(3000))
        }
        return prettyJson.encodeToString(
            JsonElement.serializer(),
            result["data"] ?: error("Missing schema in response"),
        )
    }

    suspend fun openApiSchema(
        interpreter: String,
        filePath: String,
        objectName: String,
        factory: Boolean,
        workingDirectory: String,
        extraPaths: List<String>,
        environment: Map<String, String>,
    ): String {
        val result =
            runScript(
                interpreter,
                listOf(
                    "openapi",
                    filePath,
                    objectName,
                    if (factory) "1" else "0",
                    extraPaths.joinToString(java.io.File.pathSeparator),
                ),
                workingDirectory = workingDirectory,
                environment = environment,
                timeoutMillis = 45_000L,
            ).jsonObject
        if (result["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(result.str("error").trim().takeLast(3000))
        }
        return prettyJson.encodeToString(
            JsonElement.serializer(),
            result["data"] ?: error("Missing schema in response"),
        )
    }

    suspend fun httpRequest(
        interpreter: String,
        method: String,
        url: String,
        body: String,
        workingDirectory: String,
    ): String {
        val result =
            runScript(
                interpreter,
                listOf("http", method, url, body),
                workingDirectory = workingDirectory,
                timeoutMillis = 20_000L,
            ).jsonObject
        val status = result["status"]?.jsonPrimitive?.intOrNull ?: 0
        val reason = result.str("reason")
        val responseBody = result.str("body")
        val formattedBody =
            runCatching {
                val parsed = json.parseToJsonElement(responseBody)
                prettyJson.encodeToString(JsonElement.serializer(), parsed)
            }.getOrDefault(responseBody)
        val statusLine = if (status > 0) "HTTP $status $reason" else "Connection failed: $reason"
        return "$statusLine\n\n${formattedBody.trim()}"
    }

    private suspend fun runScript(
        interpreter: String,
        args: List<String>,
        workingDirectory: String,
        environment: Map<String, String> = emptyMap(),
        timeoutMillis: Long = 30_000L,
    ): JsonElement {
        val env = environment + mapOf("PYTHONIOENCODING" to "utf-8", "PYTHONUTF8" to "1")
        val result =
            processExecutor
                .executeRaw(
                    ProcessConfig(
                        command = listOf(interpreter, "-") + args,
                        workingDirectory = workingDirectory,
                        environment = env,
                        timeoutMillis = timeoutMillis,
                        standardInput = PYTHON_AST_SCRIPT,
                    ),
                ).getOrThrow()
        require(result.exitCode == 0) {
            val detail =
                result.stderr
                    .ifBlank { result.stdout }
                    .trim()
                    .takeLast(2000)
            "Python helper failed (exit ${result.exitCode}): $detail"
        }
        return try {
            json.parseToJsonElement(result.stdout.trim())
        } catch (e: Exception) {
            throw IllegalStateException("Invalid helper output: ${result.stdout.take(300)} (${e.message})", e)
        }
    }

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.content.orEmpty()
}
