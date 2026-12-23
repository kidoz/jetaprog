package su.kidoz.jetaprog.lsp.client

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.lsp.client.transport.StdioTransport
import su.kidoz.jetaprog.lsp.client.transport.TransportConfig
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import su.kidoz.jetaprog.lsp.protocol.TextDocumentPositionParams
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Drives the real [LspClient] against a real clangd through the exchange that took C++
 * navigation down: a hover answer carrying a multi-byte character (`→` in clangd's
 * markdown), followed by a definition request. The transport used to read the frame's
 * byte count as a character count, swallow the start of the next frame and stop
 * delivering messages, so every later request went unanswered. Skipped when clangd is
 * not installed.
 */
class ClangdHoverThenDefinitionTest {
    private fun clangdAvailable(): Boolean =
        runCatching {
            val process = ProcessBuilder("clangd", "--version").redirectErrorStream(true).start()
            process.waitFor() == 0
        }.getOrDefault(false)

    @Test
    fun definitionIsAnsweredAfterAHoverCarryingAMultiByteCharacter() =
        runBlocking {
            if (!clangdAvailable()) {
                println("clangd not on PATH - skipping the navigation test")
                return@runBlocking
            }

            // The real path, so clangd echoes back exactly the URIs the files were opened with.
            val project = createTempDirectory("jetaprog-clangd-nav").toRealPath().toFile()
            try {
                val utilHeader = File(project, "util.h").apply { writeText("int add(int a, int b);\n") }
                val utilSource =
                    File(
                        project,
                        "util.cpp",
                    ).apply { writeText("int add(int a, int b) { return a + b; }\n") }
                val mainLine = "int main() { return add(1, 2); }"
                val main =
                    File(project, "main.cpp").apply {
                        writeText("#include \"${utilHeader.name}\"\n\n$mainLine\n")
                    }
                val utilUri =
                    su.kidoz.jetaprog.common
                        .fileUri(utilSource.absolutePath)
                val mainUri =
                    su.kidoz.jetaprog.common
                        .fileUri(main.absolutePath)

                val transport =
                    StdioTransport(
                        TransportConfig.Stdio(
                            command = listOf("clangd", "--background-index=false", "--enable-config"),
                            workingDirectory = project.absolutePath,
                        ),
                    )
                val client =
                    LspClient(
                        transport,
                        LspClientConfig(
                            serverName = "clangd",
                            rootUri =
                                su.kidoz.jetaprog.common
                                    .fileUri(project.absolutePath),
                        ),
                    )

                try {
                    transport.start()
                    withTimeout(REQUEST_TIMEOUT_MILLIS) { client.start() }

                    val opened = { file: File ->
                        TextDocumentItem(
                            su.kidoz.jetaprog.common
                                .fileUri(file.absolutePath),
                            "cpp",
                            1,
                            file.readText(),
                        )
                    }
                    client.didOpen(DidOpenTextDocumentParams(opened(main)))
                    client.didOpen(DidOpenTextDocumentParams(opened(utilSource)))

                    // The definition lives in the other file, so its symbols must be in
                    // clangd's index before the lookup below; asking for them waits for that.
                    val utilSymbols =
                        withTimeout(REQUEST_TIMEOUT_MILLIS) {
                            client.documentSymbols(DocumentSymbolParams(TextDocumentIdentifier(utilUri)))
                        }
                    assertTrue(utilSymbols.orEmpty().any { it.name == "add" }, "clangd did not index add() in util.cpp")

                    val position =
                        TextDocumentPositionParams(
                            TextDocumentIdentifier(mainUri),
                            LspPosition(2, mainLine.indexOf("add")),
                        )

                    val hover = withTimeout(REQUEST_TIMEOUT_MILLIS) { client.hover(position) }
                    assertNotNull(hover, "no hover for the add() call")
                    assertTrue(
                        '→' in hover.contents.value,
                        "expected clangd's multi-byte return-type arrow in the hover",
                    )

                    val definition = withTimeout(REQUEST_TIMEOUT_MILLIS) { client.definition(position) }

                    assertNotNull(definition, "the definition request went unanswered after the multi-byte hover")
                    assertEquals(listOf(utilUri), definition.map { it.uri })
                    assertEquals(
                        0,
                        definition
                            .single()
                            .range.start.line,
                    )
                } finally {
                    runCatching { client.stop() }.onFailure { /* Best effort cleanup. */ }
                }
            } finally {
                project.deleteRecursively()
            }
        }

    private companion object {
        const val REQUEST_TIMEOUT_MILLIS = 30_000L
    }
}
