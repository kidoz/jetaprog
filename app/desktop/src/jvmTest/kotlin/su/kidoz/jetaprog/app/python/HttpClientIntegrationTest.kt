package su.kidoz.jetaprog.app.python

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HttpClientSupportTest {
    private val sample =
        """
        @base = http://localhost:8000
        @token = abc123

        ### Create user
        POST {{base}}/users
        Content-Type: application/json
        Authorization: Bearer {{token}}
        # comment inside headers

        {
            "name": "Alice"
        }

        ### Get users
        GET {{base}}/users
        """.trimIndent()

    @Test
    fun parsesAndFormatsHttpFileWithVariablesAuthAndRoundTrip() {
        val doc = HttpClientSupport.parseHttpFile(sample)
        assertEquals("http://localhost:8000", doc.variables["base"])
        assertEquals(2, doc.requests.size)
        val first = doc.requests[0]
        assertEquals("Create user", first.name)
        assertEquals("POST", first.method)
        assertEquals("{{base}}/users", first.url)
        assertTrue("name" in first.body)

        val substituted = HttpClientSupport.substituteSpec(first, doc.variables)
        assertEquals("http://localhost:8000/users", substituted.url)
        assertEquals("Bearer abc123", substituted.headers["Authorization"])

        val withAuth =
            HttpClientSupport.applyAuthHeaders(
                substituted.headers,
                bearerToken = "newtok",
                basicCredentials = "u:p",
            )
        assertEquals("Bearer newtok", withAuth["Authorization"])
        val basicOnly = HttpClientSupport.applyAuthHeaders(emptyMap(), basicCredentials = "user:pass")
        assertEquals("Basic dXNlcjpwYXNz", basicOnly["Authorization"])

        val formatted = HttpClientSupport.formatHttpFile(doc.variables, doc.requests)
        val reparsed = HttpClientSupport.parseHttpFile(formatted)
        assertEquals(doc.variables, reparsed.variables)
        assertEquals(2, reparsed.requests.size)
        assertEquals(first.body.trim(), reparsed.requests[0].body.trim())
        assertEquals("Get users", reparsed.requests[1].name)
    }

    @Test
    fun generatesSampleJsonBodyFromPydanticModelWithNestedAndDefaults() {
        val source =
            """
            from typing import Optional, Literal
            from pydantic import BaseModel, Field

            class Address(BaseModel):
                city: str
                zip_code: str = "101000"

            class UserCreate(BaseModel):
                name: str = Field(min_length=1)
                age: int = 18
                active: bool = True
                role: Literal["admin", "user"] = "user"
                tags: list[str] = []
                address: Address
                bio: Optional[str] = None
                model_config = {"extra": "forbid"}
            """.trimIndent()
        val json = HttpClientSupport.sampleBodyForModel(source, "UserCreate")
        assertNotNull(json)
        val element =
            kotlinx.serialization.json.Json
                .parseToJsonElement(json)
        val obj = element as kotlinx.serialization.json.JsonObject
        assertEquals("example", obj["name"].toString().trim('"'))
        assertEquals(18, (obj["age"] as kotlinx.serialization.json.JsonPrimitive).content.toInt())
        assertEquals(true, (obj["active"] as kotlinx.serialization.json.JsonPrimitive).content.toBoolean())
        assertEquals("user", (obj["role"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertTrue(obj["address"] is kotlinx.serialization.json.JsonObject)
        assertEquals("city", (obj["address"] as kotlinx.serialization.json.JsonObject).keys.first())
        assertFalse("model_config" in obj.keys)
        assertTrue(HttpClientSupport.prettyJsonOrSelf("{\"a\":1}").contains("\n"))
    }
}

class HttpClientEngineLiveTest {
    @Test
    fun stdlibEngineCapturesSuccessAnd422BodiesWithAuthHeaders() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            val reqBody = ex.requestBody.bufferedReader().readText()
            val status = if (auth == "Bearer good-token") 201 else 422
            val respBody =
                if (status ==
                    201
                ) {
                    "{\"echo\":$reqBody,\"ok\":true}"
                } else {
                    "{\"detail\":[{\"msg\":\"unauthorized\"}]}"
                }
            ex.responseHeaders.add("Content-Type", "application/json")
            val bytes = respBody.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val engine = HttpClientEngine(JvmProcessExecutor())
            runBlocking {
                val ok =
                    engine
                        .send(
                            python,
                            System.getProperty("java.io.tmpdir"),
                            HttpRequestSpec(
                                "1",
                                "ok",
                                "POST",
                                "http://127.0.0.1:$port/api",
                                mapOf("Authorization" to "Bearer good-token"),
                                "{\"x\":1}",
                            ),
                        ).getOrThrow()
                assertEquals(201, ok.statusCode)
                assertTrue(ok.body.contains("\"ok\":true"), ok.body)
                assertTrue(ok.elapsedMs >= 0)

                val unauthorized =
                    engine
                        .send(
                            python,
                            System.getProperty("java.io.tmpdir"),
                            HttpRequestSpec(
                                "2",
                                "bad",
                                "POST",
                                "http://127.0.0.1:$port/api",
                                mapOf("Authorization" to "Bearer wrong"),
                                "{}",
                            ),
                        ).getOrThrow()
                assertEquals(422, unauthorized.statusCode)
                assertTrue("unauthorized" in unauthorized.body)

                val refused =
                    engine.send(
                        python,
                        System.getProperty("java.io.tmpdir"),
                        HttpRequestSpec("3", "ref", "GET", "http://127.0.0.1:1/none", emptyMap(), ""),
                    )
                assertTrue(refused.isFailure)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun fullLoopFastApiServerBodyTemplateDotEnvAuthAndResponseModelGeneration() =
        runBlocking {
            val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
            assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
            val dir = Files.createTempDirectory("jp-http-e2e").toRealPath().toFile()
            var serverProc: Process? = null
            try {
                val port = ServerSocket(0).use { it.localPort }
                val modelSource =
                    """
                    from pydantic import BaseModel

                    class Item(BaseModel):
                        name: str
                        price: float = 5.0
                    """.trimIndent()
                File(dir, "models.py").writeText(modelSource)
                File(dir, ".env").writeText("APP_API_TOKEN=top-secret-token\n")
                File(dir, "app.py").writeText(
                    """
                    import os
                    from fastapi import FastAPI, Header, HTTPException
                    from pydantic import BaseModel
                    from models import Item

                    app = FastAPI()

                    @app.post("/items", status_code=201)
                    def create_item(item: Item, authorization: str = Header(default="")):
                        expected = "Bearer " + os.environ.get("APP_API_TOKEN", "")
                        if authorization != expected:
                            raise HTTPException(status_code=401, detail="bad token")
                        return {"name": item.name, "total": item.price * 2, "currency": "EUR"}
                    """.trimIndent(),
                )

                val executor = JvmProcessExecutor()
                val env = pythonToolEnvironment(python, dir.path)
                assertEquals("top-secret-token", env["APP_API_TOKEN"], ".env token must be loaded into process env")
                serverProc =
                    ProcessBuilder(python, "-m", "uvicorn", "app:app", "--host", "127.0.0.1", "--port", port.toString())
                        .directory(dir)
                        .apply {
                            environment().putAll(env)
                            redirectErrorStream(true)
                        }.start()

                val engine = HttpClientEngine(executor)
                val bodyTemplate = HttpClientSupport.sampleBodyForModel(modelSource, "Item")
                assertNotNull(bodyTemplate)

                val spec =
                    HttpClientSpecFactory.authedJson(
                        url = "http://127.0.0.1:$port/items",
                        body = bodyTemplate,
                    )
                val resolved = HttpClientSupport.substituteSpec(spec, mapOf("TOKEN" to (env["APP_API_TOKEN"] ?: "")))

                var response: HttpResponseData? = null
                withTimeoutRetry {
                    val r = engine.send(python, dir.path, resolved)
                    if (r.isSuccess) {
                        response = r.getOrThrow()
                        true
                    } else {
                        false
                    }
                }

                val finalResp = checkNotNull(response)
                assertEquals(201, finalResp.statusCode, finalResp.body)
                assertTrue("\"currency\":\"EUR\"".replace(" ", "") in finalResp.body.replace(" ", ""), finalResp.body)

                // Unauthenticated request returns 401 with FastAPI detail body.
                val unauth =
                    engine
                        .send(
                            python,
                            dir.path,
                            spec.copy(
                                headers =
                                    mapOf("Content-Type" to "application/json"),
                                url = "http://127.0.0.1:$port/items",
                            ),
                        ).getOrThrow()
                assertEquals(401, unauth.statusCode)
                assertTrue("bad token" in unauth.body)

                // Generate Pydantic model from JSON response and verify real Pydantic validates against it.
                val generated =
                    su.kidoz.jetaprog.plugins.python.frameworks.PydanticSupport
                        .jsonToModel(
                            finalResp.body,
                            "Receipt",
                        ).getOrThrow()
                File(dir, "generated_receipt.py").writeText(generated)
                val checkScript =
                    File(dir, "check_model.py").apply {
                        writeText(
                            "import json\nfrom generated_receipt import Receipt\nfrom pathlib import Path\n" +
                                "obj = Receipt.model_validate(json.loads(Path(${pyQuote(
                                    dir.path + "/resp.json",
                                )}).read_text()))\n" +
                                "print('MODEL_OK', obj.currency, obj.total)\n",
                        )
                    }
                File(dir, "resp.json").writeText(finalResp.body)
                val checkResult =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(python, checkScript.absolutePath),
                                workingDirectory = dir.path,
                                standardInput = "",
                            ),
                        ).getOrThrow()
                assertEquals(0, checkResult.exitCode, checkResult.stderr)
                assertTrue("MODEL_OK EUR" in checkResult.stdout, checkResult.stdout)
            } finally {
                serverProc?.destroyForcibly()
                serverProc?.waitFor(5, TimeUnit.SECONDS)
                dir.deleteRecursively()
            }
        }

    private suspend fun withTimeoutRetry(block: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + 25_000
        while (System.currentTimeMillis() < deadline) {
            if (block()) return
            delay(400)
        }
    }

    private fun pyQuote(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private object HttpClientSpecFactory {
        fun authedJson(
            url: String,
            body: String,
        ): HttpRequestSpec =
            HttpRequestSpec(
                id = "authed",
                name = "authed",
                method = "POST",
                url = url,
                headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer {{TOKEN}}"),
                body = body,
            )
    }
}

@androidx.compose.ui.test.ExperimentalTestApi
class HttpClientUiTest {
    @org.junit.jupiter.api.Test
    fun rendersRequestResponseAndDispatchesSend() =
        androidx.compose.ui.test.v2.runComposeUiTest {
            val intents = mutableListOf<HttpClientIntent>()
            val state =
                HttpClientState(
                    method = "POST",
                    url = "http://localhost:8000/items",
                    response =
                        HttpResponseData(
                            201,
                            "Created",
                            mapOf("Content-Type" to "application/json"),
                            "{\"ok\":true}",
                            12,
                        ),
                )
            setContent {
                su.kidoz.jetaprog.app.ui.theme.JetaProgTheme {
                    HttpClientContent(state, { intents.add(it) })
                }
            }
            onNodeWithText("HTTP 201", substring = true).assertIsDisplayed()
            onNodeWithText("Send").performClick()
            assertTrue(HttpClientIntent.Send in intents)
        }
}
