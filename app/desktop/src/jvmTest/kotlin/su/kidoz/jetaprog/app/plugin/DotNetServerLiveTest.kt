package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.build.DotNetIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opt-in test requiring the .NET 10 SDK or newer and roslyn-language-server on PATH. */
class DotNetServerLiveTest {
    @Test
    fun onlyTrustedSourcesNeedRoslyn() =
        runBlocking {
            val root = Files.createTempDirectory("selected solution").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val folder = root.resolve("App").apply { mkdir() }
                val project = folder.resolve("App.csproj")
                project.writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>""",
                )
                val solution = root.resolve("App.slnx")
                solution.writeText("""<Solution><Project Path="App/App.csproj"/></Solution>""")
                val source = folder.resolve("Thing.cs").apply { writeText("public class Thing {}") }
                val outside = root.resolve("Outside.cs").apply { writeText("public class Outside {}") }
                WorkspaceTrust(root.path, { true }).allow()
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                assertEquals(
                    project.path,
                    session.dotNet.state.value.targets
                        .single()
                        .path,
                )
                assertTrue(
                    session.pluginReports
                        .first()
                        .plugins
                        .none { it.active },
                )
                assertFalse(session.dotNet.state.value.evaluated)
                session.openFile(project)
                // MSBuild activates the plugin, but only a synced source should start Roslyn.
                val msbuild =
                    withTimeout(10_000) {
                        session.pluginReports.first { report ->
                            report.plugins.any { it.active && it.id == DotNetPlugin.PLUGIN_ID }
                        }
                    }
                assertTrue(msbuild.servers.isEmpty())
                session.closeFile(project)
                val info = session.commandService.executeCommand("dotnet.info").toString()
                assertTrue(".NET SDK" in info, info)
                session.awaitRelease()
                session.openFile(source)
                withTimeout(10_000) {
                    session.pluginReports.first { report ->
                        report.plugins.any {
                            it.active &&
                                it.id == DotNetPlugin.PLUGIN_ID
                        }
                    }
                }
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                session.closeFile(source)
                session.awaitRelease()

                session.dotNet.dispatch(DotNetIntent.Sync)
                val request =
                    withTimeout(10_000) {
                        app.gradleApprovals.requests
                            .filterNotNull()
                            .first()
                    }
                assertTrue(root.path in request.message)
                request.allow()
                val model = withTimeout(60_000) { session.dotNet.state.first { it.evaluated || it.problem != null } }
                assertNull(model.problem)
                assertTrue(
                    session.pluginReports
                        .first()
                        .plugins
                        .none { it.active },
                )
                val output = withTimeout(60_000) { session.commandService.executeCommand("dotnet.build").toString() }
                assertTrue("Command succeeded with exit code 0" in output, output)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                session.openFile(outside)
                session.openFile(source)
                val first = session.awaitRoslyn(source)
                val registry = session.languageRegistry
                assertNull(registry.synchronizedServer(ROSLYN, fileUri(outside.path), outside.readText()))
                session.closeFile(source)
                withTimeout(15_000) { while (first.isAlive) delay(50) }
                session.openFile(source)
                val restarted = session.awaitRoslyn(source)
                app.closeProject()
                withTimeout(15_000) { while (restarted.isAlive) delay(50) }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun smartCompletionAndLibraries() =
        runBlocking<Unit> {
            val root = Files.createTempDirectory("CSharp smart completion ").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val domain = root.resolve("Domain").apply { mkdir() }
                val client = root.resolve("Client").apply { mkdir() }
                val solution = root.resolve("App.slnx")
                solution.writeText(
                    """<Solution><Project Path="Client/App.csproj"/><Project Path="Domain/Domain.csproj"/></Solution>""",
                )
                val framework = "<PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup>"
                domain.resolve("Domain.csproj").writeText("""<Project Sdk="Microsoft.NET.Sdk">$framework</Project>""")
                client.resolve("App.csproj").writeText(
                    """<Project Sdk="Microsoft.NET.Sdk">$framework<ItemGroup>
                    <ProjectReference Include="../Domain/Domain.csproj"/>
                    <PackageReference Include="Newtonsoft.Json" Version="13.0.4"/>
                </ItemGroup></Project>""",
                )
                val customer = domain.resolve("Customer.cs")
                customer.writeText(
                    """
                    namespace Domain;
                    public interface ICustomer { string Name { get; } }
                    public class Entity<T> { public T Identity(T value) => value; }
                    public class Entity : Entity<int> {}
                    public partial class Customer : Entity, ICustomer {
                        public string Name => "";
                        public int Age => 1;
                        internal string Hidden => "";
                    }
                    public static class Extensions {
                        public static void AddScoped<TContract, TImpl>(this object services)
                            where TImpl : TContract {}
                        public static string Describe(this ICustomer value) => value.Name;
                    }
                    """.trimIndent(),
                )
                val part = domain.resolve("Customer.Extra.cs")
                part.writeText(
                    """
                    namespace Domain;
                    public partial class Customer {
                        public T Echo<T>(T value) => value;
                        public string Echo(string value) => value;
                    }
                    """.trimIndent(),
                )
                val source = client.resolve("Thing.cs")
                val original =
                    """
                    using Domain;
                    using System.Collections.Generic;
                    using Newtonsoft.Json;
                    class Thing {
                        int GetAge() => 5;
                        string GetName() => "";
                        void Notify(ICustomer recipient) {}
                        string Run(Customer customer, int customerId, string customerName, List<string> customerList) {
                            System.Console.WriteLine(customer.Name);
                            var description = customer.Describe();
                            new object().AddScoped<ICustomer, Customer>();
                            var identity = customer.Identity(customerId);
                            var echo = customer.Echo(customerId);
                            var json = JsonConvert.SerializeObject(customer);
                            string title = GetName();
                            return "";
                        }
                    }
                    """.trimIndent()
                source.writeText(original)
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                session.dotNet.dispatch(DotNetIntent.Sync)
                for (title in listOf("Trust this project?", "Trust this .NET workspace?")) {
                    val request =
                        withTimeout(10_000) {
                            app.gradleApprovals.requests.filterNotNull().first {
                                it.title ==
                                    title
                            }
                        }
                    assertTrue(root.path in request.message)
                    request.allow()
                }
                val model = withTimeout(60_000) { session.dotNet.state.first { it.evaluated || it.problem != null } }
                assertNull(model.problem)
                val output = withTimeout(90_000) { session.commandService.executeCommand("dotnet.build").toString() }
                assertTrue("Command succeeded with exit code 0" in output, output)
                val loaded = CompletableDeferred<Unit>()
                session.languageRegistry.onProjectReady { if (it == "csharp") loaded.complete(Unit) }
                session.openFile(source)
                session.awaitRoslyn(source)
                withTimeout(30_000) { loaded.await() }
                val editor = session.editorViewModel
                val nav = session.navigationService

                fun position(word: String): TextPosition {
                    val lines = original.lines()
                    val line = lines.indexOfFirst { word in it }
                    return TextPosition(line, lines[line].indexOf(word) + 1)
                }
                withTimeout(30_000) {
                    while (nav.getDefinition(source.path, position("Name);"))?.filePath != customer.path) delay(100)
                }
                val extension = assertNotNull(nav.getDefinition(source.path, position("Describe")))
                assertEquals(customer.path, extension.filePath)
                assertFalse(extension.approximate)
                val generic = assertNotNull(nav.getDefinition(source.path, position("Echo")))
                assertEquals(part.path, generic.filePath)
                assertTrue(part.readLines()[generic.position.line].contains("Echo<T>"))
                assertFalse(generic.approximate)
                for (word in listOf("AddScoped", "ICustomer, Customer", "Identity")) {
                    val resolved = assertNotNull(nav.getDefinition(source.path, position(word)))
                    assertEquals(customer.path, resolved.filePath)
                    assertFalse(resolved.approximate)
                    assertTrue(word.substringBefore(',') in customer.readLines()[resolved.position.line])
                }
                val implementations = nav.getImplementations(source.path, position("ICustomer, Customer"))
                assertTrue(implementations.any { !it.approximate && it.filePath in setOf(customer.path, part.path) })
                val frameworkMethod = assertNotNull(nav.getDefinition(source.path, position("WriteLine")))
                val console = assertNotNull(frameworkMethod.library)
                assertTrue(
                    assertNotNull(session.languageRegistry.libraryContent(console))
                        .lines()[frameworkMethod.position.line]
                        .contains("WriteLine(string"),
                )
                val external = assertNotNull(nav.getDefinition(source.path, position("SerializeObject")))
                val document = assertNotNull(external.library)
                editor.perform(EditorIntent.NavigateTo(external.filePath, external.position, library = document))
                val tab =
                    withTimeout(10_000) {
                        editor.state.first {
                            it.activeTab?.library == document &&
                                it.cursor.position == external.position
                        }
                    }
                assertEquals("csharp", tab.languageId.value)
                assertEquals(external.position, tab.cursor.position)
                assertTrue(tab.content.lines()[external.position.line].contains("SerializeObject(object"))
                editor.perform(EditorIntent.UpdateContent("changed"))
                assertEquals(tab.content, editor.state.value.content)
                val lines = tab.content.lines()
                val line = lines.indexOfFirst { "Func<JsonSerializerSettings>" in it }
                assertTrue(line >= 0)
                val at = TextPosition(line, lines[line].indexOf("JsonSerializerSettings") + 1)
                val nested = nav.libraryDefinitions(document, at).single()
                assertEquals("JsonSerializerSettings.cs", assertNotNull(nested.library).displayPath)
                editor.perform(EditorIntent.CloseTab(tab.activeTabIndex))
                withTimeout(5000) { session.languageRegistry.openDocuments.first { document.tabUri.value !in it } }

                suspend fun complete(
                    statement: String,
                    prefix: String,
                    automatic: Boolean = false,
                ): List<String> {
                    val text = original.replace("string title = GetName();", statement.replace("|", ""))
                    val line = original.lines().indexOfFirst { "string title" in it }
                    val indent = original.lines()[line].indexOf("string title")
                    val cursor = TextPosition(line, indent + statement.indexOf('|'))
                    editor.perform(EditorIntent.DismissCompletion)
                    editor.perform(EditorIntent.UpdateContent(text))
                    editor.perform(EditorIntent.MoveCursor(cursor))
                    withTimeout(5000) {
                        while (session.languageRegistry.synchronizedServer(ROSLYN, fileUri(source.path), text) ==
                            null
                        ) {
                            delay(30)
                        }
                    }
                    if (automatic) {
                        editor.perform(EditorIntent.CharacterTyped(prefix.last(), prefix))
                    } else {
                        editor.perform(EditorIntent.RequestCompletion(filterText = prefix, smart = true))
                    }
                    val ranked =
                        withTimeoutOrNull(25_000) {
                            editor.state.first { it.completionState.smartTypeName != null }
                        }
                    val popup = editor.state.value.completionState
                    return assertNotNull(ranked, "$statement: ${popup.items.take(12).map { it.label }}")
                        .completionState.items
                        .map { it.label }
                }
                assertEquals(listOf("GetName"), complete("string title = Get|;", "Get"))
                assertEquals(listOf("customerName"), complete("string title = cust|;", "cust"))
                assertEquals(listOf("customerName"), complete("return cust|;", "cust"))
                assertEquals(listOf("customerId"), complete("customerId = cust|;", "cust"))
                val automatic = complete("string title = cust|;", "cust", automatic = true)
                assertEquals("customerName", automatic.first())
                assertTrue("customerId" in automatic)
                assertEquals(listOf("customer"), complete("Notify(cust|);", "cust"))
                assertEquals(listOf("customer"), complete("Notify(|);", ""))
                assertEquals(listOf("customer"), complete("ICustomer person = cust|;", "cust"))
                assertEquals(listOf("customer"), complete("Entity entity = cust|;", "cust"))
                assertEquals(listOf("customerList"), complete("IEnumerable<string> names = cust|;", "cust"))
                assertEquals(listOf("customerId"), complete("int? age = cust|;", "cust"))
                val names = complete("string title = customer.|;", "")
                assertTrue(
                    "Name" in names && "Describe" in names && "Age" !in names && "Hidden" !in names,
                    names.toString(),
                )

                // The consumer text and caret stay identical. Only a referenced source changes.
                val consumer = editor.state.value.activeTabIndex
                session.openFile(customer)
                val disk = customer.readText()
                editor.perform(EditorIntent.UpdateContent(disk.replace("int Age => 1", "string Age => Name")))
                editor.perform(EditorIntent.SwitchTab(consumer))
                assertTrue("Age" in complete("string title = customer.|;", ""))
                assertEquals(disk, customer.readText())

                val missing =
                    original
                        .replace(
                            "using Newtonsoft.Json;",
                            "",
                        ).replace("JsonConvert.SerializeObject(customer)", "JsonCon")
                editor.perform(EditorIntent.DismissCompletion)
                editor.perform(EditorIntent.UpdateContent(missing))
                val importLine = missing.lines().indexOfFirst { "JsonCon" in it }
                val end = missing.lines()[importLine].indexOf("JsonCon") + "JsonCon".length
                editor.perform(EditorIntent.MoveCursor(TextPosition(importLine, end)))
                withTimeout(5000) {
                    while (session.languageRegistry.synchronizedServer(ROSLYN, fileUri(source.path), missing) ==
                        null
                    ) {
                        delay(30)
                    }
                }
                editor.perform(EditorIntent.RequestCompletion(filterText = "JsonCon"))
                val items =
                    withTimeout(10_000) {
                        editor.state.first { s -> s.completionState.items.any { it.label == "JsonConvert" } }
                    }.completionState.items
                val namespaces = items.filter { it.label == "JsonConverter" }.map { it.containerTypeName }
                assertTrue(
                    "Newtonsoft.Json" in namespaces && "System.Text.Json.Serialization" in namespaces,
                    namespaces.toString(),
                )
                editor.perform(EditorIntent.ApplyCompletion(items.first { it.label == "JsonConvert" }))
                assertTrue("using Newtonsoft.Json;" in editor.state.value.content)
                assertTrue("var json = JsonConvert;" in editor.state.value.content)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun ProjectSession.openFile(file: File) {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        withTimeout(10_000) { languageRegistry.openDocuments.first { fileUri(file.path) in it } }
    }

    private suspend fun ProjectSession.closeFile(file: File) {
        val uri = fileUri(file.path)
        val index =
            editorViewModel.state.value.tabs
                .indexOfFirst { it.uri.value == uri }
        assertTrue(index >= 0)
        editorViewModel.perform(EditorIntent.CloseTab(index))
        withTimeout(10_000) { languageRegistry.openDocuments.first { uri !in it } }
    }

    private suspend fun ProjectSession.awaitRelease() {
        withTimeout(10_000) {
            pluginReports.first { report -> report.plugins.none { it.active } }
            while (!commandService.hasCommand("dotnet.info")) delay(25)
        }
    }

    private suspend fun ProjectSession.awaitRoslyn(file: File): ProcessHandle =
        withTimeout(45_000) {
            val report = pluginReports.first { status -> status.servers.any { it.name == ROSLYN } }
            val process = ProcessHandle.of(report.servers.single { it.name == ROSLYN }.pid).orElseThrow()
            val uri = fileUri(file.path)
            while (languageRegistry.synchronizedServer(ROSLYN, uri, file.readText()) == null) delay(50)
            while (languageRegistry.provideDocumentSymbols("csharp", uri).none { it.name == "Thing" }) delay(150)
            process
        }

    private companion object {
        const val ROSLYN = "roslyn-language-server"
    }
}
