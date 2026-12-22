package su.kidoz.jetaprog.app.plugin

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.viewmodel.ConfigurationViewModel
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationManager
import su.kidoz.jetaprog.configuration.ConfigurationStorage
import su.kidoz.jetaprog.configuration.ConfigurationStorageData
import su.kidoz.jetaprog.configuration.discovery.ConfigurationDiscovery
import su.kidoz.jetaprog.configuration.discovery.ProjectDetector
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageService
import su.kidoz.jetaprog.plugins.cfamily.CPlugin
import su.kidoz.jetaprog.plugins.cfamily.CppPlugin
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.ef.EntityFrameworkPlugin
import su.kidoz.jetaprog.plugins.dotnet.prolog.DotPrologPlugin
import su.kidoz.jetaprog.plugins.go.GoPlugin
import su.kidoz.jetaprog.plugins.javascript.JavaScriptTypeScriptPlugin
import su.kidoz.jetaprog.plugins.meson.MesonPlugin
import su.kidoz.jetaprog.plugins.python.PyprojectPlugin
import su.kidoz.jetaprog.plugins.python.PythonPlugin
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEventServiceImpl
import su.kidoz.jetaprog.plugins.runtime.activation.ContributionRegistryImpl
import su.kidoz.jetaprog.plugins.runtime.activation.LazyPluginActivator
import su.kidoz.jetaprog.plugins.runtime.activation.PluginActivator
import su.kidoz.jetaprog.plugins.runtime.context.ServiceContainer
import su.kidoz.jetaprog.plugins.runtime.manager.BundledPlugin
import su.kidoz.jetaprog.plugins.runtime.manager.JvmPluginManager
import su.kidoz.jetaprog.plugins.runtime.services.CommandServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.WorkspaceServiceImpl
import su.kidoz.jetaprog.plugins.rust.RustPlugin
import su.kidoz.jetaprog.plugins.vala.ValaPlugin
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectPluginsTest {
    @Test
    fun pythonRefreshIncludesEnvironmentChangesAndIgnoresUnrelatedPaths() {
        for (path in listOf(
            ".venv",
            "venv",
            "custom/pyvenv.cfg",
            ".venv/bin",
            ".venv/bin/python",
            "venv/Scripts/python.exe",
            "uv.lock",
        )) {
            assertTrue(File(path).affectsPythonEnvironment(), path)
        }
        for (path in listOf(".venv/lib/package.py", "docs/python", "src/Scripts/python.exe", ".venv/bin/pip")) {
            assertFalse(File(path).affectsPythonEnvironment(), path)
        }
    }

    @Test
    fun pythonIsDemandDrivenAndCanReturnAfterReleaseOrDisable() =
        runTest {
            val services = mockk<ServiceContainer>(relaxed = true)
            val client = mockk<LanguageClient>(relaxed = true)
            val languages = mockk<LanguageService>(relaxed = true)
            every { services.languages } returns languages
            every { services.workspace.rootPath } returns "/demo"
            coEvery { languages.startLanguageServer(any()) } returns client
            val events = ActivationEventServiceImpl(services.workspace)
            lateinit var manager: JvmPluginManager
            val lazy =
                LazyPluginActivator(
                    events,
                    mockk(relaxed = true),
                    PluginActivator { manager.activatePlugin(it) },
                    backgroundScope,
                )
            manager = JvmPluginManager(services, lazy)
            var constructed = 0
            val bundles =
                listOf(
                    BundledPlugin(PythonPlugin.descriptor()) {
                        constructed++
                        PythonPlugin()
                    },
                    BundledPlugin(PyprojectPlugin.descriptor()) { PyprojectPlugin() },
                )
            val documents =
                MutableStateFlow(
                    mapOf(
                        "file:///demo/Program.cs" to "csharp",
                        "file:///demo/Cargo.toml" to "toml",
                    ),
                )
            val disabled = MutableStateFlow(emptySet<String>())
            val host = ProjectPlugins(manager, bundles, idleMillis = 100)
            val commands = MutableStateFlow(0)
            host.start(backgroundScope, documents, disabled, commands, emptySet())
            runCurrent()

            suspend fun status(id: String) =
                host.diagnostics
                    .first()
                    .single { it.id == id }
                    .detail
            assertTrue(status(PYTHON_ID).startsWith("Inactive"))
            assertEquals(0, constructed)
            assertTrue(manager.activePlugins.value.isEmpty())
            documents.value = mapOf("file:///demo/pyproject.toml" to "toml")
            runCurrent()
            assertTrue(manager.isPluginActive(METADATA_ID))
            assertTrue("Open pyproject.toml" in status(METADATA_ID))
            coVerify(exactly = 0) { languages.startLanguageServer(any()) }

            val first = mapOf("file:///demo/a.py" to "python")
            documents.value = first + ("file:///demo/b.pyi" to "python")
            runCurrent()
            documents.value = first
            advanceTimeBy(150)
            assertEquals(1, constructed)
            assertTrue("Open Python document" in status(PYTHON_ID))
            assertTrue("Started in" in status(PYTHON_ID))
            assertFalse(manager.isPluginActive(METADATA_ID))
            documents.value = emptyMap()
            advanceTimeBy(50)
            documents.value = first
            advanceTimeBy(150)
            coVerify(exactly = 0) { client.stop() }
            commands.value = 1
            documents.value = emptyMap()
            advanceTimeBy(150)
            assertTrue(manager.isPluginActive(PYTHON_ID))
            commands.value = 0
            advanceTimeBy(50)
            host.idleMillis.value = 0L
            advanceTimeBy(150)
            assertTrue(manager.isPluginActive(PYTHON_ID))
            assertTrue("Kept loaded" in status(PYTHON_ID))
            host.idleMillis.value = 200L
            advanceTimeBy(150)
            assertTrue(manager.isPluginActive(PYTHON_ID))
            advanceTimeBy(60)
            assertNull(manager.getPlugin(PYTHON_ID))
            coVerify(exactly = 1) { client.stop() }
            documents.value = first
            runCurrent()
            assertEquals(2, constructed)
            host.idleMillis.value = 0L
            disabled.value = setOf(PYTHON_ID)
            runCurrent()
            assertTrue(manager.manifests.isEmpty())
            assertEquals("Disabled in settings", status(PYTHON_ID))
            assertEquals("Required plugin disabled", status(METADATA_ID))
            coVerify(exactly = 2) { client.stop() }
            disabled.value = emptySet()
            runCurrent()
            assertTrue(manager.isPluginActive(PYTHON_ID))
            coVerify(exactly = 3) { languages.startLanguageServer(any()) }
            host.stop()
            manager.shutdown()
            coVerify(exactly = 3) { client.stop() }
        }

    @Test
    fun goServerPrefersPathAndRespectsGoInstallDirectories() {
        val home = Files.createTempDirectory("go home").toFile()
        try {
            val name = GoPlugin.LANGUAGE_SERVER_NAME

            fun install(bin: File): String {
                bin.mkdirs()
                val file = bin.resolve(if (File.separatorChar == '\\') "$name.exe" else name)
                file.createNewFile()
                file.setExecutable(true)
                return file.path
            }
            assertEquals(listOf(name), goServerLaunchers(emptyMap(), home.path))
            val default = install(home.resolve("go/bin"))
            assertEquals(listOf(name, default), goServerLaunchers(emptyMap(), home.path))
            val path = home.resolve("custom")
            val custom = install(path.resolve("bin"))
            val environment = mapOf("GOPATH" to path.path + File.pathSeparator + home.path)
            assertEquals(listOf(name, custom), goServerLaunchers(environment, home.path))
            val bin = home.resolve("tools")
            val explicit = install(bin)
            assertEquals(listOf(name, explicit), goServerLaunchers(environment + ("GOBIN" to bin.path), home.path))
        } finally {
            home.deleteRecursively()
        }
    }

    private data class CommandFixture(
        val manager: JvmPluginManager,
        val commands: CommandServiceImpl,
        val languages: LanguageService,
    )

    private fun TestScope.commandFixture(root: File): CommandFixture {
        val services = mockk<ServiceContainer>(relaxed = true)
        every { services.workspace } returns WorkspaceServiceImpl(JvmFileSystem(), root.path, mockk())
        every { services.editor.activeEditor } returns null
        val languages = services.languages
        val events = ActivationEventServiceImpl(services.workspace)
        val commands = CommandServiceImpl(events)
        every { services.commands } returns commands
        lateinit var manager: JvmPluginManager
        val activator =
            LazyPluginActivator(
                events,
                ContributionRegistryImpl(commands),
                PluginActivator { manager.activatePlugin(it) },
                backgroundScope,
            )
        manager = JvmPluginManager(services, activator)
        return CommandFixture(manager, commands, languages)
    }

    @Test
    fun dotNetCommandsAndCSharpTabsActivateIndependentlyOfProjectFiles() =
        runTest {
            val root = Files.createTempDirectory("dotnet commands").toFile()
            val (manager, commands, languages) = commandFixture(root)
            val manifest = DotNetPlugin.descriptor()
            val bundle =
                BundledPlugin(manifest) {
                    DotNetPlugin({ error("No SDK lookup expected") }) { DotNetWorkspace() }
                }
            val host = ProjectPlugins(manager, listOf(bundle), idleMillis = 100)
            val disabled = MutableStateFlow(emptySet<String>())
            val documents = MutableStateFlow(mapOf("file:///App.csproj" to "msbuild"))
            val ids = listOf("restore", "build", "run", "test", "publish", "pack", "info").map { "dotnet.$it" }
            assertEquals(ids, manifest.contributes.commands.map { it.command })
            val triggers =
                listOf(
                    "csharp",
                    "msbuild",
                    "sln",
                    "slnx",
                    "slnf",
                    "razor",
                    "vb",
                    "fsharp",
                ).map { "onLanguage:$it" }
            assertEquals(triggers + ids.map { "onCommand:$it" }, manifest.activationEvents)
            try {
                host.start(backgroundScope, documents, disabled, commands.runningCommands, emptySet())
                runCurrent()
                assertTrue(manager.isPluginActive(manifest.id))
                documents.value = emptyMap()
                advanceTimeBy(150)
                assertNull(manager.getPlugin(manifest.id))
                assertTrue(commands.getCommands().containsAll(ids))
                for (id in ids - "dotnet.info") {
                    val output = commands.executeCommand(id).toString()
                    assertTrue(output.startsWith("No .NET") || output.startsWith("Select a .NET"), output)
                }
                assertTrue(manager.isPluginActive(manifest.id))
                advanceTimeBy(150)
                assertNull(manager.getPlugin(manifest.id))
                assertTrue(commands.getCommands().containsAll(ids))
                documents.value += "file:///Demo.cs" to "csharp"
                advanceTimeBy(150)
                assertTrue(manager.isPluginActive(manifest.id))
                disabled.value = setOf(manifest.id)
                runCurrent()
                assertTrue(commands.getCommands().none { it in ids })
                disabled.value = emptySet()
                runCurrent()
                assertTrue(manager.isPluginActive(manifest.id))
                documents.value -= "file:///Demo.cs"
                advanceTimeBy(150)
                assertNull(manager.getPlugin(manifest.id))
                coVerify(exactly = 0) { languages.startLanguageServer(any()) }
            } finally {
                host.stop()
                manager.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun efCommandsSurviveIdleReleaseAndRespectTheDotNetDependency() =
        runTest {
            val root = Files.createTempDirectory("EF commands").toFile()
            val (manager, commands, _) = commandFixture(root)
            val workspace = MutableStateFlow(DotNetWorkspace(entry = root.resolve("App.slnx").path))
            val dotNet = BundledPlugin(DotNetPlugin.descriptor()) { DotNetPlugin(selection = { workspace.value }) }
            val ef =
                BundledPlugin(EntityFrameworkPlugin.descriptor()) {
                    EntityFrameworkPlugin(workspace) { error("No EF tool should be resolved") }
                }
            val host = ProjectPlugins(manager, listOf(dotNet, ef), idleMillis = 100)
            val disabled = MutableStateFlow(emptySet<String>())
            val ids =
                ef.manifest.contributes.commands
                    .map { it.command }
            try {
                host.start(
                    backgroundScope,
                    MutableStateFlow(emptyMap()),
                    disabled,
                    commands.runningCommands,
                    emptySet(),
                )
                runCurrent()
                repeat(2) {
                    assertNull(manager.getPlugin(DotNetPlugin.PLUGIN_ID))
                    assertNull(manager.getPlugin(EntityFrameworkPlugin.PLUGIN_ID))
                    assertTrue(commands.getCommands().containsAll(ids))
                    for (id in ids) {
                        assertTrue(
                            commands.executeCommand(id).toString().startsWith("No Entity Framework Core reference"),
                        )
                    }
                    assertTrue(manager.isPluginActive(EntityFrameworkPlugin.PLUGIN_ID))
                    assertTrue(manager.isPluginActive(DotNetPlugin.PLUGIN_ID))
                    advanceTimeBy(350)
                }
                for (id in listOf(EntityFrameworkPlugin.PLUGIN_ID, DotNetPlugin.PLUGIN_ID)) {
                    disabled.value = setOf(id)
                    runCurrent()
                    assertTrue(commands.getCommands().none { it in ids })
                    disabled.value = emptySet()
                    runCurrent()
                    assertTrue(commands.getCommands().containsAll(ids))
                }
            } finally {
                host.stop()
                manager.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun prologDocumentsRemainUsableWithoutLoadingEitherPlugin() =
        runTest {
            val root = Files.createTempDirectory("Prolog documents").toFile()
            val (manager, commands, _) = commandFixture(root)
            val workspace = MutableStateFlow(DotNetWorkspace())
            val dotNet = BundledPlugin(DotNetPlugin.descriptor()) { DotNetPlugin(selection = { workspace.value }) }
            val prolog =
                BundledPlugin(DotPrologPlugin.descriptor()) {
                    DotPrologPlugin(workspace) { error("Listing projects must not launch dotnet") }
                }
            val host = ProjectPlugins(manager, listOf(dotNet, prolog), idleMillis = 100)
            val disabled = MutableStateFlow(emptySet<String>())
            val documents = MutableStateFlow(mapOf("file:///main.pl" to "dotprolog", "file:///api.dpli" to "dotprolog"))
            val ids =
                prolog.manifest.contributes.commands
                    .map { it.command }
            try {
                host.start(backgroundScope, documents, disabled, commands.runningCommands, emptySet())
                runCurrent()
                assertNull(manager.getPlugin(DotNetPlugin.PLUGIN_ID))
                assertNull(manager.getPlugin(DotPrologPlugin.PLUGIN_ID))
                assertTrue(commands.getCommands().containsAll(ids))
                assertEquals("No DotProlog projects detected", commands.executeCommand("dotprolog.projects.list"))
                assertTrue(manager.isPluginActive(DotPrologPlugin.PLUGIN_ID))
                advanceTimeBy(350)
                assertNull(manager.getPlugin(DotPrologPlugin.PLUGIN_ID))
                assertNull(manager.getPlugin(DotNetPlugin.PLUGIN_ID))
                assertTrue(commands.getCommands().containsAll(ids))
                disabled.value = setOf(DotNetPlugin.PLUGIN_ID)
                runCurrent()
                assertTrue(commands.getCommands().none { it in ids })
                disabled.value = emptySet()
                runCurrent()
                assertTrue(commands.getCommands().containsAll(ids))
            } finally {
                host.stop()
                manager.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun goCommandsActivateWithoutGoplsAndSurviveIdleRelease() =
        runTest {
            val root = Files.createTempDirectory("go commands").toFile()
            val (manager, commands, languages) = commandFixture(root)
            val bundle = BundledPlugin(GoPlugin.descriptor()) { GoPlugin() }
            val host = ProjectPlugins(manager, listOf(bundle), idleMillis = 100)
            val metadata = listOf("go.mod", "go.sum", "go.work").associateBy { "file:///demo/$it" }
            val disabled = MutableStateFlow(emptySet<String>())
            val ids = GoPlugin.COMMANDS.map { it.first }
            try {
                host.start(backgroundScope, MutableStateFlow(metadata), disabled, commands.runningCommands, emptySet())
                runCurrent()
                repeat(2) {
                    assertNull(manager.getPlugin(GoPlugin.PLUGIN_ID))
                    assertTrue(commands.getCommands().containsAll(ids))
                    for (id in ids - "go.env") {
                        assertEquals("No Go module or workspace found", commands.executeCommand(id))
                    }
                    assertTrue(manager.isPluginActive(GoPlugin.PLUGIN_ID))
                    advanceTimeBy(150)
                }
                coVerify(exactly = 0) { languages.startLanguageServer(any()) }
                disabled.value = setOf(GoPlugin.PLUGIN_ID)
                runCurrent()
                assertTrue(commands.getCommands().none { it in ids })
            } finally {
                host.stop()
                manager.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun mesonCommandsSurviveReleaseIndependentlyOfVala() =
        runTest {
            val root = Files.createTempDirectory("meson commands").toFile()
            val (manager, commands, languages) = commandFixture(root)
            val bundles =
                listOf(
                    BundledPlugin(ValaPlugin.descriptor()) { ValaPlugin() },
                    BundledPlugin(MesonPlugin.descriptor()) { MesonPlugin() },
                )
            val host = ProjectPlugins(manager, bundles, idleMillis = 100)
            val documents = MutableStateFlow(mapOf("file:///demo/meson.build" to "meson"))
            val disabled = MutableStateFlow(emptySet<String>())
            val ids =
                setOf(
                    "meson.setup",
                    "meson.compile",
                    "meson.test",
                    "meson.clean",
                    "meson.install",
                    "vala.build",
                    "vala.test",
                )
            try {
                host.start(backgroundScope, documents, disabled, commands.runningCommands, emptySet())
                runCurrent()
                repeat(2) {
                    assertNull(manager.getPlugin(MesonPlugin.PLUGIN_ID))
                    assertTrue(commands.getCommands().containsAll(ids))
                    for (id in ids) {
                        assertEquals("No Meson project found", commands.executeCommand(id))
                    }
                    assertTrue(manager.isPluginActive(MesonPlugin.PLUGIN_ID))
                    assertNull(manager.getPlugin(ValaPlugin.PLUGIN_ID))
                    disabled.value = setOf(ValaPlugin.PLUGIN_ID)
                    advanceTimeBy(150)
                }
                coVerify(exactly = 0) { languages.startLanguageServer(any()) }
                disabled.value = setOf(MesonPlugin.PLUGIN_ID)
                runCurrent()
                assertTrue(commands.getCommands().none { it in ids })
                documents.value += "file:///demo/example.vapi" to "vapi"
                runCurrent()
                assertTrue(manager.isPluginActive(ValaPlugin.PLUGIN_ID))
                assertNull(manager.getPlugin(MesonPlugin.PLUGIN_ID))
            } finally {
                host.stop()
                manager.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun configurationDiscoveryOnlyChecksPythonOnceThereIsEvidence() =
        runTest {
            val root = Files.createTempDirectory("plugin-configs").toFile()
            val disk = JvmFileSystem()
            var checks = 0
            val files =
                object : FileSystem by disk {
                    override suspend fun exists(path: String): Boolean {
                        if (path.endsWith(".py") || File(path).name in pythonInputs) checks++
                        return disk.exists(path)
                    }
                }
            val storage = mockk<ConfigurationStorage>()
            coEvery { storage.load(any()) } returns Result.success(ConfigurationStorageData())
            val scan = ProjectPluginScan(WorkspaceServiceImpl(files, root.path, mockk()), mockk(), emptyList())
            var enabled = false
            val vm =
                ConfigurationViewModel(
                    ConfigurationManager(storage),
                    mockk(),
                    mockk(),
                    ConfigurationDiscovery(ProjectDetector(files)),
                    mockk(),
                    mockk(),
                    discoverPython = { enabled },
                )
            try {
                root.resolve("App.sln").createNewFile()
                root.resolve("Program.cs").createNewFile()
                enabled = scan.detect(null).python
                vm.perform(ConfigurationIntent.Initialize(root.path))
                assertEquals(0, checks)
                root.resolve("main.py").createNewFile()
                enabled = scan.detect(null).python
                val result = vm.perform(ConfigurationIntent.Initialize(root.path))
                assertTrue(result.configurations.any { it.id.value.startsWith("python:") })
                val initial = checks
                assertTrue(initial > 0)
                vm.perform(ConfigurationIntent.RefreshPython)
                assertEquals(initial * 2, checks)
                enabled = false
                val disabled = vm.perform(ConfigurationIntent.RefreshPython)
                assertFalse(disabled.configurations.any { it.id.value.startsWith("python:") })
                assertEquals(initial * 2, checks)
            } finally {
                vm.dispose()
                root.deleteRecursively()
            }
        }

    @Test
    fun explicitSolutionExcludesSiblingProjectsAndEnvironmentContents() =
        runTest {
            val root = Files.createTempDirectory("plugin-features").toFile()
            try {
                root.resolve("App.sln").createNewFile()
                root.resolve(".venv/lib").mkdirs()
                root.resolve(".venv/lib/Cargo.toml").createNewFile()
                root.resolve("tools").mkdir()
                root.resolve("tools/main.py").createNewFile()
                root.resolve("tools/go.work").createNewFile()
                root.resolve("tools/go.mod").createNewFile()
                root.resolve("tools/main.go").createNewFile()
                for (name in listOf(
                    "CMakeLists.txt",
                    "meson.build",
                    "compile_commands.json",
                    "lib.c",
                    "app.cpp",
                    "lib.h",
                    "main.vala",
                    "bindings.vapi",
                    "Demo.dplproj",
                    "demo.pl",
                    "demo.dpli",
                )) {
                    root.resolve("tools/$name").createNewFile()
                }
                root.resolve("tools/package.json").createNewFile()
                root.resolve("tools/tsconfig.json").createNewFile()
                root.resolve("tools/index.tsx").createNewFile()
                root.resolve("tools/vendor.js").createNewFile()
                val scan =
                    ProjectPluginScan(
                        WorkspaceServiceImpl(JvmFileSystem(), root.path, mockk()),
                        mockk(),
                        listOf(
                            DotNetPlugin.descriptor(),
                            EntityFrameworkPlugin.descriptor(),
                            DotPrologPlugin.descriptor(),
                            RustPlugin.descriptor(),
                            GoPlugin.descriptor(),
                            CPlugin.descriptor(),
                            CppPlugin.descriptor(),
                            ValaPlugin.descriptor(),
                            MesonPlugin.descriptor(),
                            PythonPlugin.descriptor(),
                            JavaScriptTypeScriptPlugin.descriptor(),
                        ),
                    )
                val project = root.resolve("App.csproj")
                assertTrue(scan.relevant(project, contentOnly = false))
                assertFalse(scan.relevant(project, contentOnly = true))
                var discoveries = 0
                assertEquals(ProjectFeatures(), scan.detect(null) { discoveries++ })
                assertEquals(1, discoveries)
                root.resolve("pyproject.toml").createNewFile()
                root.resolve("tools/Cargo.toml").createNewFile()
                assertTrue(scan.detect(null).python)
                root.resolve("tools/Cargo.lock").createNewFile()
                root.resolve("tools/main.rs").createNewFile()
                assertFalse(RustPlugin.descriptor().id in scan.detect(null).plugins)
                assertEquals(ProjectFeatures(), scan.detect(DotNetWorkspace(entry = root.resolve("App.sln").path)))
                root.resolve("pyproject.toml").delete()
                assertFalse(scan.detect(null).python)
            } finally {
                root.deleteRecursively()
            }
        }
}
