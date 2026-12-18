package su.kidoz.jetaprog.mcp.server.transport

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.McpErrorCodes
import java.net.BindException
import java.util.ArrayDeque

private const val STOP_GRACE_MILLIS = 500L
private const val STOP_TIMEOUT_MILLIS = 1500L
private const val RATE_WINDOW_MILLIS = 60_000L

/**
 * JVM default transport: an MCP **Streamable HTTP** endpoint (a single `POST /mcp`
 * that accepts a JSON-RPC message and returns the JSON-RPC response). Bound to
 * loopback only. Compatible with MCP clients configured with `"type": "http"`.
 */
public actual fun createMcpTransport(config: McpServerConfig): McpTransport? {
    if (!config.transports.sse.enabled) return null
    val rateLimit =
        config.security.rateLimiting
            .takeIf { it.enabled }
            ?.requestsPerMinute
    return HttpMcpTransport(
        host = LOOPBACK_HOST,
        port = config.transports.sse.port,
        authToken =
            if (config.security.authenticationEnabled) {
                requireNotNull(
                    config.security.authToken?.takeIf { it.isNotBlank() },
                ) { "Missing MCP authentication token" }
            } else {
                null
            },
        maxRequestsPerMinute = rateLimit,
    )
}

private const val LOOPBACK_HOST = "127.0.0.1"

/**
 * Serves the MCP server over HTTP on [host]:[port] at `/mcp`.
 *
 * @param authToken When set, every request must carry `Authorization: Bearer <token>`.
 *   Loopback binding alone does not isolate the endpoint from other local processes.
 * @param maxRequestsPerMinute When set, requests above this count in a rolling minute
 *   receive HTTP 429. Null disables the limit.
 */
public class HttpMcpTransport(
    private val host: String,
    private val port: Int,
    private val authToken: String? = null,
    private val maxRequestsPerMinute: Int? = null,
) : McpTransport {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private var server: EmbeddedServer<*, *>? = null
    private val requestTimes = ArrayDeque<Long>()
    private val rateLock = Any()

    private var boundPort = port
    override val endpointDescription: String get() = "http://$host:$boundPort/mcp"

    override suspend fun start(handler: suspend (JsonObject) -> JsonObject?) {
        if (server != null) return
        val candidate =
            createServer {
                routing {
                    get("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }
                    post("/mcp") {
                        // A browser-issued request carries Origin; genuine MCP clients do
                        // not. Rejecting it blocks DNS-rebinding attacks on the local port.
                        if (call.request.headers["Origin"] != null) {
                            call.respond(HttpStatusCode.Forbidden)
                            return@post
                        }
                        if (!tryAcquire()) {
                            call.respond(HttpStatusCode.TooManyRequests)
                            return@post
                        }
                        if (!call.isAuthorized()) {
                            call.respond(HttpStatusCode.Unauthorized)
                            return@post
                        }
                        call.serve(handler)
                    }
                }
            }
        try {
            candidate.start(wait = false)
            if (port == 0) {
                boundPort =
                    candidate.engine
                        .resolvedConnectors()
                        .single()
                        .port
            }
            server = candidate
        } catch (failure: Exception) {
            candidate.stop(STOP_GRACE_MILLIS, STOP_TIMEOUT_MILLIS)
            throw failure
        }
    }

    private suspend fun ApplicationCall.serve(handler: suspend (JsonObject) -> JsonObject?) {
        val request =
            try {
                json.parseToJsonElement(receiveText()) as? JsonObject
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                null
            }
        if (request == null) {
            respond(HttpStatusCode.BadRequest)
            return
        }
        val headers = this.request.headers
        val error = request.metadataError(headers)
        val modern = headers[VERSION_HEADER] == MCP_REQUEST_VERSION
        val response = error ?: handler(request)
        if (response == null) {
            respond(HttpStatusCode.Accepted)
            return
        }
        val code = ((response["error"] as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
        val status =
            when {
                error != null -> HttpStatusCode.BadRequest
                modern && code == McpErrorCodes.METHOD_NOT_FOUND -> HttpStatusCode.NotFound
                else -> HttpStatusCode.OK
            }
        respondText(response.toString(), ContentType.Application.Json, status)
    }

    private fun createServer(routes: suspend Application.() -> Unit): EmbeddedServer<*, *> {
        val config =
            serverConfig {
                // CIO also rethrows the bind failure in its independent server job.
                // start() already delivers that failure to the project opener.
                parentCoroutineContext =
                    CoroutineExceptionHandler { _, failure ->
                        if (failure !is BindException) environment.log.error("MCP server failed", failure)
                    }
                module(routes)
            }
        return embeddedServer(CIO, config) {
            connector {
                this.host = this@HttpMcpTransport.host
                this.port = this@HttpMcpTransport.port
            }
        }
    }

    override suspend fun stop() {
        server?.stop(STOP_GRACE_MILLIS, STOP_TIMEOUT_MILLIS)
        server = null
    }

    private fun ApplicationCall.isAuthorized(): Boolean {
        val expected = authToken ?: return true
        val presented =
            request.headers["Authorization"]
                ?.takeIf {
                    it.startsWith(
                        "Bearer ",
                    )
                }?.removePrefix("Bearer ")
                ?.trim()
        return presented == expected
    }

    private fun tryAcquire(): Boolean {
        val limit = maxRequestsPerMinute ?: return true
        if (limit <= 0) return false
        val now = System.currentTimeMillis()
        synchronized(rateLock) {
            val cutoff = now - RATE_WINDOW_MILLIS
            while (requestTimes.isNotEmpty() && requestTimes.first() <= cutoff) {
                requestTimes.removeFirst()
            }
            if (requestTimes.size >= limit) return false
            requestTimes.addLast(now)
            return true
        }
    }
}
