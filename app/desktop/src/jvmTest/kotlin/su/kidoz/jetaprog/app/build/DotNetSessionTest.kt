package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.PackageReference
import su.kidoz.jetaprog.build.dotnet.nuGetChange
import su.kidoz.jetaprog.configuration.ConfigurationManager
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.JvmConfigurationStorage
import su.kidoz.jetaprog.configuration.discovery.ConfigurationDiscovery
import su.kidoz.jetaprog.configuration.discovery.ProjectDetector
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotNetSessionTest {
    private val root = Files.createTempDirectory("dotnet session ").toRealPath().toFile()
    private val fs = JvmFileSystem()
    private val processes = JvmProcessExecutor()

    @AfterTest
    fun cleanup() {
        val key = UUID.nameUUIDFromBytes(root.path.toByteArray())
        Preferences.userRoot().node("su/kidoz/jetaprog/dotnet/$key").removeNode()
        root.deleteRecursively()
    }

    @Test
    fun selectedFrameworkSurvivesReopeningAndRefreshPreservesEdits() =
        runBlocking {
            val app = root.resolve("App.csproj")
            app.writeText(
                """<Project><PropertyGroup><TargetFrameworks>net10.0;net11.0</TargetFrameworks>
                <OutputType>Exe</OutputType></PropertyGroup></Project>""",
            )
            val solution = root.resolve("Demo.slnx")
            solution.writeText("""<Solution><Project Path="App.csproj"/></Solution>""")
            root.resolve("Other.slnx").writeText("<Solution/>")
            val changes = Channel<DotNetWorkspace>(Channel.UNLIMITED)

            fun session() = DotNetSession(root.path, fs, processes, this, { false }) { changes.send(it) }
            val model = session()
            model.initialize(null)
            assertNull(model.state.value.entry)
            model.dispatch(DotNetIntent.Open(solution.path))
            val selected = withTimeout(5000) { changes.receive() }
            assertNull(selected.startup)
            model.dispatch(DotNetIntent.Startup(selected.targets.last()))
            assertEquals("net11.0", withTimeout(5000) { changes.receive() }.startup?.framework)
            val reopened = session()
            reopened.initialize(null)
            assertEquals(solution.path, reopened.state.value.entry)
            assertEquals(
                "net11.0",
                reopened.state.value.startup
                    ?.framework,
            )
            reopened.dispatch(DotNetIntent.Sync)
            assertFalse(withTimeout(5000) { changes.receive() }.evaluated)

            val discovery = ConfigurationDiscovery(ProjectDetector(fs) { reopened.state.value })
            val storage = JvmConfigurationStorage()
            val manager = ConfigurationManager(storage)
            assertNotNull(manager.initialize(root.path).getOrThrow())
            val actions = discovery.dotNetConfigurations(root.path)
            val run = assertNotNull(manager.refreshDotNet(actions).activeConfiguration)
            assertEquals("net11.0", assertIs<ConfigurationSettings.DotNetRun>(run.settings).targetFramework)
            val edited = run.copy(name = "My application")
            assertNotNull(manager.updateConfiguration(edited).getOrThrow())
            assertEquals(listOf(edited), manager.refreshDotNet(emptyList()).configurations)
            assertEquals(listOf(edited), storage.load(root.path).getOrThrow().configurations)
        }

    @Test
    fun nuGetRemovalRechecksSharedVersionAndRefreshesTheSolution() =
        runBlocking {
            val installed =
                processes
                    .execute(listOf("dotnet", "--list-sdks"), workingDirectory = root.path)
                    .getOrNull()
                    ?.stdout
                    .orEmpty()
            val major =
                listOf("11", "10").firstOrNull { sdk -> installed.lines().any { it.startsWith("$sdk.") } }
                    ?: return@runBlocking
            val app = root.resolve("App.csproj")
            val solution = root.resolve("App.slnx")
            val props = root.resolve("Directory.Packages.props")
            solution.writeText("""<Solution><Project Path="App.csproj"/></Solution>""")
            app.writeText(
                """<Project Sdk="Microsoft.NET.Sdk">
                <PropertyGroup><TargetFramework>net$major.0</TargetFramework></PropertyGroup>
                <ItemGroup><PackageReference Include="Sample.Widget"/></ItemGroup></Project>""",
            )
            props.writeText(
                """<Project><PropertyGroup><ManagePackageVersionsCentrally>true</ManagePackageVersionsCentrally>
                </PropertyGroup>
                <ItemGroup><PackageVersion Include="Sample.Widget" Version="1.0.0"/></ItemGroup></Project>""",
            )
            root.resolve("NuGet.Config").writeText(
                """<configuration><packageSources><clear/></packageSources></configuration>""",
            )
            val changes = Channel<DotNetWorkspace>(Channel.UNLIMITED)
            val model = DotNetSession(root.path, fs, processes, this, { true }) { changes.send(it) }
            model.initialize(solution.path)
            assertFailsWith<IllegalStateException> { model.searchPackages("Sample", false, false) }
            model.dispatch(DotNetIntent.Sync)
            val synced = withTimeout(30000) { changes.receive() }
            val removal = synced.nuGetChange(app.path, "Sample.Widget", null)
            assertFailsWith<IllegalStateException> { model.applyPackage(removal) { it == app.path } }
            val original = props.readText()
            props.writeText(original.replace("1.0.0", "2.0.0"))
            assertFailsWith<IllegalStateException> { model.applyPackage(removal) { false } }
            assertTrue("Sample.Widget" in app.readText())
            props.writeText(original)
            model.applyPackage(removal) { false }
            val refreshed = withTimeout(30000) { changes.receive() }
            assertNull(refreshed.problem)
            assertTrue(
                refreshed.targets
                    .single()
                    .packages
                    .isEmpty(),
            )
            assertEquals(original, props.readText())
        }

    @Test
    fun linkedFilesAndCentralPackagesFollowActiveCompilation() =
        runBlocking {
            val source = root.resolve("Shared.cs").path
            val app =
                DotNetTarget(
                    path = root.resolve("App.csproj").path,
                    framework = "net10.0",
                    executable = true,
                    test = false,
                    assembly = "Demo",
                    language = "14.0",
                    sources = setOf(source),
                    packages = listOf(PackageReference("Sample", "1.2.3")),
                )
            val other = app.copy(framework = "net11.0", language = "preview")
            var state = DotNetWorkspace(targets = listOf(app, other), evaluated = true)
            val service = WorkspaceBuildModelService(root.path, dotNet = { state }) { null }
            assertNull(service.languageLevel(source, "csharp"))
            state = state.select(app.path, "net10.0")
            assertEquals("14.0", service.languageLevel(source, "csharp")?.version)
            state = state.select(app.path, "net11.0").copy(problem = "SDK missing")
            val level = assertNotNull(service.languageLevel(source, "csharp"))
            assertTrue(level.preview && level.stale)
            assertEquals("net11.0", level.sourceSet)
            assertEquals("1.2.3", service.dependencies().single().version)
            val provider = MsBuildCompletion { state }
            assertEquals("Sample", provider.candidates("""<PackageReference Include=""" + "\"").single().label)
            assertTrue(provider.candidates("<").any { it.label == "PackageVersion" })
            assertTrue(provider.candidates("<TargetFrameworks>net10.0;").any { it.label == "net11.0" })
        }

    @Test
    fun trustedEvaluationRefreshAndDebugUseImportedSettings() =
        runBlocking {
            val installed =
                processes
                    .execute(listOf("dotnet", "--list-sdks"), workingDirectory = root.path)
                    .getOrNull()
                    ?.stdout
                    .orEmpty()
            if (installed.lines().none { it.startsWith("11.") }) return@runBlocking
            val app = root.resolve("App.csproj")
            app.writeText("""<Project Sdk="Microsoft.NET.Sdk" />""")
            val props = root.resolve("Directory.Build.props")
            props.writeText(
                """<Project><PropertyGroup><TargetFramework>net11.0</TargetFramework>
                <OutputType>Exe</OutputType><AssemblyName>Imported</AssemblyName>
                <OutputPath>custom/</OutputPath></PropertyGroup></Project>""",
            )
            val changes = Channel<DotNetWorkspace>(Channel.UNLIMITED)
            val model = DotNetSession(root.path, fs, processes, this, { true }) { changes.send(it) }
            model.initialize(app.path)
            assertNull(model.state.value.startup)
            model.dispatch(DotNetIntent.Sync)
            val workspace = withTimeout(30000) { changes.receive() }
            val target = assertNotNull(workspace.startup, workspace.problem)
            val actions =
                ConfigurationDiscovery(
                    ProjectDetector(fs) { model.state.value },
                ).dotNetConfigurations(root.path)
            val debug = actions.single { it.type == ConfigurationType.DOTNET_DEBUG }
            val output = root.resolve("custom/net11.0/Imported.dll")
            assertEquals(output.path, target.output)
            output.parentFile.mkdirs()
            output.createNewFile()
            assertEquals(
                output.path,
                assertIs<ConfigurationSettings.DotNetDebug>(model.prepare(debug).settings).programPath,
            )
            props.writeText(props.readText().replace("Imported", "Renamed"))
            model.fileChanged(props.path, true)
            assertEquals("Renamed", withTimeout(30000) { changes.receive() }.startup?.assembly)
            props.writeText("<Project>")
            model.fileChanged(props.path, true)
            val failed = withTimeout(30000) { changes.receive() }
            assertNotNull(failed.problem)
            assertEquals("Renamed", failed.startup?.assembly)
        }
}
