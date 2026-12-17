package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PythonDebugLaunchTest {
    @Test
    fun pythonModuleRetainsInterpreterArgumentsEnvironmentAndCwd() {
        val settings =
            ConfigurationSettings.Python(
                scriptPath = "ignored.py",
                module = "pytest",
                pythonInterpreter = "/project env/bin/python",
                scriptArguments = listOf("two words.py::test_main"),
                pythonPath = listOf("src"),
                interpreterArguments = listOf("-X", "dev"),
                environment = mapOf("DEBUG" to "true"),
                workingDirectory = "/project",
            )
        val service = DebugService(JvmProcessExecutor(), CoroutineScope(EmptyCoroutineContext))
        val launch = service.buildPythonLaunchArgs(settings, "/other")
        assertEquals(listOf(settings.pythonInterpreter, "-X", "dev"), launch.python)
        assertNull(launch.program)
        assertEquals("pytest", launch.module)
        assertEquals(settings.scriptArguments, launch.args)
        assertEquals(settings.workingDirectory, launch.cwd)
        assertEquals(mapOf("DEBUG" to "true", "PYTHONPATH" to "src"), launch.env)
    }
}
