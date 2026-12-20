package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RepositoryInitializerTest {
    private val dir = Files.createTempDirectory("init test ").toFile()
    private val executor = JvmProcessExecutor()
    private val initializer = RepositoryInitializer(executor)

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun gitLeavesExistingFilesUntrackedAndRejectsNestedAndRepeatSetup() =
        runTest {
            val file = dir.resolve("existing file.txt")
            file.writeText("unchanged\n")
            initializer.initialize(dir.path, VcsSystem.GIT).getOrThrow()
            val git = DefaultGitService(executor, dir.path)
            assertTrue(git.history(1).getOrThrow().isEmpty())
            val status = git.status().getOrThrow()
            assertTrue(status.staged.isEmpty())
            assertEquals(VcsChangeType.UNTRACKED, status.unstaged.single().type)
            val head = dir.resolve(".git/HEAD").readText()
            val child = dir.resolve("child").apply { mkdir() }
            for (system in VcsSystem.entries) {
                assertTrue(initializer.initialize(dir.path, system).isFailure)
                assertTrue(initializer.initialize(child.path, system).isFailure)
                assertFalse(child.resolve(system.marker).exists())
            }
            assertEquals(head, dir.resolve(".git/HEAD").readText())
            assertEquals("unchanged\n", file.readText())
            assertFalse(dir.resolve(".hg").exists())
        }

    @Test
    fun mercurialStartsWithEmptyHistoryAndUntrackedFiles() =
        runTest {
            assumeTrue(executor.execute(listOf("hg", "version")).getOrNull()?.isSuccess == true, "hg is unavailable")
            dir.resolve("example.txt").writeText("example")
            initializer.initialize(dir.path, VcsSystem.MERCURIAL).getOrThrow()
            val hg = MercurialService(executor, dir.path)
            assertTrue(hg.scopes().getOrThrow().isEmpty())
            assertTrue(hg.history(1).getOrThrow().isEmpty())
            val status = hg.status().getOrThrow()
            assertEquals(VcsChangeType.UNTRACKED, status.unstaged.single().type)
            assertTrue(initializer.initialize(dir.path, VcsSystem.GIT).isFailure)
            assertFalse(dir.resolve(".git").exists())
        }

    @Test
    fun invalidPathsAndLinkedWorktreeMarkersAreUntouched() =
        runTest {
            val missing = dir.resolve("missing")
            assertTrue(initializer.initialize(missing.path, VcsSystem.GIT).isFailure)
            assertFalse(missing.exists())
            val marker = dir.resolve(".git")
            marker.writeText("gitdir: ../shared/worktrees/example\n")
            assertTrue(initializer.initialize(marker.path, VcsSystem.GIT).isFailure)
            assertTrue(initializer.initialize(dir.path, VcsSystem.GIT).isFailure)
            assertTrue(marker.readText().startsWith("gitdir:"))
        }
}
