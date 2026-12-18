package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class PythonAdapterTest {
    @Test
    fun debugpyLaunchesPytestWithSelectedExecutable() =
        runBlocking {
            val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
            assumeTrue(python.isNotEmpty(), "Set JETAPROG_TEST_PYTHON to a Python with pytest and debugpy.")
            val dir = Files.createTempDirectory("pytest debug").toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val debug = DebugService(JvmProcessExecutor(), scope)
            try {
                dir.resolve("test_env.py").writeText(
                    """
                    import sys
                    from pathlib import Path
                    def test_selected():
                        Path('result').write_text(sys.executable)
                    """.trimIndent(),
                )
                val target =
                    RunConfiguration(
                        ConfigurationId.generate(),
                        "pytest",
                        ConfigurationType.PYTHON,
                        settings =
                            ConfigurationSettings.Python(
                                "",
                                pythonInterpreter = python,
                                module = "pytest",
                                scriptArguments = listOf("test_env.py::test_selected"),
                            ),
                    )
                withTimeout(30000) {
                    assertNotNull(debug.startDebugSession(target, dir.path).getOrThrow())
                    while (!dir.resolve("result").isFile) delay(50)
                    assertEquals(python, dir.resolve("result").readText())
                }
            } finally {
                debug.dispose()
                scope.cancel()
                dir.deleteRecursively()
            }
        }
}
