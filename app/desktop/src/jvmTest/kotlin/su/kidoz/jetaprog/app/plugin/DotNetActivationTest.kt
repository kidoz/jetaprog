package su.kidoz.jetaprog.app.plugin

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DotNetActivationTest {
    @Test
    fun roslynFollowsTrustedCompilationsAndReleasesIndependentlyOfCommands() =
        runTest {
            val context = mockk<PluginContext>(relaxed = true)
            val registry = mockk<LanguageRegistry>(relaxed = true)
            val linked = File("shared/Linked.cs").absolutePath
            val linkedUri = fileUri(linked)
            val outside = fileUri(File("Elsewhere.cs").absolutePath)
            val solution = File("App/Example.slnx").absolutePath
            val project = File("App/Demo.csproj").absolutePath
            val target = DotNetTarget(project, "net10.0", true, false, "Demo", null, sources = setOf(linked))
            val passive = DotNetWorkspace(entry = solution, targets = listOf(target))
            val workspace = MutableStateFlow(passive)
            val documents = MutableStateFlow(mapOf(outside to "csharp"))
            val timeout = MutableStateFlow(100L)
            every { registry.openDocuments } returns documents
            val launches = mutableListOf<LanguageServerConfig>()
            val first = mockk<LanguageClient>(relaxed = true)
            val second = mockk<LanguageClient>(relaxed = true)
            coEvery { context.languages.startLanguageServer(capture(launches)) } returnsMany listOf(first, second)
            var lookups = 0
            val tools = {
                lookups++
                DotNetToolchain()
            }
            val plugin =
                DotNetPlugin(workspace, tools) {
                    backgroundScope.observeRoslynDocuments(it, registry, workspace, timeout)
                }
            plugin.activate(context)
            try {
                documents.value += linkedUri to "csharp"
                runCurrent()
                assertEquals(0, lookups)
                documents.value -= linkedUri
                workspace.value = passive.copy(evaluated = true)
                runCurrent()
                assertEquals(0, lookups)
                assertTrue(launches.isEmpty())

                documents.value += linkedUri to "csharp"
                runCurrent()
                assertEquals(solution, launches.single().documentScope)
                coVerify { registry.routeDocuments("csharp", mapOf(linkedUri to solution)) }
                documents.value -= linkedUri
                advanceTimeBy(50)
                documents.value += linkedUri to "csharp"
                advanceTimeBy(110)
                coVerify(exactly = 0) { first.stop() }
                assertEquals(1, launches.size)

                workspace.value = workspace.value.copy(entry = project)
                runCurrent()
                coVerify(exactly = 1) { first.stop() }
                assertEquals(project, launches.last().documentScope)
                coVerify(exactly = 1) { second.sendNotification("project/open", any()) }
                timeout.value = 0
                documents.value -= linkedUri
                advanceTimeBy(200)
                coVerify(exactly = 0) { second.stop() }
                timeout.value = 20
                advanceTimeBy(25)
                coVerify(exactly = 1) { second.stop() }
            } finally {
                plugin.deactivate()
            }
        }
}
