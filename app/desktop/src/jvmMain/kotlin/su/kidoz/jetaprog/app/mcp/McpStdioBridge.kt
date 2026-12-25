package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.mcp.server.protocol.MCP_PROTOCOL_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import java.io.BufferedReader
import java.io.File
import java.io.PrintWriter
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

internal const val MCP_STDIO_FLAG = "--mcp-stdio"
private const val MAX_IN_FLIGHT = 12
private val localEndpoint = Regex("http://127[.]0[.]0[.]1:[0-9]{1,5}/mcp")

/** Never start the desktop UI, load workspace configuration, or log credentials in bridge mode. */
internal fun runMcpBridge(project: String) {
    val config = projectUserData(project).resolve("mcp.json")
    val output = PrintWriter(System.out, true, Charsets.UTF_8)
    val input = System.`in`.bufferedReader(Charsets.UTF_8)
    val client =
        HttpClient
            .newBuilder()
            .proxy(
                HttpClient.Builder.NO_PROXY,
            ).connectTimeout(Duration.ofSeconds(3))
            .build()
    try {
        McpStdioBridge(config, client).serve(input, output)
    } finally {
        client.shutdownNow()
    }
}

/** Forward independent JSON-RPC requests so a subscription or pending approval cannot block discovery. */
internal class McpStdioBridge(
    private val config: File,
    private val client: HttpClient,
) {
    private val pending = ConcurrentHashMap<JsonElement, Job>()

    fun serve(
        input: BufferedReader,
        output: PrintWriter,
    ) = runBlocking {
        try {
            while (true) {
                val line = input.readLine() ?: break
                val request =
                    try {
                        Json.parseToJsonElement(line).jsonObject
                    } catch (_: IllegalArgumentException) {
                        output.println(errorReply(JsonNull, -32700, "Invalid JSON-RPC message"))
                        continue
                    }
                val params = request["params"] as? JsonObject
                if (request["method"] == JsonPrimitive("notifications/cancelled")) {
                    params?.get("requestId")?.let { pending.remove(it)?.cancel() }
                    continue
                }
                // The embedded server is stateless and ignores client notifications.
                val id = request["id"] ?: continue
                if (pending.size >= MAX_IN_FLIGHT || pending.containsKey(id)) {
                    output.println(errorReply(id, -32600, "Too many pending requests or duplicate ID"))
                    continue
                }
                val job =
                    launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                        fun send(message: String) {
                            if (isActive) output.println(message)
                        }
                        try {
                            runInterruptible { forward(request, ::send) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            send(
                                errorReply(
                                    id,
                                    -32000,
                                    "JetaProg MCP unavailable. Open the project and check MCP Servers.",
                                ),
                            )
                        }
                    }
                pending[id] = job
                job.invokeOnCompletion { pending.remove(id, job) }
                job.start()
            }
        } finally {
            pending.values.forEach { it.cancel() }
        }
    }

    private fun forward(
        message: JsonObject,
        send: (String) -> Unit,
    ) {
        // Read both values from the same private snapshot on every call, including after an IDE restart.
        val path = config.toPath()
        require(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val entry =
            Json
                .parseToJsonElement(Files.readString(path))
                .jsonObject
                .getValue("mcpServers")
                .jsonObject
                .getValue("jetaprog")
                .jsonObject
        val endpoint = entry.getValue("url").jsonPrimitive.content
        require(localEndpoint.matches(endpoint))
        val auth =
            entry
                .getValue("headers")
                .jsonObject
                .getValue("Authorization")
                .jsonPrimitive.content
        require(auth.startsWith("Bearer "))
        val request =
            HttpRequest
                .newBuilder(URI(endpoint))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", auth)
                .protocolHeaders(message)
                .POST(HttpRequest.BodyPublishers.ofString(message.toString()))
                .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        response.body().bufferedReader(Charsets.UTF_8).use { body ->
            val type =
                response
                    .headers()
                    .firstValue("Content-Type")
                    .orElse("")
                    .substringBefore(';')
            when (type) {
                "text/event-stream" -> {
                    // JetaProg emits one JSON data line per subscription event and comment heartbeats.
                    body.forEachLine { if (it.startsWith("data: ")) send(it.removePrefix("data: ")) }
                }

                "application/json" -> {
                    send(Json.parseToJsonElement(body.readText()).jsonObject.toString())
                }

                else -> {
                    error("Unexpected MCP response")
                }
            }
        }
    }
}

private fun HttpRequest.Builder.protocolHeaders(message: JsonObject): HttpRequest.Builder {
    val params = message["params"] as? JsonObject
    val meta = params?.get("_meta") as? JsonObject
    val version = meta?.get("io.modelcontextprotocol/protocolVersion")?.jsonPrimitive?.content
    header("MCP-Protocol-Version", version ?: MCP_PROTOCOL_VERSION)
    if (version == MCP_REQUEST_VERSION) {
        val method = message.getValue("method").jsonPrimitive.content
        header("Mcp-Method", method)
        val name =
            when (method) {
                "tools/call", "prompts/get" -> params["name"]
                "resources/read" -> params["uri"]
                else -> null
            }
        if (name != null) {
            val encoded = Base64.getEncoder().encodeToString(name.jsonPrimitive.content.encodeToByteArray())
            header("Mcp-Name", "=?base64?$encoded?=")
        }
    }
    return this
}

private fun errorReply(
    id: JsonElement,
    code: Int,
    message: String,
): String =
    buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("error") {
            put("code", code)
            put("message", message)
        }
    }.toString()
