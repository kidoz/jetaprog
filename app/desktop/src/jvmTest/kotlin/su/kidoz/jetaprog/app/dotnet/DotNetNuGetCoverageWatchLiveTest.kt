package su.kidoz.jetaprog.app.dotnet

import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.build.dotnet.DotNetCoverageRunner
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWatchRunner
import su.kidoz.jetaprog.build.dotnet.NuGetClient
import su.kidoz.jetaprog.build.dotnet.NuGetVersionCatalog
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertTrue

class DotNetNuGetCoverageWatchLiveTest {
    private fun findDotNet(): File? =
        sequenceOf(
            File("/opt/homebrew/bin/dotnet"),
            File("/usr/local/bin/dotnet"),
            File("/usr/bin/dotnet"),
        ).firstOrNull { it.isFile && it.canExecute() }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_DOTNET_NETWORK_TESTS", matches = "1")
    fun realNuGetAuditOutdatedVulnerableAndVersionCatalog() =
        runBlocking<Unit> {
            val dotnet = findDotNet()
            assumeTrue(dotnet != null)
            val cli = dotnet!!.absolutePath
            val root = Files.createTempDirectory("nuget-audit-live").toRealPath().toFile()
            try {
                val project = root.resolve("Audit.csproj")
                project.writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup><ItemGroup><PackageReference Include="Newtonsoft.Json" Version="11.0.1" /></ItemGroup></Project>""",
                )
                val processes = JvmProcessExecutor()
                val tools = DotNetToolchain(cli = cli)
                val restore =
                    processes
                        .execute(
                            listOf(cli, "restore", project.path),
                            root.path,
                            emptyMap(),
                            180_000,
                        ).getOrThrow()
                assertTrue(restore.isSuccess, restore.stdout + restore.stderr)

                val client = NuGetClient(processes, tools)
                val outdated = client.outdated(project.path, project.path, includeTransitive = true)
                assertTrue(outdated.isNotEmpty(), "expected outdated packages for Newtonsoft.Json 11.0.1")
                assertTrue(outdated.any { it.id == "Newtonsoft.Json" && !it.latestVersion.isNullOrBlank() })

                val vulns = client.vulnerable(project.path, project.path)
                assertTrue(
                    vulns.any {
                        it.id == "Newtonsoft.Json" && it.vulnerabilities.isNotEmpty()
                    },
                    "expected vulnerabilities on Newtonsoft.Json 11.0.1: $vulns",
                )

                val versions = NuGetVersionCatalog().versions("Serilog", prerelease = false)
                assertTrue(versions.isNotEmpty(), "expected Serilog versions from NuGet flat container")
                assertTrue(
                    '-' !in versions.first(),
                    "stable list should not lead with prerelease version: ${versions.first()}",
                )
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_DOTNET_NETWORK_TESTS", matches = "1")
    fun coverletCoverageRunnerProducesReportWithHits() =
        runBlocking<Unit> {
            val dotnet = findDotNet()
            assumeTrue(dotnet != null)
            val cli = dotnet!!.absolutePath
            val root = Files.createTempDirectory("coverage-live").toRealPath().toFile()
            try {
                val libDir = root.resolve("Lib").apply { mkdirs() }
                libDir.resolve("Lib.csproj").writeText(
                    "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>",
                )
                libDir.resolve("Calculator.cs").writeText(
                    "public class Calculator { public int Add(int a, int b) => a + b; public int Sub(int a, int b) => a - b; }\n",
                )
                val testDir = root.resolve("Tests").apply { mkdirs() }
                val project = testDir.resolve("Tests.csproj")
                project.writeText(
                    """
                    <Project Sdk="Microsoft.NET.Sdk">
                      <PropertyGroup><TargetFramework>net10.0</TargetFramework><IsTestProject>true</IsTestProject><Nullable>enable</Nullable></PropertyGroup>
                      <ItemGroup>
                        <ProjectReference Include="../Lib/Lib.csproj" />
                        <PackageReference Include="Microsoft.NET.Test.Sdk" Version="17.11.1" />
                        <PackageReference Include="xunit" Version="2.9.2" />
                        <PackageReference Include="xunit.runner.visualstudio" Version="2.8.2" />
                        <PackageReference Include="coverlet.collector" Version="6.0.2" />
                      </ItemGroup>
                    </Project>
                    """.trimIndent(),
                )
                testDir.resolve("Tests.cs").writeText(
                    "public class Tests { [Xunit.Fact] public void Adds() { Xunit.Assert.Equal(5, new Calculator().Add(2, 3)); } }\n",
                )
                val target =
                    DotNetTarget(
                        path = project.path,
                        framework = "net10.0",
                        executable = false,
                        test = true,
                        assembly = "Tests",
                        language = "14.0",
                        output = root.resolve("bin/Debug/net10.0/Tests.dll").path,
                    )
                val report =
                    DotNetCoverageRunner(JvmProcessExecutor(), DotNetToolchain(cli = cli))
                        .run(project.path, target)
                        .getOrThrow()
                assertTrue(report.totalLines > 0, "expected instrumented lines: $report")
                assertTrue(report.coveredLines > 0, "expected covered lines: $report")
                assertTrue(
                    report.files.any { it.path.endsWith("Calculator.cs") },
                    report.files.map { it.path }.toString(),
                )
                assertTrue(
                    report.files.all { java.io.File(it.path).isFile },
                    "coverage paths must resolve to real files: ${report.files.map { it.path }}",
                )
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun dotnetWatchStartsStreamsOutputAndStopsCleanly() =
        runBlocking<Unit> {
            val dotnet = findDotNet()
            assumeTrue(dotnet != null)
            val cli = dotnet!!.absolutePath
            val root = Files.createTempDirectory("watch-live").toRealPath().toFile()
            val lines = Collections.synchronizedList(mutableListOf<String>())
            try {
                val project = root.resolve("WatchApp.csproj")
                project.writeText(
                    "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>",
                )
                root.resolve("Program.cs").writeText("System.Console.WriteLine(\"WATCH_APP_STARTED\");\n")
                val runner = DotNetWatchRunner(JvmProcessExecutor(), DotNetToolchain(cli = cli))
                val scope =
                    kotlinx.coroutines.CoroutineScope(
                        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
                    )
                try {
                    val session =
                        runner
                            .start(root.path, project.path, test = false, scope = scope) { line ->
                                lines += line
                            }.getOrThrow()
                    withTimeout(90_000) {
                        while (lines.none { it.contains("WATCH_APP_STARTED") || it.contains("watch") }) {
                            if (!session.isRunning) error("dotnet watch exited early: $lines")
                            delay(300)
                        }
                    }
                    assertTrue(session.isRunning, "dotnet watch should stay running while app runs")
                    session.close()
                    kotlinx.coroutines.delay(500)
                    assertTrue(!session.isRunning, "watch session should be closed after close()")
                } finally {
                    scope.cancel()
                }
            } finally {
                root.deleteRecursively()
            }
        }
}
