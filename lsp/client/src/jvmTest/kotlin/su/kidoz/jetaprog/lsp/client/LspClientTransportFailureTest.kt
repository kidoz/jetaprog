package su.kidoz.jetaprog.lsp.client

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.lsp.client.transport.LspTransport
import su.kidoz.jetaprog.lsp.protocol.CompletionParams
import su.kidoz.jetaprog.lsp.protocol.DidChangeTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.JsonRpcMessage
import su.kidoz.jetaprog.lsp.protocol.JsonRpcNotification
import su.kidoz.jetaprog.lsp.protocol.JsonRpcRequest
import su.kidoz.jetaprog.lsp.protocol.JsonRpcResponse
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.lsp.protocol.LspMethod
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsParams
import su.kidoz.jetaprog.lsp.protocol.TextDocumentContentChangeEvent
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import su.kidoz.jetaprog.lsp.protocol.VersionedTextDocumentIdentifier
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
    private class DroppingTransport(
        private val answerShutdown: Boolean = true,
        private val diagnosticId: String? = null,
    ) : LspTransport {
        val incomingChannel = Channel<JsonRpcMessage>(Channel.UNLIMITED)
        val sent = mutableListOf<JsonRpcMessage>()
        val diagnosticRequests = Channel<JsonRpcRequest>(Channel.UNLIMITED)
        var closed = false

        override val isConnected: Boolean
            get() = !closed

        override val incoming: Flow<JsonRpcMessage> = incomingChannel.receiveAsFlow()

        override suspend fun send(message: JsonRpcMessage) {
            sent += message
            if (message is JsonRpcRequest && message.method == LspMethod.INITIALIZE) {
                val provider =
                    diagnosticId
                        ?.let {
                            mapOf("diagnosticProvider" to JsonObject(mapOf("identifier" to JsonPrimitive(it))))
                        }.orEmpty()
                val capabilities = JsonObject(mapOf("capabilities" to JsonObject(provider)))
                incomingChannel.send(JsonRpcResponse(message.id, capabilities, null))
            } else if (message is JsonRpcRequest && message.method == "textDocument/diagnostic") {
                diagnosticRequests.send(message)
            } else if (answerShutdown && message is JsonRpcRequest && message.method == LspMethod.SHUTDOWN) {
                incomingChannel.send(JsonRpcResponse(message.id, JsonObject(emptyMap()), null))
            }
        }

        override suspend fun close() {
            closed = true
        }
    }

    private val params = CompletionParams(TextDocumentIdentifier("file:///tmp/a.cpp"), LspPosition(0, 0))

    @Test
    fun cancellationDuringWriteAbandonsOnlyThatRequest() =
        runBlocking {
            val transport = DroppingTransport()
            val blocking =
                object : LspTransport by transport {
                    override suspend fun send(message: JsonRpcMessage) {
                        transport.send(message)
                        if (message is JsonRpcRequest && message.method == "textDocument/completion") {
                            kotlinx.coroutines.awaitCancellation()
                        }
                    }
                }
            val client = LspClient(blocking, LspClientConfig("blocked", "file:///tmp"))
            client.start()
            try {
                val request = async { client.completion(params) }
                withTimeout(5000) { while (transport.sent.size < 3) yield() }
                request.cancel()
                request.join()
                assertEquals(LspMethod.CANCEL_REQUEST, (transport.sent.last() as JsonRpcNotification).method)
                assertEquals(0, client.requestTimeouts)
            } finally {
                client.stop()
            }
        }

    @Test
    fun timeoutsAreCountedPerProcess() =
        runBlocking {
            val client =
                LspClient(DroppingTransport(), LspClientConfig("slow", "file:///tmp", requestTimeoutMillis = 500))
            client.start()
            try {
                assertEquals(0, client.requestTimeouts)
                assertNull(client.completion(params))
                assertEquals(1, client.requestTimeouts)
            } finally {
                client.stop()
            }
        }

    @Test
    fun unansweredShutdownStillSendsExitAndClosesTheTransport() =
        runBlocking {
            val transport = DroppingTransport(answerShutdown = false)
            val config = LspClientConfig("fake", "file:///tmp", processId = 42, requiresShutdownParams = true)
            val client = LspClient(transport, config)
            client.start()
            withTimeout(5_000) { client.stop() }
            val initialize = transport.sent.first() as JsonRpcRequest
            assertEquals(JsonPrimitive(42), (initialize.params as JsonObject)["processId"])
            val shutdown = transport.sent.filterIsInstance<JsonRpcRequest>().single { it.method == LspMethod.SHUTDOWN }
            assertEquals(JsonObject(emptyMap()), shutdown.params)
            val exit = transport.sent.last() as JsonRpcNotification
            assertEquals(LspMethod.EXIT, exit.method)
            assertEquals(JsonObject(emptyMap()), exit.params)
            assertTrue(transport.closed)
        }

    @Test
    fun sendsSolutionSelectionAsAnExtensionNotificationAfterInitialization() =
        runBlocking {
            val transport = DroppingTransport()
            val client = LspClient(transport, LspClientConfig(serverName = "fake", rootUri = "file:///tmp"))
            val selection = JsonObject(mapOf("solution" to JsonPrimitive("file:///tmp/Example%20App.slnx")))
            client.start()
            try {
                client.notifyExtension("solution/open", selection)
                val sent = transport.sent.last() as JsonRpcNotification
                assertEquals("solution/open", sent.method)
                assertEquals(selection, sent.params)
            } finally {
                client.stop()
            }
        }

    @Test
    fun pullDiagnosticsAfterEditsUseLatestVersion() =
        runBlocking {
            val transport = DroppingTransport()
            val config = LspClientConfig("roslyn", "file:///tmp", pullDiagnostics = true)
            val client = LspClient(transport, config)
            val received = Channel<PublishDiagnosticsParams>(Channel.UNLIMITED)
            val uri = "file:///tmp/App.cs"
            client.onDiagnostics { received.trySend(it) }
            client.start()
            try {
                client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, "csharp", 1, "abc")))
                client.didChange(
                    DidChangeTextDocumentParams(
                        VersionedTextDocumentIdentifier(uri, 2),
                        listOf(TextDocumentContentChangeEvent(text = "class App {}")),
                    ),
                )
                val request = withTimeout(5_000) { transport.diagnosticRequests.receive() }
                val report = JsonObject(mapOf("items" to JsonArray(emptyList())))
                transport.incomingChannel.send(JsonRpcResponse(request.id, report, null))
                assertEquals(PublishDiagnosticsParams(uri, 2, emptyList()), withTimeout(5_000) { received.receive() })
                transport.incomingChannel.send(JsonRpcRequest(123, "workspace/diagnostic/refresh"))
                val refresh = withTimeout(5_000) { transport.diagnosticRequests.receive() }
                val diagnostics =
                    Json.parseToJsonElement(
                        """{"items":[{"range":{"start":{"line":0,"character":0},"end":{"line":0,"character":1}},
                        "severity":1,"code":"CS0029","message":"Bad type"}]}""",
                    )
                transport.incomingChannel.send(JsonRpcResponse(refresh.id, diagnostics))
                val error = withTimeout(5_000) { received.receive() }.diagnostics.single()
                assertEquals("CS0029", error.code)
                assertEquals("Error", error.severity?.name)
            } finally {
                client.stop()
            }
        }

    @Test
    fun explicitPullUsesAdvertisedIdentifierAndDiscardsAnEditedRevision() =
        runBlocking {
            val transport = DroppingTransport(diagnosticId = "compiler")
            val client = LspClient(transport, LspClientConfig("pull", "file:///tmp"))
            val uri = "file:///tmp/a.cpp"
            client.start()
            try {
                client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, "cpp", 1, "broken")))
                val response = async { client.currentDiagnostics(uri, 1) }
                val request = withTimeout(5000) { transport.diagnosticRequests.receive() }
                assertEquals(JsonPrimitive("compiler"), (request.params as JsonObject)["identifier"])
                client.didChange(
                    DidChangeTextDocumentParams(
                        VersionedTextDocumentIdentifier(uri, 2),
                        listOf(TextDocumentContentChangeEvent(text = "fixed")),
                    ),
                )
                val clean = Json.parseToJsonElement("""{"kind":"full","items":[]}""")
                transport.incomingChannel.send(JsonRpcResponse(request.id, clean))
                assertNull(response.await())
                assertNull(client.currentDiagnostics(uri, 1))
                val next = async { client.currentDiagnostics(uri, 2) }
                val second = withTimeout(5000) { transport.diagnosticRequests.receive() }
                transport.incomingChannel.send(JsonRpcResponse(second.id, clean))
                assertEquals(PublishDiagnosticsParams(uri, 2, emptyList()), next.await())
            } finally {
                client.stop()
            }
        }

    @Test
    fun pullPreservesNumericCodesAndOpaqueDataForTheSameRevision() =
        runBlocking {
            val transport = DroppingTransport(diagnosticId = "compiler")
            val client = LspClient(transport, LspClientConfig("pull", "file:///tmp"))
            val uri = "file:///tmp/a.ts"
            client.start()
            try {
                client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, "typescript", 1, "x")))
                val response = async { client.currentDiagnostics(uri, 1) }
                val request = withTimeout(5000) { transport.diagnosticRequests.receive() }
                val item =
                    Json.parseToJsonElement(
                        """{"range":{"start":{"line":0,"character":0},"end":{"line":0,"character":1}},
                        "code":2304,"message":"Unknown name","data":{"fix":7}}""",
                    )
                val report = JsonObject(mapOf("items" to JsonArray(listOf(item))))
                transport.incomingChannel.send(JsonRpcResponse(request.id, report))
                assertEquals(
                    "2304",
                    response
                        .await()
                        ?.diagnostics
                        ?.single()
                        ?.code,
                )
                val cached = requireNotNull(client.cachedDiagnostics(uri, 1)).diagnostics.single()
                assertEquals(item, Json.encodeToJsonElement(LspDiagnostic.serializer(), cached))
                client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, "typescript", 1, "y")))
                assertNull(client.cachedDiagnostics(uri, 1))
            } finally {
                client.stop()
            }
        }

    @Test
    fun pushOnlyQueriesIgnoreUnversionedAndStaleReports() =
        runBlocking {
            val transport = DroppingTransport()
            val client = LspClient(transport, LspClientConfig("push", "file:///tmp"))
            val uri = "file:///tmp/a.cpp"
            client.start()
            try {
                client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, "cpp", 2, "text")))
                val wait = async { client.currentDiagnostics(uri, 2) }

                suspend fun publish(version: Int?) {
                    val params = PublishDiagnosticsParams(uri, version, emptyList())
                    val data = Json.encodeToJsonElement(PublishDiagnosticsParams.serializer(), params)
                    transport.incomingChannel.send(JsonRpcNotification(LspMethod.PUBLISH_DIAGNOSTICS, data))
                }
                publish(null)
                publish(1)
                publish(2)
                assertEquals(PublishDiagnosticsParams(uri, 2, emptyList()), wait.await())
                assertTrue(transport.diagnosticRequests.tryReceive().isFailure)
            } finally {
                client.stop()
            }
        }

    @Test
    fun staleDiagnosticsCannotClearANewerVersionButUnversionedAndWorkspaceReportsArrive() =
        runBlocking {
            val transport = DroppingTransport()
            val client = LspClient(transport, LspClientConfig(serverName = "fake", rootUri = "file:///tmp"))
            val active = "file:///tmp/a.cpp"
            val other = "file:///tmp/b.cpp"
            val received = Channel<Pair<String, Int?>>(Channel.UNLIMITED)
            client.onDiagnostics { received.trySend(it.uri to it.version) }
            client.start()
            try {
                client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(active, "cpp", 1, "a")))
                client.didChange(
                    DidChangeTextDocumentParams(
                        VersionedTextDocumentIdentifier(active, 2),
                        listOf(TextDocumentContentChangeEvent(text = "ab")),
                    ),
                )

                suspend fun publish(
                    uri: String,
                    version: Int?,
                ) {
                    val params = PublishDiagnosticsParams(uri, version, emptyList())
                    val data = Json.encodeToJsonElement(PublishDiagnosticsParams.serializer(), params)
                    transport.incomingChannel.send(JsonRpcNotification(LspMethod.PUBLISH_DIAGNOSTICS, data))
                }
                publish(active, 2)
                publish(active, 1)
                publish(active, null)
                publish(other, 7)
                val reports = withTimeout(5_000) { List(3) { received.receive() } }
                assertEquals(listOf(active to 2, active to null, other to 7), reports)
            } finally {
                client.stop()
            }
        }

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
