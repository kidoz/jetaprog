package su.kidoz.jetaprog.plugins.cmake

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.api.services.LanguageService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CMakePluginTest {
    @Test
    fun neocmakelspUsesStdioSubcommand() {
        val plugin =
            CMakePlugin(languageServerPath = { "" }, findExecutable = {
                if (it ==
                    "neocmakelsp"
                ) {
                    "/usr/bin/neocmakelsp"
                } else {
                    null
                }
            })
        assertEquals(listOf("/usr/bin/neocmakelsp", "stdio"), plugin.serverCommand())
    }

    @Test
    fun customPathInfersProtocolFlag() {
        val plugin =
            CMakePlugin(
                languageServerPath = { "/tools/neocmakelsp" },
                findExecutable = { it },
            )
        assertEquals(listOf("/tools/neocmakelsp", "stdio"), plugin.serverCommand())
    }

    @Test
    fun missingServerBinaryDoesNotStartAnLspClient() =
        runTest {
            val languageService = mockk<LanguageService>(relaxed = true)
            val workspace = mockk<su.kidoz.jetaprog.plugins.api.services.WorkspaceService>(relaxed = true)
            every { workspace.rootPath } returns "/workspace"
            val context = mockk<PluginContext>(relaxed = true)
            every { context.languages } returns languageService
            every { context.workspace } returns workspace
            every { context.languages.registerLanguage(any()) } returns mockk(relaxed = true)

            val plugin = CMakePlugin(languageServerPath = { "" }, findExecutable = { null })
            plugin.activate(context)

            coVerify(exactly = 0) { languageService.startLanguageServer(any()) }
            plugin.deactivate()
        }

    @Test
    fun startsAndStopsServerWhenBinaryAvailable() =
        runTest {
            val client = mockk<LanguageClient>(relaxed = true)
            val languageService = mockk<LanguageService>()
            coEvery { languageService.startLanguageServer(any()) } returns client
            every { languageService.registerLanguage(any<LanguageConfiguration>()) } returns mockk(relaxed = true)
            val workspace = mockk<su.kidoz.jetaprog.plugins.api.services.WorkspaceService>()
            every { workspace.rootPath } returns "/workspace"
            val context = mockk<PluginContext>(relaxed = true)
            every { context.languages } returns languageService
            every { context.workspace } returns workspace

            val plugin = CMakePlugin(languageServerPath = { "/bin/neocmakelsp" }, findExecutable = { it })
            plugin.activate(context)

            coVerify(exactly = 1) {
                languageService.startLanguageServer(
                    match<LanguageServerConfig> {
                        it.command ==
                            listOf("/bin/neocmakelsp") &&
                            it.args == listOf("stdio")
                    },
                )
            }
            plugin.deactivate()
            coVerify(exactly = 1) { client.stop() }
        }

    @Test
    fun descriptorTargetsCMakeLanguage() {
        assertEquals(listOf("onLanguage:cmake"), CMakePlugin.descriptor().activationEvents)
        assertNull(CMakePlugin(languageServerPath = { "" }, findExecutable = { null }).serverCommand())
    }
}
