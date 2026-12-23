package su.kidoz.jetaprog.lsp.protocol

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClangdExtensionsTest {
    private val compactJson = Json { encodeDefaults = false }

    @Test
    fun inactiveRegionsCapabilityIsWrittenEvenWithEncodeDefaultsDisabled() {
        val caps =
            TextDocumentClientCapabilities(
                references = ReferenceClientCapabilities(container = true),
                inactiveRegionsCapabilities = InactiveRegionsClientCapabilities(inactiveRegions = true),
            )
        val encoded = compactJson.encodeToString(TextDocumentClientCapabilities.serializer(), caps)
        assertTrue("\"inactiveRegionsCapabilities\":{\"inactiveRegions\":true}" in encoded, encoded)
        assertTrue("\"references\":{\"container\":true}" in encoded, encoded)
    }

    @Test
    fun decodesRealClangdInactiveRegionAndFileStatusPayloads() {
        val payload =
            """{"regions":[{"end":{"character":19,"line":1},"start":{"character":0,"line":1}}],"textDocument":{"uri":"file:///C:/tmp/lib.cpp"}}"""
        val params = compactJson.decodeFromString(InactiveRegionsParams.serializer(), payload)
        assertEquals("file:///C:/tmp/lib.cpp", params.textDocument.uri)
        assertEquals(1, params.startLineOrNull())

        val status =
            compactJson.decodeFromString(
                ClangdFileStatusParams.serializer(),
                """{"state":"idle","uri":"file:///C:/tmp/lib.cpp"}""",
            )
        assertEquals("idle", status.state)
        assertEquals("file:///C:/tmp/lib.cpp", status.uri)
    }

    private fun InactiveRegionsParams.startLineOrNull(): Int = regions.first().start.line
}
