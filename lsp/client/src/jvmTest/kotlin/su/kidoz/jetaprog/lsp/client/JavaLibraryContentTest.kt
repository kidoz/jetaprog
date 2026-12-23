package su.kidoz.jetaprog.lsp.client

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.lsp.client.transport.LspTransport
import su.kidoz.jetaprog.lsp.protocol.JsonRpcError
import su.kidoz.jetaprog.lsp.protocol.JsonRpcMessage
import su.kidoz.jetaprog.lsp.protocol.JsonRpcRequest
import su.kidoz.jetaprog.lsp.protocol.JsonRpcResponse
import su.kidoz.jetaprog.lsp.protocol.LspMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JavaLibraryContentTest {
    private val uri = "jdt://contents/java.base/java.util/List.java?opaque=%2F%3D+%25"
    private val standard = "workspace/textDocumentContent"
    private val legacy = "java/classFileContents"

    private inner class Server(
        val scheme: String,
        val error: Int?,
    ) : LspTransport {
        private val messages = Channel<JsonRpcMessage>(Channel.UNLIMITED)
        val requests = mutableListOf<String>()
        override val incoming = messages.receiveAsFlow()
        override val isConnected: Boolean = true

        override suspend fun send(message: JsonRpcMessage) {
            if (message !is JsonRpcRequest) return
            val result =
                when (message.method) {
                    LspMethod.INITIALIZE -> {
                        Json.parseToJsonElement(
                            """{"capabilities":{"workspace":{"textDocumentContent":{"schemes":["$scheme"]}}}}""",
                        )
                    }

                    LspMethod.SHUTDOWN -> {
                        JsonObject(emptyMap())
                    }

                    else -> {
                        assertEquals(JsonObject(mapOf("uri" to JsonPrimitive(uri))), message.params)
                        requests += message.method
                        if (message.method == standard && error != null) {
                            messages.send(JsonRpcResponse(message.id, error = JsonRpcError(error, "failure")))
                            return
                        }
                        if (message.method ==
                            legacy
                        ) {
                            JsonPrimitive("text")
                        } else {
                            JsonObject(mapOf("text" to JsonPrimitive("text")))
                        }
                    }
                }
            messages.send(JsonRpcResponse(message.id, result))
        }

        override suspend fun close() {
            messages.close()
        }
    }

    private suspend fun requests(
        scheme: String,
        error: Int? = null,
    ): List<String> {
        val server = Server(scheme, error)
        val client = LspClient(server, LspClientConfig("java", "file:///test"))
        try {
            client.start()
            if (error == JsonRpcError.INTERNAL_ERROR) {
                assertFailsWith<LspException> { client.javaLibraryContent(uri) }
            } else {
                assertEquals("text", client.javaLibraryContent(uri))
            }
            return server.requests
        } finally {
            client.stop()
        }
    }

    @Test
    fun negotiateBySchemeAndRetryOnlyAnUnsupportedMethod() =
        runBlocking {
            assertEquals(listOf(standard), requests("jdt"))
            assertEquals(listOf(legacy), requests("other"))
            assertEquals(listOf(standard, legacy), requests("jdt", JsonRpcError.METHOD_NOT_FOUND))
            assertEquals(listOf(standard), requests("jdt", JsonRpcError.INTERNAL_ERROR))
        }
}
