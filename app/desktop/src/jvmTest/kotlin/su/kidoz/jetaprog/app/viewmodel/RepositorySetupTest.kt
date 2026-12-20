package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.vcs.RepositoryInitializer
import su.kidoz.jetaprog.vcs.VcsSystem
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RepositorySetupTest {
    private val project = Files.createTempDirectory("setup-project").toFile()
    private val executor = JvmProcessExecutor()
    private val setup = RepositorySetupViewModel(RepositoryInitializer(executor))
    private val git = GitViewModel(executor, project.path)
    private val workspace = VcsWorkspace(project.path, git) { GitViewModel(executor, it.path) }

    @AfterTest
    fun cleanup() {
        setup.dispose()
        workspace.dispose()
        git.dispose()
        project.deleteRecursively()
    }

    @Test
    fun initializingOpenProjectRestartsMetadataWatching() =
        runBlocking {
            withTimeout(15_000) {
                git.state.first { it.repositoryChecked && !it.isRepository }
                project.resolve("a.txt").writeText("initial")
                setup.perform(RepositorySetupIntent.Show(project.path))
                setup.perform(RepositorySetupIntent.Initialize)
                val root = setup.effects.first().root
                workspace.open(null, created = root)
                assertSame(git, workspace.state.value.model)
                val state = git.state.first { it.isRepository && it.unstaged.size == 1 }
                assertTrue(state.staged.isEmpty())
                assertEquals("a.txt", state.unstaged.single().path)
                val added = executor.execute(listOf("git", "add", "a.txt"), project.path).getOrThrow()
                assertTrue(added.isSuccess)
                val staged = git.state.first { it.staged.size == 1 }
                assertEquals("a.txt", staged.staged.single().path)
            }
        }

    @Test
    fun browsingAndRetryingSelectsDeepDirectoryAndRetainsItOnReopen() =
        runBlocking {
            withTimeout(15_000) {
                val child = project.resolve("a/b/c/d/e").apply { mkdirs() }
                setup.perform(RepositorySetupIntent.Show(project.path))
                setup.perform(RepositorySetupIntent.Directory(project.resolve("missing").path))
                val failed = setup.perform(RepositorySetupIntent.Initialize)
                assertTrue(failed.directoryError!!.isNotBlank())
                assertFalse(failed.busy)
                assertNull(setup.perform(RepositorySetupIntent.Directory(child.path)).directoryError)
                assertNull(setup.perform(RepositorySetupIntent.Initialize).directory)
                val root = setup.effects.first().root
                assertEquals(child.path, root.path)
                assertFalse(project.resolve(".git").exists())
                workspace.open(null, created = root)
                assertEquals(root, workspace.state.value.root)
                workspace.open(null)
                assertEquals(listOf(root), workspace.state.value.roots)
            }
        }

    @Test
    fun detectsExistingRepositoryBeforeSetupAndRechecksWhenDirectoryChanges() =
        runBlocking {
            val child = project.resolve("src").apply { mkdir() }
            val initial = setup.perform(RepositorySetupIntent.Show(child.path))
            assertNull(initial.directoryError)
            project.resolve(".hg").mkdir()
            val result = setup.perform(RepositorySetupIntent.Initialize)
            assertTrue("Mercurial" in result.error.orEmpty())
            assertFalse(child.resolve(".git").exists())
            val reopened = setup.perform(RepositorySetupIntent.Show(child.path))
            assertTrue("Mercurial" in reopened.directoryError.orEmpty())
        }

    @Test
    fun cancelDoesNotInitializeAndMissingToolKeepsDirectoryAndProvider() =
        runBlocking {
            setup.perform(RepositorySetupIntent.Show(project.path))
            setup.perform(RepositorySetupIntent.Cancel)
            setup.perform(RepositorySetupIntent.Initialize)
            assertFalse(project.resolve(".git").exists())
            val missing = mockk<ProcessExecutor>()
            coEvery { missing.executeRaw(any()) } returns Result.failure(IOException("unavailable"))
            val vm = RepositorySetupViewModel(RepositoryInitializer(missing))
            try {
                vm.perform(RepositorySetupIntent.Show(project.path))
                vm.perform(RepositorySetupIntent.System(VcsSystem.MERCURIAL))
                val failed = vm.perform(RepositorySetupIntent.Initialize)
                assertEquals(project.path, failed.directory)
                assertEquals(VcsSystem.MERCURIAL, failed.system)
                assertTrue("hg" in failed.error.orEmpty())
                assertFalse(failed.busy)
            } finally {
                vm.dispose()
            }
        }
}
