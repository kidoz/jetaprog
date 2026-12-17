package su.kidoz.jetaprog.app.python

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.dialogs.configuration.parsePythonArguments
import su.kidoz.jetaprog.app.ui.dialogs.configuration.renderPythonArguments
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.build.python.PythonBuildTool
import su.kidoz.jetaprog.build.python.parsePythonManifest
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.PoetryCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PythonToolsTest {
    private val env =
        PythonEnvironment(
            parsePythonManifest("[project]\nname = 'pkg'", "/workspace", uvLock = true),
            "/workspace/.venv/bin/python",
            ".venv",
            "3.12.3",
            null,
            null,
            null,
        )

    @Test
    fun darkEnvironmentChooser() =
        runComposeUiTest {
            val actions = mutableListOf<PythonIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    PythonToolsDialog(PythonToolsState("main.py", env, true), false, false, actions::add)
                }
            }
            onNodeWithText("uv Python 3.12.3").assertIsDisplayed()
            onNodeWithText("Run file").performClick()
            runOnIdle { assertEquals(PythonIntent.Launch(), actions.single()) }
        }

    @Test
    fun lightEnvironmentChooserProtectsUnsavedEdits() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = false) {
                    PythonToolsDialog(PythonToolsState("main.py", env, true), true, true) {}
                }
            }
            onNodeWithText("Save changes before running project commands.").assertIsDisplayed()
            onNodeWithText("Run with uv").assertIsNotEnabled()
        }

    @Test
    fun detectsOptionalCommandsAndShowsOnlyChangedLines() {
        assertEquals(setOf(PoetryCommand.EXPORT), poetryPlugins("  export   Export project\n  run   Run a shell"))
        assertEquals(emptySet(), poetryPlugins("  run   Run a shell"))
        val before = mapOf("uv.lock" to listOf("keep", "old", "tail"))
        val after = mapOf("uv.lock" to listOf("keep", "new", "tail"))
        assertEquals("uv.lock  ·  line 2\n- old\n+ new\n", packageChanges(before, after))
        assertEquals("", packageChanges(before, before))
        assertFailsWith<IllegalArgumentException> {
            env.copy(override = "system", executable = "python3").managerVariables(PythonBuildTool.UV)
        }
    }

    @Test
    fun warnsOnlyOnKnownVersionConflicts() {
        assertTrue(versionWarning("3.10.1", ">=3.11,<4", null) != null)
        assertTrue(versionWarning("3.13", null, "3.12") != null)
        assertEquals(null, versionWarning("3.11.5", ">=3.11,<3.12", "3.11"))
        assertEquals(null, versionWarning("3.12", ">=3.13 || >=3.11", null))
    }

    @Test
    fun commandArgumentsAndPytestNodes() {
        val args = listOf("python", """C:\My Code\app.py""", "a \"quote\"", "", "O'Brien", "α")
        assertEquals(args, parsePythonArguments(renderPythonArguments(args)))
        val nodes =
            pytestTargets(
                "test_math.py",
                "class TestAdd:\n    async def test_one(self): pass\n\ndef test_two(): pass",
            )
        assertEquals("test_math.py::TestAdd::test_one", nodes[2])
        assertEquals("test_math.py::test_two", nodes[4])
        val commands = env.operations("pytest>=8", "test", "gui").associate { it.label to it.args }
        assertEquals(listOf("uv", "add", "--group", "test", "pytest>=8"), commands["Add"])
        assertEquals(listOf("uv", "sync", "--locked", "--group", "test", "--extra", "gui"), commands["Sync"])
    }

    @Test
    fun runAndDebugUseTheSameProjectEnvironment() =
        runBlocking {
            val root = Files.createTempDirectory("python-project").toFile()
            try {
                val windows = java.io.File.separatorChar == '\\'
                val executable = root.resolve(if (windows) "custom/Scripts/python.exe" else "custom/bin/python")
                executable.parentFile.mkdirs()
                executable.createNewFile()
                executable.setExecutable(true)
                root.resolve("custom/pyvenv.cfg").writeText("version = 3.13.1")
                root.resolve("uv.lock").createNewFile()
                val resolver =
                    PythonEnvironments(
                        root.path,
                        JvmFileSystem(),
                        JvmProcessExecutor(),
                        mapOf("UV_PROJECT_ENVIRONMENT" to "custom", "VIRTUAL_ENV" to "/unrelated"),
                    )
                val active = resolver.resolve(resolver.locate(root.resolve("main.py").path))
                val chosen = active.copy(override = executable.path)
                val directory = root.resolve("custom").absolutePath
                assertEquals(mapOf("VIRTUAL_ENV" to directory), chosen.managerVariables(PythonBuildTool.POETRY))
                assertEquals(mapOf("UV_PROJECT_ENVIRONMENT" to directory), chosen.managerVariables(PythonBuildTool.UV))
                assertEquals("3.13.1", active.version)
                assertTrue(active.warning.orEmpty().contains("differs"))
                val target =
                    RunConfiguration(
                        ConfigurationId.generate(),
                        "Demo",
                        ConfigurationType.PYTHON,
                        settings = ConfigurationSettings.Python("main.py"),
                    )
                for (debug in listOf(false, true)) {
                    val prepared = resolver.prepare(target, debug)
                    assertEquals(
                        executable.path,
                        assertIs<ConfigurationSettings.Python>(prepared.settings).pythonInterpreter,
                    )
                }
            } finally {
                root.deleteRecursively()
            }
        }
}
