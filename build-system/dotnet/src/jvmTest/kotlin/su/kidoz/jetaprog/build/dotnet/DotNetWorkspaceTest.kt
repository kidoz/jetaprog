package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotNetWorkspaceTest {
    private val root = Files.createTempDirectory("dotnet model ").toRealPath().toFile()
    private val discovery = DotNetDiscovery(JvmFileSystem())

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun solutionScopeAndMultipleEntries() =
        runBlocking {
            val library = root.resolve("Lib & Co.csproj")
            library.writeText("""<Project Sdk="Microsoft.NET.Sdk" />""")
            val app = root.resolve("Other.csproj")
            app.writeText("""<Project><PropertyGroup><OutputType>Exe</OutputType></PropertyGroup></Project>""")
            val slnx = root.resolve("Only library.slnx")
            slnx.writeText(
                """<Solution><Folder Name="/src/"><Project Path="Lib &amp; Co.csproj"/></Folder></Solution>""",
            )
            val selected = discovery.scan(root.path)
            assertEquals(library.path, selected.targets.single().path)
            assertEquals(listOf("src"), selected.solutionFolders[library.path])
            assertNull(selected.startup)
            assertNull(selected.project(root.path)?.projectPath)
            val classic = root.resolve("Other.sln")
            classic.writeText("""Project("{A}") = "Other", "Other.csproj", "{B}"""")
            assertNull(discovery.scan(root.path).entry)
            assertEquals(app.path, discovery.scan(root.path, classic.path).startup?.path)
            assertEquals(app.path, discovery.scan(root.path, app.path).entry)
            slnx.writeText(
                """<!DOCTYPE Solution [<!ENTITY x "Other.csproj">]><Solution><Project Path="&x;"/></Solution>""",
            )
            val invalid = discovery.scan(root.path, slnx.path)
            assertNotNull(invalid.problem)
            assertNull(invalid.startup)
        }

    @Test
    fun classicAndXmlSolutionsPreserveNestedFoldersAndDeclareReferencesBeforeSync() =
        runBlocking {
            val app = root.resolve("App.csproj")
            app.writeText(
                """<Project><ItemGroup>
                <PackageReference Include="A"><Version>1.2</Version></PackageReference>
                <ProjectReference Include="lib\Utils.csproj"/>
                <FrameworkReference Include="Microsoft.AspNetCore.App"/>
                <Reference Include="Local, Version=1.0"/>
                <Compile Include="Other.cs" Link="Shared/Alias.cs"/>
                <Compile Include="**/*.cs"/>
                </ItemGroup><ItemGroup Condition="false"><PackageReference Include="Hidden"/></ItemGroup></Project>""",
            )
            val classic = root.resolve("App.sln")
            val folder = "{2150E333-8FDC-42A3-9474-1A3956D46DE8}"
            classic.writeText(
                """Project("$folder") = "Services", "Services", "{A}"
                Project("$folder") = "Billing", "Billing", "{B}"
                Project("{CS}") = "App", "App.csproj", "{C}"
                GlobalSection(NestedProjects) = preSolution
                    {C} = {B}
                    {B} = {A}
                EndGlobalSection""",
            )
            val xml = root.resolve("App.slnx")
            xml.writeText(
                """<Solution><Folder Name="/Services/Billing/"><Project Path="App.csproj"/></Folder></Solution>""",
            )
            for (file in listOf(classic, xml)) {
                val model = discovery.scan(root.path, file.path)
                assertEquals(listOf("Services", "Billing"), model.solutionFolders[app.path])
                val target = model.targets.single()
                assertEquals(listOf(PackageReference("A", "1.2")), target.packages)
                assertEquals(listOf(root.resolve("lib/Utils.csproj").path), target.references)
                assertEquals(listOf("Microsoft.AspNetCore.App"), target.frameworkReferences)
                assertEquals(listOf("Local"), target.assemblyReferences)
                assertEquals(mapOf(root.resolve("Other.cs").path to "Shared/Alias.cs"), target.sourceLinks)
                assertEquals(target.sourceLinks.keys, target.sources)
            }
        }

    @Test
    fun passiveMultiTargetRequiresExplicitFramework() =
        runBlocking {
            val app = root.resolve("App.csproj")
            app.writeText(
                """<Project><PropertyGroup><OutputType>Exe</OutputType>
                <TargetFrameworks>net10.0;net11.0</TargetFrameworks></PropertyGroup></Project>""",
            )
            val workspace = discovery.scan(root.path)
            assertNull(workspace.startup)
            assertFalse(workspace.evaluated)
            assertEquals("14.0", workspace.select(app.path, "net10.0").startup?.language)
            assertEquals("15.0", workspace.select(app.path, "net11.0").startup?.language)
        }

    @Test
    fun installedSdkEvaluatesImportsAndCentralVersionsWithoutBuilding() =
        runBlocking {
            val processes = JvmProcessExecutor()
            val installed =
                processes
                    .execute(listOf("dotnet", "--list-sdks"), workingDirectory = root.path)
                    .getOrNull()
                    ?.stdout
                    .orEmpty()
                    .lines()
                    .map { it.substringBefore(' ') }
            for (major in listOf("10", "11")) {
                val sdk = installed.lastOrNull { it.startsWith("$major.") && '-' !in it } ?: continue
                root.resolve("global.json").writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}}""")
                val frameworks = if (major == "11") "net10.0;net11.0" else "net10.0"
                root.resolve("Directory.Build.props").writeText(
                    """<Project><Import Project="Local.props"/><PropertyGroup>
                <OutputType>Exe</OutputType><TargetFrameworks>$frameworks</TargetFrameworks>
                </PropertyGroup></Project>""",
                )
                root.resolve("Local.props").writeText(
                    """<Project><PropertyGroup><AssemblyName>Imported</AssemblyName></PropertyGroup></Project>""",
                )
                root.resolve("Directory.Packages.props").writeText(
                    """<Project><PropertyGroup><ManagePackageVersionsCentrally>true</ManagePackageVersionsCentrally></PropertyGroup>
                <ItemGroup><PackageVersion Include="X" Version="2.0.0" /><PackageVersion Include="Unused" Version="3.0.0" /></ItemGroup></Project>""",
                )
                val source = root.resolve("Program.cs").apply { writeText("System.Console.WriteLine(1);") }
                val app = root.resolve("The App.csproj")
                app.writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><ItemGroup>
                    <PackageReference Include="X"/>
                    <Compile Update="Program.cs" Link="Shared/Entry.cs"/>
                    <Reference Include="Demo.Library"/>
                    </ItemGroup></Project>""",
                )
                root.resolve("Demo.slnx").writeText(
                    """<Solution><Folder Name="/Services/"><Project Path="The App.csproj"/></Folder></Solution>""",
                )
                val passive = discovery.scan(root.path)
                assertNull(passive.startup)
                val model = MsBuildEvaluator(processes).evaluate(passive)
                assertEquals(listOf("Services"), model.solutionFolders[app.path])
                assertEquals(frameworks.split(';'), model.targets.map { it.framework })
                for (target in model.targets) {
                    val selected = model.select(app.path, target.framework)
                    assertEquals(target, selected.compilation(source.path))
                    assertEquals(sdk, target.sdkVersion)
                    assertTrue("Microsoft.NETCore.App" in target.frameworkReferences)
                    assertTrue("Demo.Library" in target.assemblyReferences)
                    assertEquals("Shared/Entry.cs", target.sourceLinks[source.path]?.replace('\\', '/'))
                    assertEquals(if (target.framework == "net10.0") "14.0" else "15.0", target.language)
                    assertEquals(PackageReference("X", "2.0.0"), target.packages.single())
                    assertEquals("Imported", target.assembly)
                    assertTrue(target.output.orEmpty().endsWith("Imported.dll"))
                    assertTrue(target.runnable)
                }
                assertFalse(root.resolve("bin").exists())
                assertFalse(root.resolve("obj").exists())
            }
        }
}
