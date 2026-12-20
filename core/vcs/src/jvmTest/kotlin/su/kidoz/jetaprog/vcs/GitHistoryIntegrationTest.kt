package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitHistoryIntegrationTest {
    private val dir = Files.createTempDirectory("jetaprog-history").toFile()
    private val executor = JvmProcessExecutor()
    private val git = DefaultGitService(executor, dir.path)
    private val reader = GitRepoInfoReader(dir.path)

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private suspend fun command(vararg args: String) {
        val result = executor.execute(listOf("git", *args), workingDirectory = dir.path).getOrThrow()
        assertTrue(result.isSuccess, result.stderr)
    }

    private suspend fun diverge(conflict: Boolean = false): GitBranch {
        command("init", "--initial-branch=main")
        command("config", "user.name", "Test")
        command("config", "user.email", "test@example.com")
        command("config", "commit.gpgSign", "false")
        command("config", "color.ui", "always")
        assertTrue(git.history(10).getOrThrow().isEmpty())
        change("shared", "root")
        assertTrue(git.createBranch("feature/api").isSuccess)
        change(if (conflict) "shared" else "api", "feature")
        command("update-ref", "refs/remotes/origin/api", "HEAD")
        command("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/api")
        assertTrue(git.checkout("main").isSuccess)
        change("shared", "main")
        return reader.read()!!.branches.single { !it.isCurrent }
    }

    private suspend fun change(
        path: String,
        message: String,
    ) {
        dir.resolve(path).writeText("$message\n")
        git.stage(listOf(path)).getOrThrow()
        assertTrue(git.commit(message).isSuccess)
    }

    @Test
    fun allBranchesAndScopedAncestryListOrderedHistory() =
        runTest {
            diverge()
            val remote = reader.read()!!.remoteBranches.single()
            assertEquals("origin/api", remote.name)
            val history = git.history(10).getOrThrow()
            val older = git.history(1, remote, offset = 1).getOrThrow()
            assertEquals("root", older.single().message)
            assertEquals(setOf("root", "main", "feature"), history.map { it.message }.toSet())
            assertEquals(listOf("feature", "root"), git.history(10, remote).getOrThrow().map { it.message })
        }
}
