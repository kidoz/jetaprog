package su.kidoz.jetaprog.lsp.client.transport

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.lsp.protocol.JsonRpcError
import su.kidoz.jetaprog.lsp.protocol.JsonRpcMessage
import su.kidoz.jetaprog.lsp.protocol.JsonRpcNotification
import su.kidoz.jetaprog.lsp.protocol.JsonRpcRequest
import su.kidoz.jetaprog.lsp.protocol.JsonRpcResponse
import su.kidoz.jetaprog.platform.process.withResolvedExecutable
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets

private const val MAX_FRAME_BYTES = 64 * 1024 * 1024
private const val MAX_HEADER_BYTES = 8192
private val logger = KotlinLogging.logger {}

private val json =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

/**
 * Reads one message off the LSP wire format in [input]: a header block ended by an empty
 * line, then the body.
 *
 * `Content-Length` counts UTF-8 bytes, so the body is read as bytes and decoded only
 * afterwards. Reading it as that many characters overran the end of any message carrying
 * a multi-byte character (clangd's hover puts `→` before a return type) into the header
 * of the next frame, which desynchronised the stream.
 *
 * @return The message, or null when the stream ends before a message begins.
 * @throws IllegalStateException When the stream ends inside a message or the header
 *   block carries no `Content-Length`.
 */
internal fun readLspMessage(input: InputStream): JsonRpcMessage? {
    while (true) {
        val headers = readHeaders(input) ?: return null
        val length = headers["content-length"]?.toIntOrNull() ?: error("Missing Content-Length header")
        check(length in 0..MAX_FRAME_BYTES) { "Invalid LSP frame length: $length" }
        val body = input.readNBytes(length)
        check(body.size == length) { "Unexpected end of stream" }
        try {
            return parseMessage(String(body, StandardCharsets.UTF_8))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.warn { "Ignoring malformed LSP message (${failure::class.simpleName})" }
        }
    }
}

/**
 * Reads header lines up to the empty line that ends the block.
 *
 * @return The headers, or null when the stream ends before the block does.
 */
private fun readHeaders(input: InputStream): Map<String, String>? {
    val headers = mutableMapOf<String, String>()
    var size = 0
    while (true) {
        val line = readHeaderLine(input) ?: return null
        size += line.length + 2
        check(size <= MAX_HEADER_BYTES) { "Oversized LSP headers" }
        if (line.isEmpty()) return headers

        val colonIndex = line.indexOf(':')
        if (colonIndex > 0) {
            val key = line.substring(0, colonIndex).trim().lowercase()
            check(key != "content-length" || key !in headers) { "Duplicate Content-Length" }
            val value = line.substring(colonIndex + 1).trim()
            headers[key] = value
        }
    }
}

/**
 * Reads one header line without its terminator, a byte at a time so that nothing is
 * buffered past it; the body that follows must be read by its byte count.
 *
 * @return The line, or null at the end of the stream.
 */
private fun readHeaderLine(input: InputStream): String? {
    val line = ByteArrayOutputStream()
    while (true) {
        check(line.size() < MAX_HEADER_BYTES) { "Oversized LSP header" }
        val byte = input.read()
        when (byte) {
            -1 -> return null
            '\n'.code -> return line.toString(StandardCharsets.US_ASCII).removeSuffix("\r")
            else -> line.write(byte)
        }
    }
}

private fun parseMessage(content: String): JsonRpcMessage {
    val jsonElement = json.parseToJsonElement(content)
    val jsonObject = jsonElement.jsonObject

    return when {
        // Response (has id but no method)
        jsonObject.containsKey("id") && !jsonObject.containsKey("method") -> {
            val id = jsonObject.getValue("id").jsonPrimitive
            require(id.isString || id.intOrNull != null || id is JsonNull)
            val result = jsonObject["result"]
            val error =
                jsonObject["error"]?.let { errorJson ->
                    json.decodeFromJsonElement(JsonRpcError.serializer(), errorJson)
                }
            JsonRpcResponse(id, result, error)
        }

        // Request (has id and method)
        jsonObject.containsKey("id") && jsonObject.containsKey("method") -> {
            val id = jsonObject.getValue("id").jsonPrimitive
            require(id.isString || id.intOrNull != null)
            val method = jsonObject["method"]!!.jsonPrimitive.content
            val params = jsonObject["params"]
            JsonRpcRequest(id, method, params)
        }

        // Notification (has method but no id)
        jsonObject.containsKey("method") -> {
            val method = jsonObject["method"]!!.jsonPrimitive.content
            val params = jsonObject["params"]
            JsonRpcNotification(method, params)
        }

        else -> {
            throw IllegalArgumentException("Unknown message format: $content")
        }
    }
}

/**
 * Standard I/O transport for LSP communication via process stdin/stdout.
 */
public class StdioTransport(
    private val config: TransportConfig.Stdio,
) : LspTransport {
    /** OS identifier of this transport's live server, for project diagnostics. */
    public val processId: Long? get() = process?.takeIf { it.isAlive }?.pid()

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var input: BufferedInputStream? = null

    /**
     * Holds header, body and flush together: coroutines send concurrently, and two
     * interleaved frames reach the server as unparseable JSON.
     */
    private val writeMutex = Mutex()

    /** Why the server's output ended, or null while it is still being read. */
    @Volatile
    private var failure: Throwable? = null

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val incomingChannel = Channel<JsonRpcMessage>(Channel.UNLIMITED)

    override val isConnected: Boolean
        get() = failure == null && process?.isAlive == true

    override val incoming: Flow<JsonRpcMessage>
        get() = incomingChannel.receiveAsFlow()

    /**
     * Start the language server process.
     */
    public suspend fun start(): Unit =
        withContext(Dispatchers.IO) {
            logger.info { "Starting language server: ${config.command.joinToString(" ")}" }

            val processBuilder =
                ProcessBuilder(config.command.withResolvedExecutable(config.environment)).apply {
                    config.workingDirectory?.let { directory(File(it)) }
                    environment().putAll(config.environment)
                    redirectErrorStream(false)
                }

            process = processBuilder.start()

            // The body of a frame is read by its byte count, so stdout stays a byte stream.
            input = BufferedInputStream(process!!.inputStream)
            writer =
                BufferedWriter(
                    OutputStreamWriter(process!!.outputStream, StandardCharsets.UTF_8),
                )

            // Start reading messages
            scope.launch {
                readMessages()
            }

            // Log stderr
            scope.launch {
                BufferedReader(
                    InputStreamReader(process!!.errorStream, StandardCharsets.UTF_8),
                ).use { errorReader ->
                    var line: String?
                    while (errorReader.readLine().also { line = it } != null && isActive) {
                        logServerLog(line.orEmpty())
                    }
                }
            }

            logger.info { "Language server started" }
        }

    /**
     * Pumps messages into [incomingChannel] until the server's output ends.
     *
     * A framing error used to end this loop while the process stayed alive, and nothing
     * told the client: every request afterwards waited out its timeout. The cause now
     * ends the channel as well, so the client releases those requests at once.
     */
    private suspend fun readMessages() {
        withContext(Dispatchers.IO) {
            try {
                while (isActive && process?.isAlive == true) {
                    val message = readMessage() ?: break
                    incomingChannel.send(message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // close() tears the stream down under the reader; that is not a failure.
                if (!isActive) return@withContext
                logger.error(e) { "Error reading LSP message" }
                endInput(e)
                return@withContext
            }

            // The output ended with no error: the server exited, which is routine after
            // stop() asks it to and may beat the scope being cancelled.
            if (isActive) {
                logger.debug { "Language server closed its output" }
                endInput(IllegalStateException("Language server closed its output"))
            }
        }
    }

    private fun readMessage(): JsonRpcMessage? {
        val input = input ?: return null
        return readLspMessage(input)
    }

    /** Records why the output ended and hands the cause to the client through the channel. */
    private fun endInput(cause: Throwable) {
        if (failure == null) failure = cause
        incomingChannel.close(cause)
    }

    override suspend fun send(message: JsonRpcMessage): Unit =
        withContext(Dispatchers.IO) {
            val writer = writer ?: throw IllegalStateException("Transport not started")
            failure?.let { throw IllegalStateException("Language server connection is down", it) }

            val content = encodeMessage(message)
            logger.debug { "Sending: $content" }

            val bytes = content.toByteArray(StandardCharsets.UTF_8)
            val header = "Content-Length: ${bytes.size}\r\n\r\n"

            writeMutex.withLock {
                writer.write(header)
                writer.write(content)
                writer.flush()
            }
        }

    private fun encodeMessage(message: JsonRpcMessage): String {
        val obj =
            when (message) {
                is JsonRpcRequest -> {
                    JsonObject(
                        buildMap {
                            put("jsonrpc", JsonPrimitive("2.0"))
                            put("id", message.id)
                            put("method", JsonPrimitive(message.method))
                            message.params?.let { put("params", it) }
                        },
                    )
                }

                is JsonRpcResponse -> {
                    JsonObject(
                        buildMap {
                            put("jsonrpc", JsonPrimitive("2.0"))
                            put("id", message.id)
                            message.result?.let { put("result", it) }
                            message.error?.let { errorObj ->
                                put(
                                    "error",
                                    json.encodeToJsonElement(
                                        JsonRpcError.serializer(),
                                        errorObj,
                                    ),
                                )
                            }
                        },
                    )
                }

                is JsonRpcNotification -> {
                    JsonObject(
                        buildMap {
                            put("jsonrpc", JsonPrimitive("2.0"))
                            put("method", JsonPrimitive(message.method))
                            message.params?.let { put("params", it) }
                        },
                    )
                }
            }
        return json.encodeToString(JsonElement.serializer(), obj)
    }

    override suspend fun close() {
        logger.info { "Closing language server transport" }
        scope.cancel()
        incomingChannel.close()

        withContext(Dispatchers.IO) {
            try {
                // Stop the server before closing streams whose readers can be blocked on it.
                process?.destroyForcibly()
                writer?.close()
                input?.close()
            } catch (e: Exception) {
                logger.error(e) { "Error closing transport" }
            }
        }
    }

    /**
     * Logs a line the server wrote to stderr at its own severity.
     *
     * Servers such as clangd write ordinary progress chatter to stderr, prefixed
     * with a severity marker (`I[..]`, `E[..]`). Logging every line as a warning
     * makes routine output look like a fault.
     */
    private fun logServerLog(line: String) {
        when (line.firstOrNull()) {
            'E', 'F' -> logger.warn { "[LSP stderr] $line" }
            'I', 'V', 'D' -> logger.debug { "[LSP stderr] $line" }
            else -> logger.info { "[LSP stderr] $line" }
        }
    }
}
