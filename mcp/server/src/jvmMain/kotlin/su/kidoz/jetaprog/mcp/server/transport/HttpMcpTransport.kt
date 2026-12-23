package su.kidoz.jetaprog.mcp.server.transport

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.HttpRequestLifecycle
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.readBuffer
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import su.kidoz.jetaprog.mcp.server.McpDiagnostics
import su.kidoz.jetaprog.mcp.server.McpRequest
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.RequestLimits
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.McpDispatcher
import su.kidoz.jetaprog.mcp.server.protocol.McpErrorCodes
import su.kidoz.jetaprog.mcp.server.protocol.Subscription
import java.net.BindException
import java.util.ArrayDeque
import kotlin.time.TimeSource

private const val STOP_GRACE_MILLIS = 500L
private const val STOP_TIMEOUT_MILLIS = 1500L
private const val RATE_WINDOW_MILLIS = 60_000L

/**
 * JVM default transport: an MCP **Streamable HTTP** endpoint (a single `POST /mcp`
 * that accepts a JSON-RPC message and returns the JSON-RPC response). Bound to
 * loopback only. Compatible with MCP clients configured with `"type": "http"`.
 */
public actual fun createMcpTransport(
    config: McpServerConfig,
    diagnostics: McpDiagnostics,
    dispatcher: McpDispatcher?,
): McpTransport? {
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
        diagnostics = diagnostics,
        limits = config.security.limits,
        dispatcher = dispatcher,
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
    private val diagnostics: McpDiagnostics = McpDiagnostics(),
    private val limits: RequestLimits = RequestLimits(),
    private val dispatcher: McpDispatcher? = null,
) : McpTransport {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private var server: EmbeddedServer<*, *>? = null
    private val requestTimes = ArrayDeque<Long>()
    private val rateLock = Any()
    private val streams = ActiveRequests(4)
    private val active = ActiveRequests(limits.maxConcurrent)

    private var boundPort = port
    override val endpointDescription: String get() = "http://$host:$boundPort/mcp"

    override suspend fun start(handler: suspend (JsonObject) -> JsonObject?) {
        if (server != null) return
        val candidate =
            createServer {
                install(HttpRequestLifecycle) { cancelCallOnClose = true }
                routing {
                    get("/mcp") { call.exchange { Response("GET", HttpStatusCode.MethodNotAllowed) } }
                    post("/mcp") { call.exchange { call.serve(handler) } }
                }
            }
        try {
            streams.open()
            active.open()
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

    private class Response(
        val operation: String,
        val status: HttpStatusCode,
        val body: ByteArray? = null,
        val code: Int? = null,
        val toolError: Boolean = false,
        val subscription: Subscription? = null,
    )

    private suspend fun ApplicationCall.exchange(dispatch: suspend () -> Response) {
        val start = TimeSource.Monotonic.markNow()
        val response =
            try {
                dispatch()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Response("POST", HttpStatusCode.InternalServerError)
            }
        if (response.subscription != null) {
            val served =
                streams.run {
                    respondBytesWriter(contentType = ContentType.Text.EventStream) {
                        response.subscription.listen { event ->
                            writeStringUtf8(event)
                            flush()
                        }
                    }
                }
            if (served == null) respond(HttpStatusCode.ServiceUnavailable)
            return
        }
        diagnostics.record(
            McpRequest(
                completedAt = System.currentTimeMillis(),
                operation = response.operation,
                durationMillis = start.elapsedNow().inWholeMilliseconds,
                responseBytes = response.body?.size ?: 0,
                status = response.status.value,
                errorCode = response.code,
                toolError = response.toolError,
            ),
        )
        if (response.body == null) {
            respond(response.status)
        } else {
            respondBytes(response.body, ContentType.Application.Json, response.status)
        }
    }

    private suspend fun ApplicationCall.serve(handler: suspend (JsonObject) -> JsonObject?): Response {
        // Reject browser origins before reading any untrusted payload.
        if (request.headers["Origin"] != null) return Response("POST", HttpStatusCode.Forbidden)
        if (!isAuthorized()) return Response("POST", HttpStatusCode.Unauthorized)
        if (!tryAcquire()) {
            response.headers.append("Retry-After", (RATE_WINDOW_MILLIS / 1000).toString())
            return Response("POST", HttpStatusCode.TooManyRequests)
        }
        val declared = request.headers["Content-Length"]?.toLongOrNull()
        if (declared != null && declared > limits.maxBodyBytes) return Response("POST", HttpStatusCode.PayloadTooLarge)
        return active.run { readAndDispatch(handler) } ?: Response("POST", HttpStatusCode.ServiceUnavailable)
    }

    private suspend fun ApplicationCall.readAndDispatch(handler: suspend (JsonObject) -> JsonObject?): Response {
        val bytes =
            withTimeoutOrNull(limits.readMillis) {
                receiveChannel().readBuffer(limits.maxBodyBytes.toLong() + 1).readByteArray()
            } ?: return Response("POST", HttpStatusCode.RequestTimeout)
        if (bytes.size > limits.maxBodyBytes) return Response("POST", HttpStatusCode.PayloadTooLarge)
        val request =
            try {
                json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: java.nio.charset.CharacterCodingException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        if (request == null) return Response("POST", HttpStatusCode.BadRequest)
        val operation = diagnostics.operation(request)
        val headers = this.request.headers
        val error = request.metadataError(headers)
        val modern = headers[VERSION_HEADER] == MCP_REQUEST_VERSION
        if (error != null) return encode(operation, error, HttpStatusCode.BadRequest)
        if (modern && operation == "subscriptions/listen") {
            dispatcher?.subscriptions(request)?.let { return Response(operation, HttpStatusCode.OK, subscription = it) }
        }
        return withTimeoutOrNull(limits.executionMillis) {
            val response = handler(request)
            currentCoroutineContext().ensureActive()
            encode(operation, response, modern = modern)
        } ?: Response(operation, HttpStatusCode.GatewayTimeout)
    }

    private fun encode(
        operation: String,
        response: JsonObject?,
        defaultStatus: HttpStatusCode = HttpStatusCode.OK,
        modern: Boolean = false,
    ): Response {
        if (response == null) return Response(operation, HttpStatusCode.Accepted)
        val code = ((response["error"] as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
        val status =
            when {
                modern && code == McpErrorCodes.METHOD_NOT_FOUND -> HttpStatusCode.NotFound
                else -> defaultStatus
            }
        val result = response["result"] as? JsonObject
        val failed = (result?.get("isError") as? JsonPrimitive)?.booleanOrNull == true
        return Response(operation, status, response.toString().encodeToByteArray(), code, failed)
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
        streams.close()
        active.close()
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
        return presented != null &&
            java.security.MessageDigest.isEqual(expected.encodeToByteArray(), presented.encodeToByteArray())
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
