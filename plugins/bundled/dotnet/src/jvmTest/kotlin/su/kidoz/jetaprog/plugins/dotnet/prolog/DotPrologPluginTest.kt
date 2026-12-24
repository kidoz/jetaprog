package su.kidoz.jetaprog.plugins.dotnet.prolog

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.dotnet.DotNetOutput
import su.kidoz.jetaprog.build.dotnet.DotNetProject
import su.kidoz.jetaprog.build.dotnet.DotNetRunner
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.PackageReference
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DotPrologPluginTest {
    @Test
    fun manifestDeclaresIdentityAndDependency() {
        val manifest = DotPrologPlugin().manifest

        assertEquals(DotPrologPlugin.PLUGIN_ID, manifest.id)
        assertContains(manifest.dependencies.keys, DotNetPlugin.PLUGIN_ID)
    }

    @Test
    fun onlyDotPrologCommandsTriggerActivation() {
        val manifest = DotPrologPlugin.descriptor()
        val ids =
            listOf("dotprolog.projects.list", "dotprolog.build", "dotprolog.run", "dotprolog.test") +
                listOf(
                    "dotprolog.restore",
                    "dotprolog.publish",
                    "dotprolog.runFile",
                    "dotprolog.debugFile",
                    "dotprolog.debugProject",
                    "dotprolog.repl",
                    "dotprolog.consult",
                    "dotprolog.restartServer",
                )
        assertEquals(ids, manifest.contributes.commands.map { it.command })
        assertEquals(ids.map { "onCommand:$it" }, manifest.activationEvents)
        assertEquals(
            setOf("DotProlog"),
            manifest.contributes.commands
                .map { it.category }
                .toSet(),
        )
    }

    @Test
    fun changesOfSelectionAndAmbiguousProjectsAreHandledAtCommandTime() =
        runTest {
            val context = mockk<PluginContext>(relaxed = true)
            val files = context.workspace
            val build = context.build
            every { files.rootPath } returns "/work"
            val handlers = mutableMapOf<String, suspend (List<Any?>) -> Any?>()
            every { context.commands.registerCommand(any(), any()) } answers {
                handlers[firstArg()] = secondArg()
                mockk(relaxed = true)
            }
            val first = DotNetTarget("/work/A.dplproj", "net10.0", true, false, "A", null)
            val second = first.copy(path = "/work/B.dplproj")
            val other = first.copy(path = "/work/Other.csproj")
            val solution = DotNetWorkspace(entry = "/work/App.slnx", targets = listOf(first, second, other))
            val workspace = MutableStateFlow(solution)
            val sdk = """<Project Sdk="Microsoft.NET.Sdk"><Sdk Name="DotProlog.Sdk" Version="1.0" /></Project>"""
            coEvery { files.readFile(any()) } returns Result.success(sdk)
            val runner = mockk<DotNetRunner>(relaxed = true)
            val success = Result.success(flowOf(DotNetOutput.Stdout("ok")))
            coEvery { runner.test(any(), any(), any(), any(), any()) } returns success
            coEvery { runner.run(any(), any(), any(), any()) } returns success
            var creations = 0
            val plugin =
                DotPrologPlugin({
                    creations++
                    runner
                }, workspace)
            plugin.activate(context)
            try {
                val list = handlers.getValue("dotprolog.projects.list")
                val run = handlers.getValue("dotprolog.run")
                val test = handlers.getValue("dotprolog.test")
                assertEquals("A.dplproj: DotProlog.Sdk 1.0\nB.dplproj: DotProlog.Sdk 1.0", list(emptyList()))
                assertTrue(run(emptyList()).toString().startsWith("Select a DotProlog"))
                assertEquals("Unknown DotProlog project: missing", test(listOf("missing")))
                workspace.value = solution.copy(startup = second, loading = true)
                assertTrue(run(emptyList()).toString().startsWith("Refresh"))
                assertEquals(0, creations)
                workspace.value = solution.copy(startup = second)
                assertEquals("ok", run(emptyList()))
                assertEquals("ok", test(listOf("A.dplproj")))
                workspace.value = solution.copy(startup = first, targets = listOf(first, second.copy(test = true)))
                assertEquals("ok", test(emptyList()))
                coVerify(exactly = 1) {
                    runner.test(DotNetProject(rootPath = File(second.path).parent, projectPath = second.path))
                }
                workspace.value = solution.copy(targets = listOf(first))
                assertEquals("Unknown DotProlog project: ${second.path}", run(listOf(second.path)))
                assertEquals("A.dplproj: DotProlog.Sdk 1.0", list(emptyList()))
                coVerify(exactly = 0) { files.readFile(other.path) }
                coVerify(exactly = 0) { build.hasDependency(any()) }
                val root = File(first.path).parent
                coVerify(exactly = 1) {
                    runner.run(DotNetProject(root, projectPath = second.path, targetFramework = "net10.0"))
                    runner.test(DotNetProject(root, projectPath = first.path))
                }
                assertEquals(1, creations)
                val host = other.copy(packages = listOf(PackageReference("DotProlog.Runtime")))
                workspace.value = solution.copy(targets = listOf(host))
                coEvery { files.readFile(other.path) } returns Result.success("<Project />")
                assertEquals("Other.csproj: DotProlog package", list(emptyList()))
            } finally {
                plugin.deactivate()
            }
        }

    @Test
    fun manifestContributesThePrologLanguage() {
        val manifest = DotPrologPlugin().manifest
        val language = manifest.contributes.languages.single()

        assertEquals("dotprolog", language.id)
        assertContains(language.extensions, ".pl")
        assertContains(language.extensions, ".dpli")
        assertContains(language.extensions, ".dplmap")
    }
}
