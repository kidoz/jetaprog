package su.kidoz.jetaprog.lsp.client

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.lsp.client.transport.StdioTransport
import su.kidoz.jetaprog.lsp.client.transport.TransportConfig
import su.kidoz.jetaprog.lsp.protocol.CompletionParams
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

class PythonFrameworkLspLiveTest {
    @Test
    fun pyrightResolvesPydanticModelsInSrcLayoutAndStructguruTyping() =
        runBlocking {
            val server = System.getenv("JETAPROG_TEST_PYRIGHT").orEmpty()
            val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
            assumeTrue(server.isNotBlank() && python.isNotBlank(), "Set JETAPROG_TEST_PYRIGHT and JETAPROG_TEST_PYTHON")

            val root = Files.createTempDirectory("pyright-frameworks").toRealPath().toFile()
            val transport = StdioTransport(TransportConfig.Stdio(listOf(server, "--stdio"), root.path))
            val settings =
                JsonObject(
                    mapOf(
                        "python" to
                            JsonObject(
                                mapOf(
                                    "pythonPath" to JsonPrimitive(python),
                                    "analysis" to JsonObject(mapOf("autoImportCompletions" to JsonPrimitive(true))),
                                ),
                            ),
                    ),
                )
            val rootUri = fileUri(root.path)
            val client =
                LspClient(
                    transport,
                    LspClientConfig(
                        "pyright",
                        rootUri,
                        workspaceFolders =
                            listOf(
                                su.kidoz.jetaprog.lsp.protocol
                                    .WorkspaceFolder(uri = rootUri, name = root.name),
                            ),
                        settings = settings,
                    ),
                )
            val diagnostics = Channel<su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsParams>(Channel.UNLIMITED)
            try {
                root.resolve("pyproject.toml").writeText(
                    "[project]\nname = 'demo'\nversion = '0.1.0'\n\n[tool.pyright]\nextraPaths = ['src']\n",
                )
                val pkg = root.resolve("src/my_pkg").apply { mkdirs() }
                pkg.resolve("__init__.py").writeText("")
                val modelsFile = pkg.resolve("models.py")
                val modelsCode =
                    """
                    from pydantic import BaseModel, ConfigDict, Field

                    class User(BaseModel):
                        model_config = ConfigDict(populate_by_name=True)
                        name: str = Field(min_length=1)
                        age: int = Field(default=0, ge=0)

                    u = User(name="Alice", age=30)
                    u2 = User(name="Carol")
                    """.trimIndent()
                modelsFile.writeText(modelsCode)

                val mainFile = root.resolve("main.py")
                val mainCode =
                    """
                    from fastapi import Depends, FastAPI
                    from structguru import configure, logger
                    from structguru.integrations.asgi import StructguruMiddleware
                    from my_pkg.models import User

                    configure(service="demo", level="INFO", format="json")
                    app = FastAPI()
                    app.add_middleware(StructguruMiddleware, log_request=True, request_id_header="X-Req")

                    def get_user() -> User:
                        return User(name="Bob")

                    @app.get("/users/{user_id}")
                    def read_user(user_id: int, user: User = Depends(get_user)) -> dict:
                        logger.info("Loaded {user_id}", user_id=user_id, extra_field=1)
                        return {"name": user.name, "id": user_id}

                    bad = User(name="x", unknown_model_field=1)
                    bad_pos = User("Positional")
                    configure(bogus_option=True)
                    """.trimIndent()
                mainFile.writeText(mainCode)

                withTimeout(45_000) {
                    transport.start()
                    client.start()
                    client.onDiagnostics { diagnostics.trySend(it) }

                    val modelUri = fileUri(modelsFile.path)
                    client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(modelUri, "python", 1, modelsCode)))
                    val uPosLine = modelsCode.lines().indexOfFirst { it.startsWith("u = User(") }
                    val cursorCol = modelsCode.lines()[uPosLine].indexOf("age=30")
                    val completion =
                        client.completion(
                            CompletionParams(
                                TextDocumentIdentifier(modelUri),
                                LspPosition(uPosLine, cursorCol),
                            ),
                        )
                    assertTrue(
                        completion?.items.orEmpty().any { it.label.contains("age") },
                        "Expected Pydantic field 'age' in constructor completions, got ${completion?.items?.take(
                            10,
                        )?.map { it.label }}",
                    )

                    val mainUri = fileUri(mainFile.path)
                    client.didOpen(DidOpenTextDocumentParams(TextDocumentItem(mainUri, "python", 1, mainCode)))
                    var modelDiags: List<su.kidoz.jetaprog.lsp.protocol.LspDiagnostic>? = null
                    var mainDiags: List<su.kidoz.jetaprog.lsp.protocol.LspDiagnostic>? = null
                    while (modelDiags == null || mainDiags == null) {
                        val next = diagnostics.receive()
                        if (next.uri.filePath() == modelsFile.absolutePath &&
                            modelDiags == null
                        ) {
                            modelDiags = next.diagnostics
                        }
                        if (next.uri.filePath() == mainFile.absolutePath &&
                            mainDiags == null
                        ) {
                            mainDiags = next.diagnostics
                        }
                    }
                    assertTrue(modelDiags.isEmpty(), "Expected clean Pydantic model file, got $modelDiags")
                    val messages = mainDiags.map { it.message }
                    assertTrue(
                        messages.none { "my_pkg" in it || "Import" in it },
                        "pyproject.toml extraPaths src must be honored alongside LSP settings, got $messages",
                    )
                    assertTrue(
                        messages.any {
                            "unknown_model_field" in it
                        },
                        "Expected Pyright to catch unknown Pydantic kwarg, got $messages",
                    )
                    assertTrue(
                        messages.any {
                            "bogus_option" in it
                        },
                        "Expected Pyright to catch unknown structguru configure kwarg, got $messages",
                    )
                    assertTrue(
                        messages.any {
                            "positional" in it.lowercase()
                        },
                        "Expected Pyright BaseModel __init__ to reject positional arg, got $messages",
                    )
                    assertTrue(
                        mainDiags.size <= 3,
                        "Valid FastAPI/structguru code should not produce spurious diagnostics, got $messages",
                    )
                }
            } finally {
                diagnostics.close()
                client.stop()
                root.deleteRecursively()
            }
        }
}
