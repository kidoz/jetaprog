package su.kidoz.jetaprog.app.agent

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A linked worktree is created beside the repository, not inside it, receives the ignored
 * files it needs, and is looked after once its session ends.
 */
class GitAgentWorktreeLauncherTest {
    private val directory = Files.createTempDirectory("jetaprog-worktree").toFile()
    private val fileSystem: FileSystem = JvmFileSystem()

    @AfterTest
    fun cleanup() {
        directory.deleteRecursively()
    }

    @Test
    fun parallelPreviewPinsBothCheckoutsAndRejectsADriftedHead() =
        runTest {
            val root = File(directory, "project").apply { mkdirs() }
            val executor = JvmProcessExecutor()

            suspend fun git(
                path: String,
                vararg args: String,
            ): String {
                val command = listOf("git", "-c", "user.name=Test", "-c", "user.email=test@example.org") + args
                val result = executor.execute(command, workingDirectory = path, timeoutMillis = 10_000).getOrThrow()
                check(result.isSuccess) { result.stderr }
                return result.stdout.trim()
            }
            git(root.path, "init")
            File(root, "Reader.kt").writeText("base  \n")
            git(root.path, "add", "Reader.kt")
            git(root.path, "commit", "--no-gpg-sign", "--allow-empty", "-m", "base")
            val launcher = GitAgentWorktreeLauncher(executor, fileSystem)
            val plans = launcher.prepareAlternatives(root.path).getOrThrow()
            assertEquals(3, plans.map { it.tree.path }.distinct().size)
            assertTrue(plans.none { File(it.tree.path).exists() })
            val commit = git(root.path, "rev-parse", "HEAD")
            assertEquals(null, launcher.mainConflict(root.path, commit, "Reader.kt", "base  \n"))
            assertNotNull(launcher.mainConflict(root.path, commit, "Reader.kt", "edit  \n"))
            assertNotNull(launcher.mainConflict(root.path, commit, "Reader.kt", null))
            assertEquals(null, launcher.mainConflict(root.path, commit, "[new].kt", null))
            assertNotNull(launcher.mainConflict(root.path, commit, "[new].kt", ""))
            assertNotNull(launcher.mainConflict(root.path, "invalid", "Reader.kt", "base  \n"))
            for (plan in plans.take(2)) {
                val tree = launcher.createNamed(root.path, plan, "HEAD", "Alternative").getOrThrow()
                assertEquals(commit, git(tree.path, "rev-parse", "HEAD"))
                assertEquals(tree.branch, git(tree.path, "branch", "--show-current"))
                val scratch = File(tree.path, "local.txt")
                assertFalse(scratch.exists())
                scratch.writeText(tree.path)
            }
            assertFalse(File(root, "local.txt").exists())
            git(root.path, "commit", "--no-gpg-sign", "--allow-empty", "-m", "moved")
            assertTrue(launcher.createNamed(root.path, plans.last(), "HEAD", "Third").isFailure)
            assertFalse(File(plans.last().tree.path).exists())
        }

    @Test
    fun onlyLocalIssueNumbersReachGitHubAndPullRequestsAreRejected() =
        runTest {
            var url = "https://github.com/acme/demo/issues/42"
            val git =
                ScriptedGit { command ->
                    when (command.first()) {
                        "git" -> ok("git@github.com:acme/demo.git")
                        "gh" -> ok("""{"url":"$url","title":"Empty input","number":42,"state":"OPEN"}""")
                        else -> error("Unexpected command")
                    }
                }
            for (input in listOf("0", "--help", "https://github.com/acme/other/issues/42", "42; echo")) {
                assertTrue(git.lookupIssue("/repo", input).isFailure)
            }
            assertTrue(git.commands.none { it.second.first() == "gh" })
            assertEquals("#42 Empty input", git.lookupIssue("/repo", "#42").getOrThrow().label)
            val args = git.commands.last().second
            assertEquals(listOf("gh", "issue", "view", "42", "--repo", "github.com/acme/demo"), args.take(6))
            assertTrue(git.lookupIssue("/repo", url).isSuccess)
            url = "https://github.com/acme/demo/pull/42"
            assertTrue(git.lookupIssue("/repo", "42").isFailure)
        }

    @Test
    fun createPutsTheCheckoutOutsideTheMainTree() =
        runTest {
            val git = ScriptedGit { ok("/repo\n") }
            val directories = mutableListOf<String>()
            val fileSystem = mockk<FileSystem>()
            coEvery { fileSystem.exists(any()) } returns false
            coEvery { fileSystem.createDirectory(any()) } answers {
                directories += firstArg<String>()
                Result.success(Unit)
            }
            val worktree =
                GitAgentWorktreeLauncher(git, fileSystem) { "abc12345" }
                    .create("/repo/app")
                    .getOrThrow()

            assertEquals("/repo.worktrees/abc12345", worktree.path)
            assertEquals("jetaprog/abc12345", worktree.branch)
            assertEquals(listOf("/repo.worktrees"), directories)
            assertEquals("/repo/app" to listOf("git", "rev-parse", "--show-toplevel"), git.commands[0])
            assertEquals(
                "/repo" to
                    listOf(
                        "git",
                        "worktree",
                        "add",
                        "-b",
                        "jetaprog/abc12345",
                        "/repo.worktrees/abc12345",
                        "HEAD",
                    ),
                git.commands[1],
            )
            assertFalse(worktree.path.startsWith("/repo/"))
        }

    @Test
    fun aProjectThatIsNotARepositoryDoesNotAddAWorktree() =
        runTest {
            val git = ScriptedGit { ProcessResult(exitCode = 128, stdout = "", stderr = "not a git repo") }
            val result = GitAgentWorktreeLauncher(git, fileSystem).create("/tmp/notes")

            assertEquals(WORKTREE_NOT_GIT_NOTICE, result.exceptionOrNull()?.message)
            assertEquals(1, git.commands.size)
        }

    @Test
    fun aNewWorktreeReceivesTheIgnoredFilesWorktreeincludeNames() =
        runTest {
            val repo = repository(include = "# secrets\n.env\nconfig/\n")
            write(repo, ".env", "TOKEN=1")
            write(repo, "config/local.yml", "port: 8080")
            val git =
                ScriptedGit { command ->
                    when (command[1]) {
                        "rev-parse" -> ok(repo.path + "\n")
                        "ls-files" -> ok(".env\u0000config/local.yml\u0000")
                        else -> ok("")
                    }
                }

            val worktree =
                GitAgentWorktreeLauncher(git, fileSystem) { "abc12345" }
                    .create(repo.path)
                    .getOrThrow()

            assertEquals(
                File(repo.parentFile, "repo.worktrees/abc12345").canonicalFile,
                File(worktree.path).canonicalFile,
            )
            assertEquals("TOKEN=1", File(worktree.path, ".env").readText())
            assertEquals("port: 8080", File(worktree.path, "config/local.yml").readText())
            // Git picks the files, so its matching rules apply and a tracked file is never copied.
            assertEquals(
                repo.path to
                    listOf(
                        "git",
                        "ls-files",
                        "--others",
                        "--ignored",
                        "--exclude-standard",
                        "-z",
                        "--",
                        ".env",
                        "config/",
                    ),
                git.commands[2],
            )
        }

    @Test
    fun withoutWorktreeincludeGitIsNotAskedForFiles() =
        runTest {
            val repo = repository()
            val git = rootGit(repo)

            assertNotNull(GitAgentWorktreeLauncher(git, fileSystem).create(repo.path).getOrThrow())

            assertEquals(listOf("rev-parse", "worktree"), git.commands.map { it.second[1] })
        }

    @Test
    fun aFileThatCannotBeCopiedUndoesTheNewWorktree() =
        runTest {
            val repo = repository(include = ".env\n")
            // Listed, but gone by the time it is copied.
            val git =
                ScriptedGit { command ->
                    when (command[1]) {
                        "rev-parse" -> ok(repo.path + "\n")
                        "ls-files" -> ok(".env\u0000")
                        else -> ok("")
                    }
                }

            val result =
                GitAgentWorktreeLauncher(git, fileSystem) { "abc12345" }
                    .create(repo.path)

            assertEquals("Could not copy .env into the worktree.", result.exceptionOrNull()?.message)
            val undo = git.commands.drop(3).map { it.second }
            assertEquals(
                listOf("git", "worktree", "remove", "--force", File(repo.parentFile, "repo.worktrees/abc12345").path),
                undo[1],
            )
            assertEquals(listOf("git", "branch", "-d", "jetaprog/abc12345"), undo[2])
        }

    @Test
    fun leftoversCountWhatTheMainCheckoutLacks() =
        runTest {
            val repo = repository()
            val worktree = File(repo.parentFile, "repo.worktrees/abc12345").apply { mkdirs() }
            // Brought to Main already.
            write(worktree, "src/A.kt", "fixed")
            write(repo, "src/A.kt", "fixed")
            // Changed there, not here.
            write(worktree, "src/B.kt", "changed")
            write(repo, "src/B.kt", "before")
            // New and renamed files that Main does not have.
            write(worktree, "notes.txt", "new")
            write(worktree, "moved.kt", "moved")
            val nul = '\u0000'
            val status = " M src/A.kt$nul M src/B.kt$nul?? notes.txt${nul}RM moved.kt${nul}old name.kt$nul"
            val git =
                ScriptedGit { command ->
                    when (command[1]) {
                        "rev-parse" -> ok(repo.path + "\n")
                        "status" -> ok(status)
                        "rev-list" -> ok("2\n")
                        else -> ok("")
                    }
                }
            val tree = AgentWorktree(worktree.path, "jetaprog/abc12345")

            val leftovers = GitAgentWorktreeLauncher(git, fileSystem).leftovers(repo.path, tree).getOrThrow()

            assertEquals(WorktreeLeftovers(files = 3, commits = 2), leftovers)
            assertEquals(
                worktree.path to listOf("git", "status", "--porcelain", "-z", "--untracked-files=all"),
                git.commands[1],
            )
            assertEquals(repo.path to listOf("git", "rev-list", "--count", "HEAD..jetaprog/abc12345"), git.commands[2])
        }

    @Test
    fun listKeepsTheWorktreesJetaProgCreated() =
        runTest {
            val repo = repository()
            val nul = '\u0000'

            /** One record of `git worktree list --porcelain -z`, closed the way Git closes it. */
            fun record(
                path: String,
                head: String,
                vararg fields: String,
            ): String = (listOf("worktree $path", "HEAD $head") + fields.asList()).joinToString("$nul") + "$nul$nul"

            // Main first, then one JetaProg made, one of another kind, one whose folder is gone, and a detached one.
            val listing =
                record(repo.path, "111", "branch refs/heads/main") +
                    record("/repo.worktrees/abc12345", "222", "branch refs/heads/jetaprog/abc12345") +
                    record("/repo.worktrees/feature", "333", "branch refs/heads/feature/x") +
                    record(
                        "/repo.worktrees/gone0000",
                        "444",
                        "branch refs/heads/jetaprog/gone0000",
                        "prunable gitdir file points to a non-existent location",
                    ) +
                    record("/repo.worktrees/detached", "555", "detached")
            val git = ScriptedGit { ok(listing) }
            val nested = repo.resolve("nested project").apply { mkdir() }
            val kept = GitAgentWorktreeLauncher(git, fileSystem).list(nested.path).getOrThrow()

            assertEquals(listOf(AgentWorktree("/repo.worktrees/abc12345", "jetaprog/abc12345")), kept)
            assertEquals(nested.path to listOf("git", "worktree", "list", "--porcelain", "-z"), git.commands.single())
        }

    @Test
    fun aListingGitRefusesIsAFailure() =
        runTest {
            val repo = repository()
            val git = ScriptedGit { ProcessResult(exitCode = 128, stdout = "", stderr = "fatal: not a git repository") }

            val result = GitAgentWorktreeLauncher(git, fileSystem).list(repo.path)

            assertEquals("fatal: not a git repository", result.exceptionOrNull()?.message)
        }

    @Test
    fun removeKeepsABranchGitRefusesToDelete() =
        runTest {
            val repo = repository()
            val tree =
                AgentWorktree(
                    File(repo.parentFile, "repo.worktrees/abc12345").apply { mkdirs() }.path,
                    "jetaprog/abc12345",
                )
            val git =
                ScriptedGit { command ->
                    when (command[1]) {
                        "rev-parse" -> ok(repo.path + "\n")
                        "branch" -> ProcessResult(exitCode = 1, stdout = "", stderr = "not fully merged")
                        else -> ok("")
                    }
                }

            val branchRemoved = GitAgentWorktreeLauncher(git, fileSystem).remove(repo.path, tree).getOrThrow()

            assertFalse(branchRemoved, "its commits stay on the branch")
            assertEquals(listOf("git", "worktree", "remove", "--force", tree.path), git.commands[1].second)
        }

    @Test
    fun aRemovalGitRefusesIsAFailureThatStopsThere() =
        runTest {
            val repo = repository()
            val tree = AgentWorktree("/elsewhere/locked", "jetaprog/abc12345")
            val git =
                ScriptedGit { command ->
                    when (command[1]) {
                        "rev-parse" -> ok(repo.path + "\n")
                        "worktree" -> ProcessResult(exitCode = 128, stdout = "", stderr = "fatal: it is locked")
                        else -> ok("")
                    }
                }

            val result = GitAgentWorktreeLauncher(git, fileSystem).remove(repo.path, tree)

            assertEquals("fatal: it is locked", result.exceptionOrNull()?.message)
            assertEquals(listOf("rev-parse", "worktree"), git.commands.map { it.second[1] })
        }

    /** Git that knows the repository [repo] and succeeds at everything else. */
    private fun rootGit(repo: File): ScriptedGit =
        ScriptedGit { command ->
            if (command[1] == "rev-parse") ok(repo.path + "\n") else ok("")
        }

    private fun repository(include: String? = null): File =
        File(directory, "repo").apply {
            mkdirs()
            include?.let { resolve(WORKTREE_INCLUDE_FILE).writeText(it) }
        }

    private fun write(
        root: File,
        relative: String,
        text: String,
    ) {
        root.resolve(relative).apply { parentFile.mkdirs() }.writeText(text)
    }

    /** Git as the launcher uses it: every command is recorded and answered by [answer]. */
    private class ScriptedGit(
        private val answer: (List<String>) -> ProcessResult,
    ) : ProcessExecutor {
        val commands = mutableListOf<Pair<String?, List<String>>>()

        override suspend fun execute(
            command: List<String>,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> {
            commands += workingDirectory to command
            return Result.success(answer(command))
        }

        override suspend fun executeShell(
            command: String,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = Result.failure(UnsupportedOperationException())

        override suspend fun start(config: ProcessConfig): Result<RunningProcess> =
            Result.failure(UnsupportedOperationException())
    }
}

private fun ok(stdout: String): ProcessResult = ProcessResult(exitCode = 0, stdout = stdout, stderr = "")
