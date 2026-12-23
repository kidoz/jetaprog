package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.lsp.client.LspClient
import su.kidoz.jetaprog.lsp.client.LspClientConfig
import su.kidoz.jetaprog.lsp.client.transport.StdioTransport
import su.kidoz.jetaprog.lsp.client.transport.TransportConfig
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsParams
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import su.kidoz.jetaprog.lsp.protocol.WorkspaceFolder
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PythonAnalysisSettingsTest {
    @Test
    fun projectSettingsCannotEnableMypy() {
        val root = Files.createTempDirectory("python-options").toFile()
        try {
            val file = root.resolve(".jetaprog/python-analysis.json")
            file.parentFile.mkdirs()
            file.writeText("""{"mypyEnabled":true,"mypyExtraArgs":"--strict","pyrightTypeCheckingMode":"basic"}""")
            assertEquals(
                PythonAnalysisSettings(pyrightTypeCheckingMode = "basic"),
                PythonAnalysisSettingsStore(root.path).load(),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun buildsPyrightSettingsAndMergesExtraPaths() {
        val cfg =
            PythonAnalysisSettings(
                pyrightTypeCheckingMode = "strict",
                pyrightExtraPaths = "src, lib",
                pyrightStubPath = "stubs",
                mypyEnabled = true,
                inlayHintsEnabled = false,
            )
        val map = pythonSettingsMap(cfg, "/venv/bin/python")

        @Suppress("UNCHECKED_CAST")
        val python = map["python"] as Map<String, Any?>
        assertEquals("/venv/bin/python", python["pythonPath"])
        @Suppress("UNCHECKED_CAST")
        val analysis = python["analysis"] as Map<String, Any?>
        assertEquals("strict", analysis["typeCheckingMode"])
        assertEquals(listOf("src", "lib"), analysis["extraPaths"])
        assertEquals("stubs", analysis["stubPath"])
        assertEquals(true, analysis["autoImportCompletions"])
        assertEquals(
            listOf("--strict", "--ignore-missing-imports"),
            mypyExtraArgsList("--strict  --ignore-missing-imports"),
        )
    }

    @Test
    fun storePersistsAndLoadsSettingsAtomically() {
        val root = Files.createTempDirectory("jp-py-settings").toRealPath().toFile()
        try {
            val store = PythonAnalysisSettingsStore(root.path)
            assertEquals(PythonAnalysisSettings(), store.load())
            val updated =
                PythonAnalysisSettings(pyrightTypeCheckingMode = "basic", mypyEnabled = true, pyrightExtraPaths = "src")
            assertTrue(store.save(updated))
            assertTrue(File(root, ".jetaprog/python-analysis.json").isFile)
            assertEquals(updated, PythonAnalysisSettingsStore(root.path).load())
        } finally {
            root.deleteRecursively()
        }
    }
}

class PyrightSettingsLiveTest {
    @Test
    fun typeCheckingModeSettingChangesPyrightDiagnostics() =
        runBlocking {
            val server = System.getenv("JETAPROG_TEST_PYRIGHT").orEmpty()
            val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
            assumeTrue(server.isNotBlank() && python.isNotBlank(), "Set Pyright and Python env vars")

            val root = Files.createTempDirectory("pyright-mode-check").toRealPath().toFile()
            val code = "def untyped(x):\n    return x\n"
            root.resolve("demo.py").writeText(code)

            try {
                val strictDiags = runWithMode(root, code, server, python, "strict")
                assertTrue(strictDiags.isNotEmpty(), "Strict mode must flag untyped parameter, got $strictDiags")
                val offDiags = runWithMode(root, code, server, python, "off")
                assertTrue(offDiags.isEmpty(), "typeCheckingMode=off must produce no type diagnostics, got $offDiags")
            } finally {
                root.deleteRecursively()
            }
        }

    private suspend fun runWithMode(
        root: File,
        code: String,
        server: String,
        python: String,
        mode: String,
    ): List<LspDiagnostic> {
        val transport = StdioTransport(TransportConfig.Stdio(listOf(server, "--stdio"), root.path))
        val rootUri = fileUri(root.path)
        val lspSettings = pythonSettingsMap(PythonAnalysisSettings(pyrightTypeCheckingMode = mode), python)
        val client =
            LspClient(
                transport,
                LspClientConfig(
                    "pyright",
                    rootUri,
                    workspaceFolders = listOf(WorkspaceFolder(uri = rootUri, name = root.name)),
                    settings = lspSettingsToJson(lspSettings),
                ),
            )
        val diags = Channel<PublishDiagnosticsParams>(Channel.UNLIMITED)
        try {
            transport.start()
            client.start()
            client.onDiagnostics { diags.trySend(it) }
            val uri = fileUri(File(root, "demo.py").path)
            return withTimeout(45_000) {
                client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, "python", 1, code)))
                var found: List<LspDiagnostic>? = null
                while (found == null) {
                    val next = diags.receive()
                    if (next.uri.filePath() == File(root, "demo.py").path) found = next.diagnostics
                }
                checkNotNull(found)
            }
        } finally {
            diags.close()
            client.stop()
        }
    }

    private fun lspSettingsToJson(map: Map<String, Any?>): JsonObject =
        JsonObject(map.mapValues { (_, v) -> toJsonElement(v) })

    private fun toJsonElement(value: Any?): JsonElement =
        when (value) {
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                JsonObject((value as Map<String, Any?>).mapValues { toJsonElement(it.value) })
            }

            is String -> {
                JsonPrimitive(value)
            }

            is Boolean -> {
                JsonPrimitive(value)
            }

            else -> {
                JsonPrimitive(value.toString())
            }
        }
}
