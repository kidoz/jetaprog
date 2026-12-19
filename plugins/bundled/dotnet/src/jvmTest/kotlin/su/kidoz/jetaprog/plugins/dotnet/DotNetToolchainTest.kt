package su.kidoz.jetaprog.plugins.dotnet

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DotNetToolchainTest {
    @Test
    fun roslynUsesSelectedHostAndRestartsWhenItsPathChanges() =
        runTest {
            val context = mockk<PluginContext>(relaxed = true)
            every { context.workspace.rootPath } returns "/work"
            val first = mockk<LanguageClient>(relaxed = true)
            val second = mockk<LanguageClient>(relaxed = true)
            val launches = mutableListOf<LanguageServerConfig>()
            coEvery { context.languages.startLanguageServer(capture(launches)) } returnsMany listOf(first, second)
            val project = DotNetWorkspace(entry = "/work/App.slnx")
            var tools = DotNetToolchain(roslyn = "/tools/roslyn", environment = mapOf("DOTNET_ROOT" to "/sdk"))
            var resolutions = 0
            val plugin =
                DotNetPlugin({
                    resolutions++
                    tools
                }) { project.copy(evaluated = true) }
            plugin.activate(context)
            try {
                plugin.synchronize(project)
                assertEquals(0, resolutions)
                assertTrue(launches.isEmpty())
                val trusted = project.copy(evaluated = true)
                plugin.synchronize(trusted)
                plugin.synchronize(trusted)
                assertEquals(listOf(tools.roslyn), launches.single().command)
                assertEquals(tools.environment, launches.single().environment)
                tools = tools.copy(roslyn = "/other tools/roslyn")
                plugin.synchronize(trusted)
                assertEquals(2, launches.size)
                assertEquals(listOf(tools.roslyn), launches.last().command)
                coVerify(exactly = 1) { first.stop() }
                coVerify(exactly = 1) { second.sendNotification("solution/open", any()) }
                plugin.synchronize(project)
                coVerify(exactly = 1) { second.stop() }
            } finally {
                plugin.deactivate()
            }
        }
}
