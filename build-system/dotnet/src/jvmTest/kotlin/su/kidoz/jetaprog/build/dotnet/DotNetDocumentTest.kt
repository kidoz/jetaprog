package su.kidoz.jetaprog.build.dotnet

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DotNetDocumentTest {
    private val root = Files.createTempDirectory("editor dotnet").toFile()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private fun inspect(
        name: String,
        text: String,
        state: DotNetWorkspace = DotNetWorkspace(),
    ): DotNetDocument = DotNetDocument.analyze(root.resolve(name).path, text, root.path, state)

    @Test
    fun msBuildAllowsCustomItemsAndCheckedImportsAndReportsExactOffsets() {
        val valid = """<Project xmlns="http://schemas.microsoft.com/developer/msbuild/2003">
            <PropertyGroup><MyProperty>1</MyProperty></PropertyGroup>
            <ItemGroup><Custom Include="@(Input)"/><PackageReference Include="A" /></ItemGroup>
            <Import Project="absent.props" Condition="Exists('absent.props')"/>
            <Import Project="$(Folder)/a.props"/><Import Project="*.props"/>
            <Target Name="Build"><ItemGroup><Custom><Extra>yes</Extra></Custom></ItemGroup></Target>
            </Project>"""
        assertTrue(inspect("App.csproj", valid).issues.isEmpty())
        val typo = "\uFEFF<Project>\r\n  <PropertyGrop/>\r\n</Project>"
        val issue = inspect("Directory.Build.props", typo).issues.single()
        assertEquals("PropertyGrop", typo.substring(issue.start, issue.end))
        assertEquals("PropertyGroup", issue.replacement)
        val pair = "<Project><PropertyGrop><Key>x</Key></PropertyGrop></Project>"
        val rename = inspect("App.props", pair).issues.single()
        assertEquals(pair.lastIndexOf("PropertyGrop"), rename.closingStart)
        assertTrue(inspect("App.csproj", "<Project><ItemGroup><Foo/></ItemGroup></Project>").issues.isNotEmpty())
        assertTrue(inspect("App.props", "<Project><Import/></Project>").issues.isNotEmpty())
        assertTrue(inspect("App.props", "<Project><Import Project='Other.props'/></Project>").issues.single().warning)
        assertTrue(
            inspect(
                "App.props",
                "<Project><PropertyGroup><TargetFramework>a;b</TargetFramework></PropertyGroup></Project>",
            ).issues.single().warning,
        )
    }

    @Test
    fun xmlDoesNotExpandEntitiesOrReadExternalFiles() {
        val entity = """<!DOCTYPE Project [<!ENTITY x SYSTEM "file:///missing">]><Project>&x;</Project>"""
        for (invalid in listOf(entity, "<Project>", "<Solution/>", "")) {
            assertTrue(inspect("App.csproj", invalid).issues.any { !it.warning })
        }
        val link = inspect("App.csproj", """<Project><Import Project="../outside.props"/></Project>""")
        assertTrue(link.links.isEmpty() && link.issues.isEmpty())
    }

    @Test
    fun centralVersionsUseEvaluatedOwnership() {
        val policy = NuGetPolicy(central = true, versions = mapOf("a" to "1.0"))
        val target = DotNetTarget(root.resolve("App.csproj").path, null, false, false, "App", null, nuGet = policy)
        val state = DotNetWorkspace(targets = listOf(target), evaluated = true)
        val project = """<Project><ItemGroup><PackageReference Include="A"/>
            <PackageReference Include="B"/></ItemGroup></Project>"""
        assertTrue(
            inspect("App.csproj", project, state)
                .issues
                .single()
                .message
                .endsWith("B"),
        )
        assertTrue(inspect("App.csproj", project, state.copy(evaluated = false)).issues.isEmpty())
        val props = """<Project><ItemGroup><PackageVersion Include="X" Version="1"/>
            <PackageVersion Include="x" Version="2"/></ItemGroup></Project>"""
        assertTrue(inspect("Directory.Packages.props", props).issues.single().warning)
    }

    @Test
    fun xmlSolutionsCheckPathsGloballyAndRespectLogicalFolders() {
        root.resolve("App.csproj").writeText("<Project/>")
        val text = """<Solution><Folder Name="/src/"><Project Path="App.csproj"/></Folder>
            <Project Path="./App.csproj"/></Solution>"""
        val parsed = inspect("App.slnx", text)
        assertEquals(2, parsed.links.size)
        assertTrue(
            parsed.issues
                .single()
                .message
                .contains("Duplicate"),
        )
        val invalid = inspect("App.slnx", "<Solution><Folder Name='src'/><Projec/><Project/></Solution>")
        assertEquals(3, invalid.issues.size)
        assertEquals("Project", invalid.issues[1].replacement)
        assertFalse(inspect("App.slnx", "<Project/>").issues.single().warning)
    }

    @Test
    fun solutionFilterResolvesTwoDifferentBaseDirectoriesAndEscapedPaths() {
        root.resolve("src").mkdir()
        val app = root.resolve("src/App.csproj").apply { writeText("<Project/>") }
        root.resolve("Demo.slnx").writeText("""<Solution><Project Path="src/App.csproj"/></Solution>""")
        val text = """{"solution":{"path":"../Demo.slnx","projects":["src\\App.csproj", "src/Other.csproj"]}}"""
        val filter = inspect("filters/App.slnf", text)
        assertEquals(app.path, filter.links.last().file)
        val issue = filter.issues.single()
        assertEquals("src/Other.csproj", text.substring(issue.start, issue.end))
        assertTrue(issue.message.contains("absent"))
        val compatible = """{/*ok*/"solution":{"path":"Demo.slnx","projects":[],}}"""
        assertEquals(2, inspect("App.slnf", compatible).issues.count { it.warning })
        val target = DotNetTarget(app.path, null, false, false, "App", null, sdkVersion = "11.0.101")
        val sdk11 = DotNetWorkspace(targets = listOf(target), evaluated = true)
        assertTrue(inspect("App.slnf", compatible, sdk11).issues.isEmpty())
        for (invalid in listOf("{}", "{", "[]", "{\"solution\":{\"path\":12,\"projects\":null}}", "/*")) {
            assertTrue(inspect("App.slnf", invalid).issues.any { !it.warning })
        }
    }

    @Test
    fun classicSolutionChecksGuidsAndBlockBalance() {
        val header = "Microsoft Visual Studio Solution File, Format Version 12.00\r\n"
        val id = "{FAE04EC0-301F-11D3-BF4B-00C04F79EFBC}"
        val record = "Project(\"$id\") = \"App\", \"App.csproj\", \"$id\"\r\n"
        root.resolve("App.csproj").writeText("<Project/>")
        val valid = header + record + "EndProject\r\nGlobal\r\nEndGlobal\r\n"
        assertTrue(inspect("App.sln", valid).issues.isEmpty())
        assertEquals(2, inspect("App.sln", valid + record).issues.size)
        assertTrue(inspect("App.sln", header + record.replace(id, "bad")).issues.any { it.message == "Invalid GUID" })
        assertTrue(inspect("App.sln", "junk").issues.isNotEmpty())
    }

    @Test
    fun parsesSdkTenAndElevenLocations() {
        val diagnostic = assertNotNull(MsBuildDiagnostics.parse("App.csproj(2,4): warning MSB1234: message", root.path))
        assertEquals(root.resolve("App.csproj").path, diagnostic.path)
        assertEquals(2, diagnostic.line)
        assertEquals(4, diagnostic.column)
        assertTrue(diagnostic.warning)
        val unlocated =
            assertNotNull(MsBuildDiagnostics.parse("MSBUILD : error MSB4067: Error.  App.csproj", root.path))
        assertEquals(diagnostic.path, unlocated.path)
        assertEquals(null, unlocated.line)
    }
}
