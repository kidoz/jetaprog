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
            every { lint.registerProvider(any()) } answers {
                val provider = firstArg<LintProvider>()
                assertEquals("python", provider.languages.single())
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

            val plugin = PythonPlugin(startProjectServers = { Job() })
            plugin.activate(context)

            // Ruff + Python frameworks lint providers are both active.
            verify(exactly = 2) { lint.registerProvider(any()) }
            verify(exactly = 4) { languages.registerCompletionProvider(any(), any(), any()) }
            verify(exactly = 1) { languages.registerCodeActionProvider(any(), any()) }
            assertEquals(0, disposedRegistrations)

            plugin.deactivate()
            subscriptions.dispose()
            assertTrue(
                disposedRegistrations >= 8,
                "Expected all framework disposables to be disposed, got $disposedRegistrations",
            )
        }
}
