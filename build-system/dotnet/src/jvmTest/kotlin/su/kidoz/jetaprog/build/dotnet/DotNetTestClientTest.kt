package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DotNetTestClientTest {
    @Test
    fun filtersUseExactNamesAndCannotExpandAnEmptySelection() {
        val test = DotNetTest("Suite.Case(1|2)")
        assertEquals(
            listOf("--filter", """FullyQualifiedName=Suite.Case\(1\|2\)"""),
            testFilter(listOf(test), false),
        )
        assertFailsWith<IllegalArgumentException> { DotNetTestRequest.Selected(emptyList()) }
        assertFailsWith<IllegalArgumentException> { DotNetTestRequest.Selected(listOf(test, test), debug = true) }
        assertFailsWith<IllegalArgumentException> { testFilter(listOf(test.copy(selector = null)), false) }
        assertFailsWith<IllegalArgumentException> { testFilter(listOf(test), true) }
    }

    @Test
    fun rejectsAnUnrelatedProcessEvenWhenTheOutputLooksLikeATestHost() =
        runBlocking {
            val prompt = "Waiting for debugger to attach... Process Id: ${ProcessHandle.current().pid()}, Name: java"
            val command =
                if (File.separatorChar == '\\') {
                    listOf("cmd.exe", "/d", "/c", "echo $prompt & set /p wait=")
                } else {
                    listOf("sh", "-c", "echo '$prompt'; read -r wait")
                }
            val config = ProcessConfig(command, timeoutMillis = 5000)
            val failure =
                assertFailsWith<IllegalStateException> {
                    debugTest(JvmProcessExecutor(), config, platform = true) { _, _ ->
                        error("Unexpected attachment")
                    }
                }
            assertTrue(failure.message.orEmpty().contains("does not belong"))
        }

    @Test
    fun combinesDataRowsAndKeepsFailureDetails() {
        val trx = """
            <TestRun xmlns="http://microsoft.com/schemas/VisualStudio/TeamTest/2010">
            <Results>
            <UnitTestResult testId="1" testName="Sum(1)" outcome="Passed" duration="00:00:00.0100000"/>
            <UnitTestResult testId="2" testName="Sum(2)" outcome="Failed" duration="00:00:01.1000000">
            <Output><ErrorInfo><Message>Expected 2</Message>
            <StackTrace>at Test.cs:line 8</StackTrace></ErrorInfo></Output>
            </UnitTestResult></Results>
            <TestDefinitions><UnitTest id="1"><TestMethod className="App.Tests" name="Sum"/></UnitTest>
            <UnitTest id="2"><TestMethod className="App.Tests" name="Sum"/></UnitTest></TestDefinitions></TestRun>
        """
        val method = parseTestReport(trx, false).single()
        assertEquals("App.Tests.Sum", method.selector)
        assertEquals(TestOutcome.FAILED, method.outcome)
        assertEquals(1110L, method.cases.sumOf { it.durationMs })
        assertEquals("Expected 2\nat Test.cs:line 8", method.cases.last().details)
        assertEquals(listOf("1", "2"), parseTestReport(trx, true).map { it.selector })
        assertFailsWith<IllegalArgumentException> { parseTestReport("<!DOCTYPE TestRun><TestRun/>", false) }
    }

    @Test
    fun platformDiscoveryUsesIdsOnlyWhenProvided() {
        val json = """build output
            {"version":"1.0","testContainers":[{"tests":[{"uid":"123","displayName":"Sum"}]}]}"""
        val test = platformTests(json, true).single()
        assertEquals(listOf("--filter-uid", "123"), testFilter(listOf(test), true))
        val legacy = platformTests("Discovered 1 test in assembly - Demo\n  Sum\n\nDiscovered 1 test.", false)
        assertEquals(listOf(test.copy(selector = null)), legacy)
    }

    /** Opt in with JETAPROG_DOTNET_TESTS=1 and both SDKs installed. */
    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_DOTNET_TESTS", matches = "1")
    fun realAdaptersDiscoverRunAndRerun() =
        runBlocking {
            val root = Files.createTempDirectory("Test Explorer ").toRealPath().toFile()
            try {
                val processes = JvmProcessExecutor()
                val sdks =
                    processes
                        .execute(
                            listOf("dotnet", "--list-sdks"),
                            workingDirectory = root.path,
                        ).getOrThrow()
                        .stdout
                val tools = DotNetToolchain(environment = mapOf("DOTNET_CLI_TELEMETRY_OPTOUT" to "1"))
                val client = DotNetTestClient(processes, tools)
                val evaluator = MsBuildEvaluator(processes, tools)
                for (major in listOf("10", "11")) {
                    val sdk = sdks.lines().last { it.startsWith("$major.") }.substringBefore(' ')
                    for (adapter in Adapter.entries) {
                        val project = adapter.project(root.resolve("$major-$adapter").apply { mkdir() }, major, sdk)
                        val target = evaluator.evaluate(DotNetWorkspace(entry = project.path)).targets.single()
                        val listed = client.execute(project.path, target, DotNetTestRequest.Discover)
                        assertTrue(listed.any { it.name.endsWith("Passing") }, listed.toString())
                        val tests = client.execute(project.path, target, DotNetTestRequest.All)
                        assertEquals(5, tests.sumOf { it.cases.size })
                        assertEquals(1, tests.count { it.outcome == TestOutcome.SKIPPED })
                        val failed = tests.single { it.outcome == TestOutcome.FAILED }
                        assertTrue("Test failure" in failed.cases.single().details)
                        val selected = listed.firstOrNull { "Parameters" in it.name && it.selector != null } ?: failed
                        val rerun = client.execute(project.path, target, DotNetTestRequest.Selected(listOf(selected)))
                        assertEquals(selected.selector, rerun.single().selector)
                    }
                }
            } finally {
                root.deleteRecursively()
            }
        }

    private enum class Adapter {
        XUNIT,
        NUNIT,
        MSTEST,
        PLATFORM,
        ;

        fun project(
            root: File,
            major: String,
            sdk: String,
        ): File {
            val mtp = this == PLATFORM
            val runner = if (mtp) ""","test":{"runner":"Microsoft.Testing.Platform"}""" else ""
            root.resolve("global.json").writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}$runner}""")
            val refs =
                when (this) {
                    XUNIT -> mapOf("xunit" to "2.9.3", "xunit.runner.visualstudio" to "3.1.5")
                    NUNIT -> mapOf("NUnit" to "3.14.0", "NUnit3TestAdapter" to "4.5.0")
                    MSTEST -> mapOf("MSTest.TestFramework" to "4.0.2", "MSTest.TestAdapter" to "4.0.2")
                    PLATFORM -> mapOf("MSTest" to "4.0.2", "Microsoft.Testing.Extensions.TrxReport" to "2.0.2")
                }
            val packages = if (mtp) refs else refs + ("Microsoft.NET.Test.Sdk" to "18.9.0")
            val extra = if (mtp) "<OutputType>Exe</OutputType><EnableMSTestRunner>true</EnableMSTestRunner>" else ""
            val items =
                packages.entries.joinToString("") { (name, version) ->
                    """<PackageReference Include="$name" Version="$version"/>"""
                }
            val file = root.resolve("Sample.csproj")
            file.writeText(
                """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><TargetFramework>net$major.0</TargetFramework>
                <IsTestProject>true</IsTestProject>$extra</PropertyGroup><ItemGroup>$items</ItemGroup></Project>""",
            )
            val header =
                when (this) {
                    XUNIT -> "using Xunit;"
                    NUNIT -> "using NUnit.Framework;"
                    else -> "using Microsoft.VisualStudio.TestTools.UnitTesting; [TestClass]"
                }
            val (test, ignore, data) =
                when (this) {
                    XUNIT -> {
                        listOf("Fact", """Fact(Skip="Later")""", "Theory, InlineData(1), InlineData(2)")
                    }

                    NUNIT -> {
                        listOf(
                            "Test",
                            """Test, Ignore("Later")""",
                            "TestCase(1), TestCase(2)",
                        )
                    }

                    else -> {
                        listOf(
                            "TestMethod",
                            "TestMethod, Ignore",
                            "TestMethod, DataRow(1), DataRow(2)",
                        )
                    }
                }
            root.resolve("Tests.cs").writeText(
                """$header public class MathTests {
                [$test] public void Passing() {}
                [$test] public void Failing() { Assert.Fail("Test failure"); }
                [$ignore] public void Pending() {}
                [$data] public void Parameters(int n) { _ = n; }
                }""",
            )
            return file
        }
    }

    @Test
    fun dotPrologDetailedResultsKeepPredicateSelectorsAndFailureDetails() {
        val output =
            """
            passed test_ok
              from /tmp/Tests.dll (net10.0|arm64)
            failed pricing:test_empty
              missing price
            Test run summary: Failed!
              total: 2
            """.trimIndent()
        val tests = prologTestResults(output)
        assertEquals(TestOutcome.PASSED, tests.first().outcome)
        assertEquals(TestOutcome.FAILED, tests.last().outcome)
        assertEquals(
            "missing price",
            tests
                .last()
                .cases
                .single()
                .details,
        )
        assertEquals(listOf("--filter-uid", "prolog:pricing:test_empty/0"), testFilter(listOf(tests.last()), true))
        assertFailsWith<IllegalStateException> { prologTestResults(output.replace("total: 2", "total: 3")) }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_DOTPROLOG_TESTS", matches = "1")
    fun realPrologPredicatesAreIndividuallySelectable() =
        runBlocking {
            val root = Files.createTempDirectory("Prolog Tests ").toRealPath().toFile()
            try {
                root.resolve("global.json").writeText("""{"test":{"runner":"Microsoft.Testing.Platform"}}""")
                root.resolve("tests.pl").writeText("test_ok :- true.\ntest_bad :- fail.\n")
                val project = root.resolve("Tests.dplproj")
                project.writeText(
                    """
                    <Project Sdk="Microsoft.NET.Sdk">
                    <Sdk Name="DotProlog.Sdk" Version="0.16.1" />
                    <PropertyGroup><TargetFramework>net10.0</TargetFramework><OutputType>Exe</OutputType>
                    <DotPrologTestProject>true</DotPrologTestProject></PropertyGroup>
                    <ItemGroup><PackageReference Include="DotProlog.Testing" Version="0.16.1" /></ItemGroup>
                    </Project>
                    """.trimIndent(),
                )
                val processes = JvmProcessExecutor()
                val tools = DotNetToolchain()
                val client = DotNetTestClient(processes, tools)
                val model = MsBuildEvaluator(processes, tools).evaluate(DotNetWorkspace(entry = project.path))
                val target = model.targets.single()
                assertTrue(root.resolve("tests.pl").path in target.sources)
                val tests = client.execute(project.path, target, DotNetTestRequest.Discover)
                assertEquals(listOf("test_bad", "test_ok"), tests.map { it.name })
                val all = client.execute(project.path, target, DotNetTestRequest.All)
                assertEquals(listOf(TestOutcome.FAILED, TestOutcome.PASSED), all.map { it.outcome })
                val selected = DotNetTestRequest.Selected(listOf(tests.last()))
                assertEquals("test_ok", client.execute(project.path, target, selected).single().name)
            } finally {
                root.deleteRecursively()
            }
        }
}
