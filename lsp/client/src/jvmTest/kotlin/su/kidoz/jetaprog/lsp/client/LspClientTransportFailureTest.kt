package su.kidoz.jetaprog.lsp.client

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.lsp.client.transport.LspTransport
import su.kidoz.jetaprog.lsp.protocol.CompletionParams
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.JsonRpcMessage
import su.kidoz.jetaprog.lsp.protocol.JsonRpcRequest
import su.kidoz.jetaprog.lsp.protocol.JsonRpcResponse
import su.kidoz.jetaprog.lsp.protocol.LspMethod
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A language server that stops answering must not leave the editor waiting. When the
 * transport fails, requests in flight used to sit until their timeout and later ones
 * were still written to a process that could not answer.
 */
class LspClientTransportFailureTest {
    /** Answers the handshake; its input ends for good once the channel is closed with a cause. */
    private class DroppingTransport : LspTransport {
        val incomingChannel = Channel<JsonRpcMessage>(Channel.UNLIMITED)
        val sent = mutableListOf<JsonRpcMessage>()
        var closed = false

        override val isConnected: Boolean
            get() = !closed

        override val incoming: Flow<JsonRpcMessage> = incomingChannel.receiveAsFlow()

        override suspend fun send(message: JsonRpcMessage) {
            sent += message
            if (message is JsonRpcRequest && message.method == LspMethod.INITIALIZE) {
                val capabilities = JsonObject(mapOf("capabilities" to JsonObject(emptyMap())))
                incomingChannel.send(JsonRpcResponse(message.id, capabilities, null))
            }
        }

        override suspend fun close() {
            closed = true
        }
    }

    private val params = CompletionParams(TextDocumentIdentifier("file:///tmp/a.cpp"), LspPosition(0, 0))

    @Test
    fun aFailedTransportReleasesPendingRequestsAndSendsNothingMore() =
        runBlocking {
            val transport = DroppingTransport()
            val client = LspClient(transport, LspClientConfig(serverName = "fake", rootUri = "file:///tmp"))
            client.start()
            assertTrue(client.isInitialized)

            val inFlight = async { client.completion(params) }
            // start() already sent initialize and initialized; wait for the request itself so
            // that it is genuinely in flight when the stream ends.
            while (transport.sent.size < 3) yield()

            // The reader hit a framing error and gave up on the stream.
            transport.incomingChannel.close(IllegalStateException("Error reading LSP message"))

            // The request timeout is half a minute by default; the request must not wait it out.
            assertNull(withTimeout(5_000) { inFlight.await() })
            assertFalse(client.isInitialized)
            assertNull(client.completion(params))
            client.didOpen(DidOpenTextDocumentParams(TextDocumentItem("file:///tmp/a.cpp", "cpp", 1, "")))
            assertEquals(3, transport.sent.size, "nothing may be sent to a server that stopped answering")

            client.stop()
            assertTrue(transport.closed)
        }
}
