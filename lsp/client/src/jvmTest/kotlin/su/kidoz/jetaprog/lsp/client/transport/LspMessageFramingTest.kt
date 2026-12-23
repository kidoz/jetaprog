package su.kidoz.jetaprog.lsp.client.transport

import kotlinx.serialization.json.int
import su.kidoz.jetaprog.lsp.protocol.JsonRpcNotification
import su.kidoz.jetaprog.lsp.protocol.JsonRpcResponse
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `Content-Length` is a count of UTF-8 bytes. The transport used to read that many
 * characters instead, so a frame carrying a multi-byte one (clangd's hover puts `→`
 * before a return type) overran into the header of the frame that followed it.
 */
class LspMessageFramingTest {
    @Test
    fun acceptsStringAndNullIdsAndSkipsInvalidBodies() {
        val message = """{"jsonrpc":"2.0","id":"abc","method":"workspace/configuration"}"""
        val lower = "content-length: ${message.length}\r\n\r\n$message".encodeToByteArray()
        val input =
            ByteArrayInputStream(
                lower + frame("invalid") +
                    frame("""{"jsonrpc":"2.0","id":null,"error":{"code":-32700,"message":"invalid"}}"""),
            )
        val request = readLspMessage(input) as su.kidoz.jetaprog.lsp.protocol.JsonRpcRequest
        assertEquals("\"abc\"", request.id.toString())
        assertEquals("null", (readLspMessage(input) as JsonRpcResponse).id.toString())
    }

    @Test
    fun aMultiByteFrameLeavesTheNextFrameIntact() {
        val hover =
            """{"jsonrpc":"2.0","id":3,"result":{"contents":{"kind":"markdown","value":"### function `add`\n→ `int`"}}}"""
        val diagnostics =
            """{"jsonrpc":"2.0","method":"textDocument/publishDiagnostics","params":{"uri":"file:///m.cpp","diagnostics":[]}}"""
        val input = ByteArrayInputStream(frame(hover) + frame(diagnostics))

        val first = readLspMessage(input)
        val second = readLspMessage(input)

        assertEquals(3, (first as JsonRpcResponse).id.int)
        assertTrue('→' in first.result.toString(), "the body was not decoded as UTF-8")
        assertEquals("textDocument/publishDiagnostics", (second as JsonRpcNotification).method)
        assertNull(readLspMessage(input), "expected the end of the stream")
    }

    @Test
    fun aFourByteCharacterCountsAsFourBytes() {
        // 𝄞 (U+1D11E) is four UTF-8 bytes and two UTF-16 units.
        val input = ByteArrayInputStream(frame("""{"jsonrpc":"2.0","id":7,"result":"𝄞"}"""))

        assertEquals(7, (readLspMessage(input) as JsonRpcResponse).id.int)
    }

    @Test
    fun aStreamThatEndsInsideAFrameIsAnError() {
        val truncated = frame("""{"jsonrpc":"2.0","id":1,"result":[]}""").dropLast(3).toByteArray()

        assertFailsWith<IllegalStateException> { readLspMessage(ByteArrayInputStream(truncated)) }
    }

    @Test
    fun aStreamThatEndsBeforeAFrameYieldsNoMessage() {
        assertNull(readLspMessage(ByteArrayInputStream(ByteArray(0))))
    }

    private fun frame(body: String): ByteArray {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        return "Content-Length: ${bytes.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII) + bytes
    }
}
