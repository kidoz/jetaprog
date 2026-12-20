package su.kidoz.jetaprog.app.build

import su.kidoz.jetaprog.app.ui.editor.gutterTargets
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CSharpRunPointsTest {
    private val path = "/repo/Linked.cs"
    private val app = DotNetTarget("/repo/App.csproj", "net10.0", true, false, "App", "14.0", sources = setOf(path))

    @Test
    fun entryPointsRespectSignaturesNamespacesAndStartupObject() {
        val points =
            csharpRunPoints(
                """
                using System.Threading.Tasks;
                namespace Tools;
                static class A {
                    private static async Task<int> Main(string[] args) { return 1; }
                }
                class B { static int Main() => 0; }
                """.trimIndent(),
            )
        assertNull(points.entryLine(null))
        assertEquals(4, points.entryLine("Tools.A"))
        assertEquals(6, points.entryLine("Tools.B"))
        assertNull(points.entryLine("Unrelated"))
        assertNull(csharpRunPoints("class C { public void Main() {} static int Main(int i) => i; }").entryLine(null))
        assertNull(csharpRunPoints("class C { static async void Main() {} }").entryLine(null))
        assertEquals(1, csharpRunPoints("struct C { static void Main() {} }").entryLine(null))
    }

    @Test
    fun topLevelTakesPrecedenceAndSkipsUsingCommentsAndAttributes() {
        val source =
            """
            // static void Main() {}
            #nullable enable
            global using System;
            using Text = System.String;
            [assembly: CLSCompliant(true)]
            Console.WriteLine("[Fact] void Fake() {}");
            class Ignored { static void Main() {} }
            """.trimIndent()
        val points = csharpRunPoints(source)
        assertEquals(6, points.entryLine(null))
        assertTrue(points.tests.isEmpty())
        assertNull(csharpRunPoints("/* Main() */ public sealed record Item(string Name);").entryLine(null))
    }

    @Test
    fun testDeclarationsMatchQualifiedAdapterNamesAndDataRowsOnly() {
        val points =
            csharpRunPoints(
                """
                namespace Tests {
                  public class A {
                    [Xunit.FactAttribute] public void Sum() {}
                    [Theory, InlineData(2)]
                    public void Value(int input) {}
                    [NUnit.Framework.TestCase(1)] public void Other(int n) {}
                    [TestMethod] public async Task More() {}
                    [DataTestMethod] public void Legacy() {}
                    // [Test] public void Fake() {}
                    public string Text = "[Fact] public void Hidden() {}";
                  }
                }
                """.trimIndent(),
            )
        assertEquals(listOf(2, 3, 5, 6, 7, 8), points.testLines().map { it.first })
        val rows =
            listOf(
                "Tests.A.Value(1)",
                "Tests.A.Value(2)",
                "Tests.A.Sum",
                "Tests.AExtra.Sum",
                "Other.A.Value",
                "Tests.A.Nested.Value",
            ).map {
                DotNetTest(it)
            }
        assertEquals(rows.take(2), CSharpTest("Tests.A", "Value").select(rows))
        assertEquals(rows.take(3), CSharpTest("Tests.A", null).select(rows))
        val platform = DotNetTest("Sum", "opaque", platform = true)
        val method = CSharpTest("Tests.A", "Sum")
        assertTrue(method.select(listOf(platform)).isEmpty())
        assertEquals("opaque", method.select(listOf(platform.copy(qualifiedName = "Tests.A.Sum"))).single().selector)
    }

    @Test
    fun linkedFilesAndProfilesOnlyLaunchTheChosenCompilation() {
        val other = app.copy(path = "/repo/Second.csproj", framework = "net11.0")
        val workspace =
            DotNetWorkspace(entry = "/repo/Demo.slnx", targets = listOf(app, other), evaluated = true, startup = other)
        val settings =
            ConfigurationSettings.DotNetRun(
                projectPath = app.path,
                programArguments = listOf("one"),
                launchProfile = "Local",
            )
        val config =
            RunConfiguration(ConfigurationId.generate(), "Local", ConfigurationType.DOTNET_RUN, settings = settings)
        val state =
            ConfigurationState(listOf(config, config.copy(id = ConfigurationId.generate(), name = "Other")), config.id)
        val points = csharpRunPoints("System.Console.WriteLine(1);")
        val launched = mutableListOf<RunConfiguration>()

        fun markers(value: DotNetWorkspace) =
            points.gutterTargets(
                path,
                "/repo",
                value,
                state,
                null,
                { launched.add(it.target) },
                { error("Unexpected test") },
            )
        val choices = markers(workspace).getValue(1)
        assertEquals(2, choices.size)
        choices.first().launch(false)
        assertEquals(settings.copy(targetFramework = app.framework), launched.single().settings)
        choices.last().launch(true)
        val debug = assertIs<ConfigurationSettings.DotNetDebug>(launched.last().settings)
        assertEquals(other.path, debug.projectPath)
        assertEquals(other.framework, debug.targetFramework)
        assertTrue(markers(workspace.copy(evaluated = false)).isEmpty())
        assertTrue(markers(workspace.copy(loading = true)).isEmpty())
        assertTrue(markers(workspace.copy(targets = listOf(app.copy(executable = false)))).isEmpty())
        assertTrue(markers(workspace.copy(targets = listOf(app.copy(sources = emptySet())))).isEmpty())
    }
}
