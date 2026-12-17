package su.kidoz.jetaprog.lsp.client

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.lsp.client.transport.StdioTransport
import su.kidoz.jetaprog.lsp.client.transport.TransportConfig
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import su.kidoz.jetaprog.lsp.protocol.TextDocumentPositionParams
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PythonSettingsTest {
    @Test
    fun eachRequestedSectionGetsOneResponse() {
        val settings = Json.parseToJsonElement("""{"python":{"pythonPath":"env/python"}}""") as JsonObject
        val items =
            Json.parseToJsonElement(
                """[{"section":"python"},{"section":"other"},{"section":"python.pythonPath"}]""",
            )
        val expected = Json.parseToJsonElement("""[{"pythonPath":"env/python"},null,"env/python"]""")
        assertEquals(expected, configurationSections(settings, items as JsonArray))
    }

    @Test
    fun pyrightFindsPytestInSelectedEnvironment() =
        runBlocking {
            val server = System.getenv("JETAPROG_TEST_PYRIGHT").orEmpty()
            val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
            assumeTrue(
                server.isNotBlank() && python.isNotBlank(),
                "Set JETAPROG_TEST_PYRIGHT and JETAPROG_TEST_PYTHON.",
            )
            val root = Files.createTempDirectory("pyright project").toFile()
            val uri = fileUri(root.resolve("main.py").path)
            val options = JsonObject(mapOf("python" to JsonObject(mapOf("pythonPath" to JsonPrimitive(python)))))
            val transport = StdioTransport(TransportConfig.Stdio(listOf(server, "--stdio"), root.path))
            val client = LspClient(transport, LspClientConfig("pyright", fileUri(root.path), settings = options))
            try {
                withTimeout(30000) {
                    transport.start()
                    client.start()
                    client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, "python", 1, "import pytest\n")))
                    val results =
                        client.definition(
                            TextDocumentPositionParams(TextDocumentIdentifier(uri), LspPosition(0, 9)),
                        )
                    val env = File(python).parentFile.parentFile.canonicalPath
                    assertTrue(
                        results.orEmpty().any {
                            File(it.uri.filePath()).canonicalFile.toPath().startsWith(env)
                        },
                        "Expected pytest under $env, got $results",
                    )
                }
            } finally {
                client.stop()
                root.deleteRecursively()
            }
        }
}
