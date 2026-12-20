package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.viewmodel.DebugViewModel
import su.kidoz.jetaprog.build.dotnet.DotNetTestClient
import su.kidoz.jetaprog.build.dotnet.DotNetTestDebugger
import su.kidoz.jetaprog.build.dotnet.DotNetTestRequest
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.MsBuildEvaluator
import su.kidoz.jetaprog.build.dotnet.TestOutcome
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Set JETAPROG_NETCOREDBG to the adapter executable and install both SDKs to exercise real test hosts. */
@EnabledIfEnvironmentVariable(named = "JETAPROG_NETCOREDBG", matches = ".+")
class DotNetTestDebugTest {
    private val processes = JvmProcessExecutor()

    // A reused SDK build server can retain a sibling fixture's temporary NuGet paths after cleanup.
    private val tools =
        DotNetToolchain(
            debugger = System.getenv("JETAPROG_NETCOREDBG"),
            environment = mapOf("DOTNET_CLI_USE_MSBUILD_SERVER" to "0", "MSBUILDDISABLENODEREUSE" to "1"),
        )

    @Test
    fun vstest() = exercise(platform = false)

    @Test
    fun microsoftTestingPlatform() = exercise(platform = true)

    private fun exercise(platform: Boolean) =
        runBlocking {
            val root = Files.createTempDirectory("Test debug ").toRealPath().toFile()
            val service = DebugService(processes, this) { tools }
            val model = DebugViewModel(service, root.path, JvmFileSystem())
            val client = DotNetTestClient(processes, tools, DotNetTestDebugger(model::attachTestHost))
            try {
                val sdks =
                    processes
                        .execute(
                            listOf("dotnet", "--list-sdks"),
                            workingDirectory = root.path,
                        ).getOrThrow()
                        .stdout
                for (major in listOf("10", "11")) {
                    val sdk = sdks.lines().last { it.startsWith("$major.") }.substringBefore(' ')
                    val folder = root.resolve(major).apply { mkdir() }
                    val project = createProject(folder, sdk, platform)
                    val file = folder.resolve("MathTests.cs").path
                    val evaluator = MsBuildEvaluator(processes, tools)
                    val target = evaluator.evaluate(DotNetWorkspace(entry = project)).targets.single()
                    val request = if (platform && major == "10") DotNetTestRequest.All else DotNetTestRequest.Discover
                    val listed = client.execute(project, target, request)
                    val test = listed.single { it.name.endsWith("Sum") }
                    val selected = DotNetTestRequest.Selected(listOf(test), debug = true)
                    val breakpoint = SourceLocation(file, 5)
                    val added = model.perform(DebugIntent.ToggleBreakpoint(file, 5))
                    val conditional = added.breakpoints.single().copy(condition = "left == 20")
                    model.perform(DebugIntent.ApplyBreakpoints(listOf(conditional), emptySet()))
                    withTimeout(45000) {
                        val result = async { client.execute(project, target, selected) }
                        model.state.first { it.stoppedAt == breakpoint && it.variableValues["left"] == "20" }
                        model.perform(DebugIntent.OpenQuickEvaluate("left + 22"))
                        val evaluation = model.perform(DebugIntent.EvaluateExpression("left + 22"))
                        assertEquals("42", evaluation.quickEvaluation?.result)
                        model.perform(DebugIntent.CloseQuickEvaluate)
                        model.perform(DebugIntent.StepOver)
                        model.state.first {
                            it.stoppedAt == SourceLocation(file, 6) &&
                                it.variableValues["result"] == "42"
                        }
                        model.perform(DebugIntent.Resume)
                        assertEquals(TestOutcome.PASSED, result.await().single().outcome)
                        assertTrue(service.sessions.value.isEmpty())
                    }
                    if (major == "11") {
                        withTimeout(45000) {
                            val run = async { client.execute(project, target, selected) }
                            model.state.first { it.stoppedAt == breakpoint }
                            model.perform(DebugIntent.Stop)
                            run.join()
                            assertTrue(run.isCancelled)
                            assertTrue(service.sessions.value.isEmpty())
                        }
                    }
                    model.perform(DebugIntent.ToggleBreakpoint(file, 5))
                    val known =
                        if (platform &&
                            major == "11"
                        ) {
                            client.execute(project, target, DotNetTestRequest.All)
                        } else {
                            listed
                        }
                    val group = CSharpTest("MathTests", null).select(known)
                    assertEquals(2, group.size, known.toString())
                    val debugClass = DotNetTestRequest.Selected(group, debug = true)
                    val results = withTimeout(45000) { client.execute(project, target, debugClass) }
                    assertEquals(2, results.size)
                    assertTrue(results.all { it.outcome == TestOutcome.PASSED })
                }
            } finally {
                model.dispose()
                service.dispose()
                root.deleteRecursively()
            }
        }

    private fun createProject(
        root: File,
        sdk: String,
        platform: Boolean,
    ): String {
        val runner = if (platform) ""","test":{"runner":"Microsoft.Testing.Platform"}""" else ""
        root.resolve("global.json").writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}$runner}""")
        val packages =
            if (platform) {
                """<PackageReference Include="MSTest" Version="4.0.2"/>
            <PackageReference Include="Microsoft.Testing.Extensions.TrxReport" Version="2.0.2"/>"""
            } else {
                """<PackageReference Include="Microsoft.NET.Test.Sdk" Version="18.9.0"/>
            <PackageReference Include="xunit" Version="2.9.3"/>
            <PackageReference Include="xunit.runner.visualstudio" Version="3.1.5"/>"""
            }
        val extra = if (platform) "<OutputType>Exe</OutputType><EnableMSTestRunner>true</EnableMSTestRunner>" else ""
        val project = root.resolve("Demo.csproj")
        project.writeText(
            """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup>
            <TargetFramework>net${sdk.substringBefore('.')}.0</TargetFramework>
            <IsTestProject>true</IsTestProject>
            $extra</PropertyGroup><ItemGroup>$packages</ItemGroup></Project>""",
        )
        val header = if (platform) "using Microsoft.VisualStudio.TestTools.UnitTesting; [TestClass]" else "using Xunit;"
        val test = if (platform) "TestMethod" else "Fact"
        root.resolve("MathTests.cs").writeText(
            """$header
            public class MathTests {
                [$test] public void Sum() {
                    int left = 20;
                    int result = left + 22;
                    if (result != 42) throw new System.Exception();
                }
                [$test] public void Another() {}
            }
            ${if (platform) "[TestClass]" else ""}
            public class DifferentTests {
                [$test] public void Other() { throw new System.Exception("Wrong test"); }
            }""",
        )
        return project.path
    }
}
