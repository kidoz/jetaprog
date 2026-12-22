package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.DotEnv
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FastApiRuntimeEndToEndTest {
    @Test
    fun uvicornServesRequestsWithDotEnvAndEmitsStructguruJsonLogs() =
        runBlocking {
            val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
            assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON to run live FastAPI test")

            val root = Files.createTempDirectory("fastapi-live").toRealPath().toFile()
            val port = ServerSocket(0).use { it.localPort }
            val logs = Collections.synchronizedList(mutableListOf<String>())
            var process: Process? = null
            try {
                File(root, ".env").writeText("STRUCTGURU_SERVICE=e2e-service\nAPP_SECRET_LABEL=loaded-from-dotenv\n")
                File(root, "main.py").writeText(
                    """
                    import os
                    from fastapi import FastAPI
                    from pydantic import BaseModel
                    from structguru import configure, logger
                    from structguru.integrations.asgi import StructguruMiddleware

                    configure(format="json", level="INFO")
                    app = FastAPI(title="LiveE2E")
                    app.add_middleware(StructguruMiddleware, log_request=True)

                    class ItemOut(BaseModel):
                        item_id: int
                        service_label: str

                    @app.get("/items/{item_id}", response_model=ItemOut)
                    def get_item(item_id: int) -> ItemOut:
                        logger.info("Serving {item_id}", item_id=item_id)
                        return ItemOut(item_id=item_id, service_label=os.environ.get("APP_SECRET_LABEL", "missing"))

                    @app.get("/health")
                    def health() -> dict:
                        return {"ok": True}
                    """.trimIndent(),
                )

                val runConfig =
                    FastApiRunConfigs.buildUvicornConfiguration(
                        app = FastApiAppCandidate("main", "app", false, File(root, "main.py").path, 12),
                        pythonExecutable = python,
                        rootDirectory = root.path,
                        port = port,
                        reload = false,
                    )
                val pySettings = runConfig.settings as ConfigurationSettings.Python
                assertEquals("uvicorn", pySettings.module)
                val mergedEnv = DotEnv.mergedEnvironment(pySettings, root.path)
                assertEquals("loaded-from-dotenv", mergedEnv["APP_SECRET_LABEL"])

                val command = listOf(python, "-m", "uvicorn") + pySettings.scriptArguments
                val pb = ProcessBuilder(command).directory(root).redirectErrorStream(true)
                pb.environment().putAll(mergedEnv)
                val proc = pb.start()
                process = proc
                Thread {
                    proc.inputStream.bufferedReader().useLines { seq ->
                        seq.forEach { logs.add(it) }
                    }
                }.apply {
                    isDaemon = true
                    start()
                }

                val runner = PythonAstRunner(JvmProcessExecutor())
                val base = "http://127.0.0.1:$port"
                var ready = false
                val deadline = System.currentTimeMillis() + 25_000L
                while (System.currentTimeMillis() < deadline && !ready) {
                    val probe = runner.httpRequest(python, "GET", "$base/health", "", root.path)
                    if (probe.startsWith("HTTP 200")) ready = true else Thread.sleep(300)
                }
                assertTrue(ready, "Server did not become ready. Logs:\n${logs.joinToString("\n")}")

                val response = runner.httpRequest(python, "GET", "$base/items/42", "", root.path)
                assertTrue(response.startsWith("HTTP 200"), response)
                assertTrue("\"item_id\": 42" in response, response)
                assertTrue("loaded-from-dotenv" in response, response)

                val logDeadline = System.currentTimeMillis() + 8_000L
                var matchingRecords: List<Map<String, String>> = emptyList()
                while (System.currentTimeMillis() < logDeadline && matchingRecords.isEmpty()) {
                    val snapshot = synchronized(logs) { logs.toList() }
                    matchingRecords =
                        snapshot.mapNotNull { line ->
                            StructguruLogParser.parseLine(line)?.takeIf { "request_id" in it.fields }?.fields
                        }
                    if (matchingRecords.isEmpty()) Thread.sleep(200)
                }
                assertTrue(
                    matchingRecords.isNotEmpty(),
                    "No structguru JSON records with request_id parsed. Raw output:\n${synchronized(
                        logs,
                    ) { logs.joinToString("\n") }}",
                )
            } finally {
                process?.destroy()
                process?.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
                process?.destroyForcibly()
                root.deleteRecursively()
            }
        }
}
