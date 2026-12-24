package su.kidoz.jetaprog.app.build

import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.MsBuildEvaluator
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotNetToolsTest {
    private val home = Files.createTempDirectory("Tool paths ").toFile()

    @AfterTest
    fun cleanup() {
        home.deleteRecursively()
    }

    private fun executable(path: String): File =
        home.resolve(path).apply {
            parentFile.mkdirs()
            createNewFile()
            setExecutable(true)
        }

    @Test
    fun detectsToolsAndReportsSdksWithoutLaunchingOptionalExecutables() =
        runBlocking {
            val cli = executable("bin/dotnet.exe")
            val roslyn = executable(".dotnet/tools/roslyn-language-server.exe")
            val debug = executable("custom folder/debugger.exe")
            home.resolve("bin/host/fxr").mkdirs()
            val locator = DotNetTools(mapOf("PATH" to cli.parent), home, windows = true)
            val executor = mockk<ProcessExecutor>()
            val config = slot<ProcessConfig>()
            val output = "10.0.405 [C:/SDK files]\r\n11.0.100-preview.1 [C:/SDK files]\r\n"
            coEvery { executor.executeRaw(capture(config)) } returns Result.success(ProcessResult(0, output, ""))
            val result = locator.inspect(DotNetToolSettings(debugger = debug.path), executor)
            assertEquals(listOf(cli.path, "--list-sdks"), config.captured.command)
            assertEquals(home.path, config.captured.workingDirectory)
            assertEquals(cli.canonicalFile.parent, config.captured.environment["DOTNET_ROOT"])
            assertEquals(listOf("10.0.405", "11.0.100-preview.1"), result.sdks)
            assertEquals(roslyn.path, result.tools.roslyn)
            assertEquals(debug.path, result.tools.debugger)
            assertTrue(result.hasRoslyn && result.hasDebugger)
            assertNull(result.problem)
        }

    @Test
    fun missingOverrideNeverFallsBackToAnotherInstalledSdk() =
        runBlocking {
            val settings = DotNetToolSettings(cli = home.resolve("missing tool").path)
            val result = DotNetTools().inspect(settings, mockk())
            assertEquals(settings.cli, result.tools.cli)
            assertNotNull(result.problem)
            assertFalse(settings.copy(cli = "./dotnet").validPaths())
        }

    @Test
    fun runtimeOnlyAndFailingHostsHaveActionableMessages() =
        runBlocking {
            val settings = DotNetToolSettings(cli = executable("dotnet").path)
            val executor = mockk<ProcessExecutor>()
            coEvery { executor.executeRaw(any()) } returnsMany
                listOf(
                    Result.success(ProcessResult(0, "", "")),
                    Result.success(ProcessResult(1, "", "wrong architecture")),
                )
            val locator = DotNetTools()
            assertTrue(
                locator
                    .inspect(settings, executor)
                    .problem
                    .orEmpty()
                    .contains("No SDKs"),
            )
            assertEquals("wrong architecture", locator.inspect(settings, executor).problem)
        }

    @Test
    fun installedSdkCanBeInspectedByExplicitPath() =
        runBlocking {
            val locator = DotNetTools()
            val cli = locator.resolve(DotNetToolSettings()).cli
            if (!File(cli).isAbsolute) return@runBlocking
            val executor = JvmProcessExecutor()
            val expected =
                executor
                    .execute(listOf(cli, "--list-sdks"), workingDirectory = home.path)
                    .getOrThrow()
                    .stdout
                    .lines()
                    .filter { it.firstOrNull()?.isDigit() == true }
                    .map {
                        it.substringBefore(
                            ' ',
                        )
                    }
            if (expected.isEmpty()) return@runBlocking
            val result = locator.inspect(DotNetToolSettings(cli = cli), executor)
            assertNull(result.problem)
            assertEquals(expected, result.sdks)
            val host = result.tools
            val project = home.resolve("App.csproj")
            project.writeText(
                """<Project Sdk="Microsoft.NET.Sdk">
                <PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup>
                </Project>""",
            )
            for (sdk in expected.filter { it.startsWith("10.") || it.startsWith("11.") }) {
                home.resolve("global.json").writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}}""")
                val workspace = MsBuildEvaluator(executor, host).evaluate(DotNetWorkspace(entry = project.path))
                assertEquals(sdk, workspace.targets.single().sdkVersion)
            }
        }

    @Test
    fun dotPrologResolvesManagedAndNativeServersWithoutExecutingEither() {
        val cli = executable("bin/dotnet")
        val server = executable("bin/dotprolog-lsp")
        val dll = home.resolve("server with spaces.dll").apply { createNewFile() }
        val host = DotNetTools(mapOf("PATH" to cli.parent), home, windows = false)
        val settings = DotNetToolSettings()
        assertEquals(listOf(server.path), host.resolve(settings).dotPrologCommand)
        val managed = host.resolve(settings.copy(dotPrologServer = dll.path, dotPrologStrictIso = true))
        assertEquals(listOf(cli.path, dll.path), managed.dotPrologCommand)
        assertEquals("strict-iso", managed.dotPrologMode)
        assertEquals(cli.path, managed.dotPrologEnvironment["DOTPROLOG_DOTNET_PATH"])
        assertNull(host.resolve(settings.copy(dotPrologServer = home.resolve("missing").path)).dotPrologCommand)
        assertFalse(settings.copy(dotPrologServer = "relative.dll").validPaths())
    }
}
