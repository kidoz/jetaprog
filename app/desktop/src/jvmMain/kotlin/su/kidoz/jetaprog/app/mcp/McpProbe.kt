package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.protocol.MCP_PROTOCOL_VERSION
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

private val timeout = Duration.ofSeconds(3)
private const val PING = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""

internal suspend fun EmbeddedMcpServer.testConnection(): String {
    val url = endpoint ?: return "Server unavailable. Retry the connection."
    val token = authToken ?: return "Missing authentication. Reopen the project."
    return runInterruptible(Dispatchers.IO) {
        try {
            val request =
                HttpRequest
                    .newBuilder(URI(url))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
                    .header("Authorization", "Bearer $token")
                    .POST(HttpRequest.BodyPublishers.ofString(PING))
                    .build()
            HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(timeout).build().use { client ->
                val response = client.send(request, HttpResponse.BodyHandlers.ofString())
                when (response.statusCode()) {
                    200 -> checkReply(response.body())
                    401 -> "Authentication failed. Reopen the project."
                    429 -> "Rate limit reached. Try again in a minute."
                    else -> "HTTP ${response.statusCode()}. Check the recent requests below."
                }
            }
        } catch (_: HttpTimeoutException) {
            "Ping timed out. Check the server and try again."
        } catch (_: IOException) {
            "Cannot reach the server. Reopen the project and try again."
        }
    }
}

private fun checkReply(body: String): String {
    val reply =
        try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    return if (
        reply?.get("jsonrpc") == JsonPrimitive("2.0") && reply["id"] == JsonPrimitive(1) &&
        reply["result"] is JsonObject && "error" !in reply
    ) {
        "Authenticated ping succeeded."
    } else {
        "Invalid MCP reply. Check the listening address."
    }
}
