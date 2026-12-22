package su.kidoz.jetaprog.lsp.protocol

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InlayHintsTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

    @Test
    fun decodesStringAndArrayLabels() {
        val raw =
            """
            [
              {"label": "int", "position": {"line": 1, "character": 5}, "kind": 1, "paddingLeft": true},
              {"label": [{"value": "name"}, {"value": ": "}], "position": {"line": 2, "character": 3}, "kind": 2}
            ]
            """.trimIndent()
        val hints = json.decodeFromString(ListSerializer(LspInlayHint.serializer()), raw)
        assertEquals(2, hints.size)
        assertEquals("int", hints[0].label)
        assertEquals(InlayHintKinds.TYPE, hints[0].kind)
        assertEquals("name: ", hints[1].label)
        assertEquals(InlayHintKinds.PARAMETER, hints[1].kind)
    }

    @Test
    fun serverCapabilitiesAcceptBooleanAndObjectInlayHintForms() {
        val enabled = json.decodeFromString<ServerCapabilities>("""{"inlayHintProvider": true}""")
        val options = json.decodeFromString<ServerCapabilities>("""{"inlayHintProvider": {}}""")
        val disabled = json.decodeFromString<ServerCapabilities>("""{"inlayHintProvider": false}""")
        val missing = json.decodeFromString<ServerCapabilities>("{}")
        assertEquals(true, enabled.inlayHintProvider)
        assertEquals(true, options.inlayHintProvider)
        assertEquals(false, disabled.inlayHintProvider)
        assertEquals(null, missing.inlayHintProvider)
    }

    @Test
    fun serializesInlayHintRequestAndCapabilities() {
        val params =
            InlayHintParams(
                TextDocumentIdentifier("file:///demo.py"),
                LspRange(LspPosition(0, 0), LspPosition(10, 4)),
            )
        val encoded = json.encodeToString(params)
        assertTrue("\"uri\":\"file:///demo.py\"" in encoded)
        assertTrue("\"character\":4" in encoded)
        val caps =
            ClientCapabilities(
                textDocument =
                    TextDocumentClientCapabilities(
                        inlayHint = InlayHintClientCapabilities(),
                    ),
            )
        assertTrue("\"inlayHint\"" in json.encodeToString(caps))
    }
}
