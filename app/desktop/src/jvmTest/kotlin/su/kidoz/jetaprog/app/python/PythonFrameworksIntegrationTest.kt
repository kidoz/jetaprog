package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.configuration.pythonProblem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StructguruLogParserTest {
    @Test
    fun parsesStructguruJsonLinesFieldsAndSeverity() {
        val line =
            """{"request_id":"req-1","logger":"svc.mod","level":"WARN","severity":4,"timestamp":"2026-12-22T10:00:00Z","service":"checkout","message":"slow request","duration_ms":120}"""
        val record = StructguruLogParser.parseLine(line)
        requireNotNull(record)
        assertEquals("WARNING", record.level)
        assertEquals(30, record.levelRank)
        assertEquals("slow request", record.message)
        assertEquals("req-1", record.fields["request_id"])
        assertEquals("120", record.fields["duration_ms"])
        assertEquals("checkout", record.service)

        assertTrue(StructguruLogParser.hasStructuredLogs(listOf("starting...", line)))
        assertNull(StructguruLogParser.parseLine("2026-01-01 INFO plain text log"))
        assertNull(StructguruLogParser.parseLine("""{"arbitrary":"json without level"}"""))
    }

    @Test
    fun stripsAnsiPrefixAndMapsCriticalSeverity() {
        val json = """{"logger":"a","level":"CRITICAL","severity":2,"timestamp":"T","service":"s","message":"boom"}"""
        val line = "\u001B[32m$json\u001B[0m"
        val record = StructguruLogParser.parseLine(line)
        requireNotNull(record)
        assertEquals("CRITICAL", record.level)
        assertEquals(50, record.levelRank)
    }
}

class FastApiRunConfigsTest {
    @Test
    fun uvicornModuleConfigIsValidForRunnerAndDebugAndHandlesReloadWorkers() {
        val app = FastApiAppCandidate("app.main", "app", factory = false, filePath = "/proj/app/main.py", line = 3)
        val reloadConfig =
            FastApiRunConfigs.buildUvicornConfiguration(
                app,
                "/venv/bin/python",
                "/proj",
                port = 8080,
                reload = true,
                workers = 4,
            )
        val settings = reloadConfig.settings as su.kidoz.jetaprog.configuration.ConfigurationSettings.Python
        assertEquals("uvicorn", settings.module)
        assertNull(settings.pythonProblem)
        assertTrue("--reload" in settings.scriptArguments)
        assertTrue("--workers" !in settings.scriptArguments, "Reload and workers must not be passed together")

        val factory =
            FastApiAppCandidate(
                "app.factory",
                "create_app",
                factory = true,
                filePath = "/proj/app/factory.py",
                line = 5,
            )
        val prod = FastApiRunConfigs.buildUvicornConfiguration(factory, null, "/proj", reload = false, workers = 3)
        val prodSettings = prod.settings as su.kidoz.jetaprog.configuration.ConfigurationSettings.Python
        assertNull(prodSettings.pythonProblem)
        assertTrue("--factory" in prodSettings.scriptArguments)
        assertTrue("--workers" in prodSettings.scriptArguments)
    }
}

class PythonAstRunnerIntegrationTest {
    private val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
    private val runner = PythonAstRunner(JvmProcessExecutor())

    private fun newFastApiProject(): File {
        val root = Files.createTempDirectory("jp-fastapi-project").toFile()
        File(root, "api").apply { mkdirs() }
        File(root, "api/__init__.py").writeText("")
        File(root, "api/items.py").writeText(
            """
            from fastapi import APIRouter
            router = APIRouter(prefix="/items")

            @router.get("/{item_id}")
            def get_item(item_id: int):
                return {"id": item_id}
            """.trimIndent(),
        )
        File(root, "api/users.py").writeText(
            """
            from fastapi import APIRouter
            router = APIRouter(prefix="/users")

            @router.get("")
            def list_users():
                return []
            """.trimIndent(),
        )
        File(root, "main.py").writeText(
            """
            from fastapi import FastAPI
            from api.items import router as items_router
            from api.users import router

            app = FastAPI(title="Demo")
            app.include_router(items_router)
            app.include_router(router, prefix="/v1")

            @app.get("/health")
            def health():
                return {"ok": True}
            """.trimIndent(),
        )
        return root
    }

    @Test
    fun scansCrossFileRoutersAndRunnersAgainstRealProject() =
        runBlocking {
            assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON to a Python interpreter")
            val root = newFastApiProject()
            try {
                val (apps, endpoints) = runner.scan(python, root.absolutePath)
                assertTrue(apps.any { it.module == "main" && it.objectName == "app" && !it.factory })
                assertTrue(endpoints.any { it.method == "GET" && it.path == "/items/{item_id}" })
                assertTrue(endpoints.any { it.method == "GET" && it.path == "/v1/users" })
                assertTrue(endpoints.any { it.path == "/health" })
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun evaluatesRealPydanticSchemaAndFastApiOpenApiAndHttpEndpoint() =
        runBlocking {
            assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON to a Python interpreter")
            val root = newFastApiProject()
            try {
                val modelsFile = File(root, "models.py")
                modelsFile.writeText(
                    """
                    from pydantic import BaseModel, Field

                    class UserModel(BaseModel):
                        name: str
                        age: int = Field(ge=0, default=0)
                    """.trimIndent(),
                )
                val schemaText =
                    runner.pydanticJsonSchema(
                        python,
                        modelsFile.absolutePath,
                        "UserModel",
                        root.absolutePath,
                        listOf(root.absolutePath),
                        emptyMap(),
                    )
                assertTrue("\"title\": \"UserModel\"" in schemaText)
                assertTrue("\"age\"" in schemaText)

                val openApi =
                    runner.openApiSchema(
                        python,
                        File(root, "main.py").absolutePath,
                        "app",
                        false,
                        root.absolutePath,
                        listOf(root.absolutePath),
                        emptyMap(),
                    )
                assertTrue("/health" in openApi && "/items/{item_id}" in openApi)

                // Verify generated model from JSON imports cleanly in real Pydantic.
                val generated =
                    su.kidoz.jetaprog.plugins.python.frameworks.PydanticSupport
                        .jsonToModel(
                            """{"user-name": "alice", "age": 3, "tags": ["x"]}""",
                            "Item",
                        ).getOrThrow()
                val genFile = File(root, "generated_model.py")
                genFile.writeText(generated)
                val genSchema =
                    runner.pydanticJsonSchema(
                        python,
                        genFile.absolutePath,
                        "Item",
                        root.absolutePath,
                        listOf(root.absolutePath),
                        emptyMap(),
                    )
                assertTrue("user-name" in genSchema)
            } finally {
                root.deleteRecursively()
            }
        }
}
