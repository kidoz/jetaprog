package su.kidoz.jetaprog.app.dotnet

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.app.build.MsBuildCompletion
import su.kidoz.jetaprog.app.editorconfig.EditorConfigResolver
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotNetWorkbenchModelTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    @AfterTest
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun httpEngineSendsBearerHeadersBodiesAndBasicAuthOverLoopback() =
        runBlocking {
            server.createContext("/echo") { exchange ->
                val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
                val auth = exchange.requestHeaders.getFirst("Authorization").orEmpty()
                val payload = "auth=$auth;body=$body"
                exchange.sendResponseHeaders(201, payload.toByteArray().size.toLong())
                exchange.responseBody.use { it.write(payload.toByteArray()) }
            }
            server.start()
            val base = "http://127.0.0.1:${server.address.port}"
            val engine = DotNetHttpEngine()
            val result =
                engine.send(
                    DotNetHttpSpec(
                        method = "POST",
                        url = "$base/echo",
                        headers = mapOf("Content-Type" to "application/json"),
                        body = "{\"x\":1}",
                        bearerToken = "tok-123",
                    ),
                )
            assertTrue(result.isSuccess)
            assertEquals(201, result.getOrThrow().status)
            assertTrue("auth=Bearer tok-123" in result.getOrThrow().body)
            assertTrue("body={\"x\":1}" in result.getOrThrow().body)

            val basic =
                engine.send(
                    DotNetHttpSpec(
                        method = "GET",
                        url = "$base/echo",
                        basicUser = "alice",
                        basicPassword = "secret",
                    ),
                )
            assertTrue("auth=Basic YWxpY2U6c2VjcmV0" in basic.getOrThrow().body, basic.getOrThrow().body)
        }

    @Test
    fun httpFileParserSubstitutesVariablesAndSelectsBlocks() {
        val text =
            """
            @host = http://127.0.0.1:8080
            @token = abc

            ### First
            GET {{host}}/ping

            ### Second
            POST {{host}}/items
            Content-Type: application/json

            {"name": "a"}
            """.trimIndent()
        val second = parseDotNetHttpFile(text, blockIndex = 1)
        assertNotNull(second)
        assertEquals("POST", second.method)
        assertEquals("http://127.0.0.1:8080/items", second.url)
        assertEquals("application/json", second.headers["Content-Type"])
        assertEquals("{\"name\": \"a\"}", second.body)
        assertNull(parseDotNetHttpFile("not a request"))
    }

    @Test
    fun workbenchModelLoadsHttpFileOpensEndpointsAndSendsRequests() =
        runBlocking {
            val root = Files.createTempDirectory("dotnet-wb").toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                server.createContext("/items") { exchange ->
                    exchange.sendResponseHeaders(200, "hello".toByteArray().size.toLong())
                    exchange.responseBody.use { it.write("hello".toByteArray()) }
                }
                server.start()
                val port = server.address.port
                root.resolve("api.http").writeText("GET http://127.0.0.1:$port/items\nAccept: text/plain\n\n")
                root.resolve("Program.cs").writeText(
                    "var builder = WebApplication.CreateBuilder(args);\nvar app = builder.Build();\napp.MapGet(\"/items\", () => \"ok\");\napp.Run();\n",
                )
                val opened = mutableListOf<Pair<String, Int>>()
                val entry = root.resolve("App.csproj").path
                val target = DotNetTarget(entry, "net10.0", true, false, "App", null)
                val workspace = DotNetWorkspace(entry = entry, targets = listOf(target), startup = target)
                val model =
                    DotNetWorkbenchModel(
                        root = root.path,
                        workspaceProvider = { workspace },
                        clients = DotNetWorkbenchTools({ DotNetToolchain() }, JvmProcessExecutor(), scope),
                        openFileAt = { path, line -> opened += path to line },
                    )
                try {
                    val loaded = model.perform(DotNetWorkbenchIntent.LoadHttpFile)
                    assertEquals("GET", loaded.httpMethod)
                    assertEquals("http://127.0.0.1:$port/items", loaded.httpUrl)
                    assertTrue("Accept: text/plain" in loaded.httpHeaders)

                    val sent = model.perform(DotNetWorkbenchIntent.SendHttp)
                    assertEquals(200, sent.httpStatus)
                    assertEquals("hello", sent.httpResponseBody)

                    model.perform(DotNetWorkbenchIntent.ScanEndpoints)
                    val endpoints =
                        withTimeout(10_000) {
                            model.state.first { it.endpoints.isNotEmpty() }.endpoints
                        }
                    assertTrue(endpoints.any { it.route == "/items" }, "$endpoints")

                    model.perform(DotNetWorkbenchIntent.OpenInHttp(endpoints.first()))
                    assertEquals(DotNetWorkbenchTab.Http, model.state.value.tab)
                    assertTrue(
                        model.state.value.httpUrl
                            .endsWith("/items"),
                    )

                    model.perform(DotNetWorkbenchIntent.OpenFile("a.cs", 4))
                    assertEquals(listOf("a.cs" to 4), opened)
                } finally {
                    model.close()
                }
            } finally {
                scope.cancel()
                root.deleteRecursively()
            }
        }

    @Test
    fun editorConfigResolverAppliesClosestOverrideAndRootFlag() {
        val root = Files.createTempDirectory("editorconfig").toFile()
        try {
            root
                .resolve(
                    ".editorconfig",
                ).writeText("root = true\n\n[*]\nindent_size = 4\nindent_style = space\ninsert_final_newline = true\n")
            val sub = root.resolve("sub")
            sub.mkdirs()
            sub
                .resolve(
                    ".editorconfig",
                ).writeText("[*.cs]\nindent_size = 2\nindent_style = tab\ninsert_final_newline = false\n")
            val csFile = sub.resolve("Thing.cs")
            csFile.writeText("class Thing {}")
            val resolved = EditorConfigResolver(root.path).resolveForPath(csFile.path)
            assertEquals(2, resolved.indentSize)
            assertEquals("tab", resolved.indentStyle)
            assertEquals(false, resolved.insertFinalNewline)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun msBuildCompletionFetchesNuGetVersionsWithPrefixFiltering() =
        runBlocking {
            val text =
                """<Project><ItemGroup><PackageReference Include="Serilog" Version="1.0."/></ItemGroup></Project>"""
            val doc = SnapshotTextDocument.of("/tmp/Demo.csproj", LanguageId.MSBUILD, text)
            val position = TextPosition(0, text.indexOf("Version=\"") + 13)
            val completion =
                MsBuildCompletion(
                    versionLookup = { id ->
                        assertEquals("Serilog", id)
                        listOf("2.0.0", "1.2.0", "1.0.0")
                    },
                    model = { DotNetWorkspace() },
                ).provideCompletionItems(doc, position, CompletionContext(CompletionTriggerKind.Invoked))
            assertNotNull(completion)
            assertEquals(listOf("1.0.0"), completion.items.map { it.label })
        }
}
