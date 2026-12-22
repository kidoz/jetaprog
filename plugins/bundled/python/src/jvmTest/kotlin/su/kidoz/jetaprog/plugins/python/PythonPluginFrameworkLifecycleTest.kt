package su.kidoz.jetaprog.plugins.python

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.DisposableCollection
import su.kidoz.jetaprog.lint.provider.LintProvider
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.LanguageService
import su.kidoz.jetaprog.plugins.api.services.LintService
import su.kidoz.jetaprog.plugins.api.services.WorkspaceService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PythonPluginFrameworkLifecycleTest {
    @Test
    fun pythonActivationRegistersAndDeactivationDisposesFrameworkContributions() =
        runTest {
            val lint = mockk<LintService>(relaxUnitFun = true)
            val languages = mockk<LanguageService>(relaxed = true)
            val workspace = mockk<WorkspaceService>()
            val subscriptions = DisposableCollection()
            var disposedRegistrations = 0
            coEvery { languages.startLanguageServer(any()) } returns mockk(relaxed = true)
            every {
                languages.registerCompletionProvider(any(), any(), any())
            } returns Disposable { disposedRegistrations++ }
            every {
                languages.registerHoverProvider(any(), any())
            } returns Disposable { disposedRegistrations++ }
            every {
                languages.registerCodeActionProvider(any(), any())
            } returns Disposable { disposedRegistrations++ }
            every {
                languages.registerInlayHintProvider(any(), any())
            } returns Disposable { disposedRegistrations++ }
            every {
                languages.registerDefinitionProvider(any(), any())
            } returns Disposable { disposedRegistrations++ }
            every { lint.registerProvider(any()) } answers {
                val provider = firstArg<LintProvider>()
                assertTrue(provider.languages.single() in setOf("python", "plaintext"))
                Disposable { disposedRegistrations++ }
            }
            val context =
                mockk<PluginContext>(relaxed = true).apply {
                    every { this@apply.languages } returns languages
                    every { this@apply.lint } returns lint
                    every { this@apply.workspace } returns workspace
                    every { this@apply.subscriptions } returns subscriptions
                }
            every { workspace.rootPath } returns "/tmp"

            val plugin = PythonPlugin(startProjectServers = { Job() }, pythonForDocument = { null })
            plugin.activate(context)

            // Ruff + mypy + Python frameworks + requirements lint providers are all active.
            verify(exactly = 4) { lint.registerProvider(any()) }
            verify(exactly = 10) { languages.registerCompletionProvider(any(), any(), any()) }
            verify(exactly = 1) { languages.registerCodeActionProvider(any(), any()) }
            verify(exactly = 1) { languages.registerInlayHintProvider(any(), any()) }
            assertEquals(0, disposedRegistrations)

            plugin.deactivate()
            subscriptions.dispose()
            assertTrue(
                disposedRegistrations >= 8,
                "Expected all framework disposables to be disposed, got $disposedRegistrations",
            )
        }
}
