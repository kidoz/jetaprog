package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Creates local repository metadata in an existing, unversioned directory. */
public class RepositoryInitializer(
    private val executor: ProcessExecutor,
) {
    /** Check the folder before offering initialization. The write operation repeats this check. */
    public suspend fun validate(directory: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            gitCatching {
                availableDirectory(directory)
                Unit
            }
        }

    /** Use the installed tool's defaults. Never add, commit or replace working files. */
    public suspend fun initialize(
        directory: String,
        system: VcsSystem,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            gitCatching {
                val target = availableDirectory(directory)
                val command =
                    when (system) {
                        VcsSystem.GIT -> listOf("git", "init")
                        VcsSystem.MERCURIAL -> listOf("hg", "--noninteractive", "init")
                    }
                val config =
                    ProcessConfig(
                        command = command,
                        workingDirectory = target.toString(),
                        timeoutMillis = 30_000,
                        unsetEnvironment =
                            setOf(
                                "GIT_DIR",
                                "GIT_WORK_TREE",
                                "GIT_COMMON_DIR",
                                "GIT_OBJECT_DIRECTORY",
                                "GIT_INDEX_FILE",
                                "GIT_NAMESPACE",
                            ),
                        environment = mapOf("HGPLAIN" to "1", "GIT_TERMINAL_PROMPT" to "0"),
                    )
                val result =
                    executor.executeRaw(config).getOrElse { cause ->
                        if (cause is CancellationException) throw cause
                        error("Could not run ${command.first()}. Check that it is on PATH. ${cause.message.orEmpty()}")
                    }
                check(result.isSuccess) {
                    result.stderr
                        .ifBlank { result.stdout }
                        .trim()
                        .ifBlank { "${system.label} initialization failed." }
                }
                check(Files.isDirectory(target.resolve(system.marker), LinkOption.NOFOLLOW_LINKS)) {
                    "${system.label} did not create ${system.marker} in the selected directory."
                }
            }
        }

    private fun availableDirectory(directory: String): Path {
        require(directory.isNotBlank()) { "Choose a directory." }
        val path = Path.of(directory)
        require(path.isAbsolute && Files.isDirectory(path)) { "Choose an existing directory." }
        val target = path.toRealPath()
        for (dir in generateSequence(target) { it.parent }) {
            for (provider in VcsSystem.entries) {
                check(!Files.exists(dir.resolve(provider.marker), LinkOption.NOFOLLOW_LINKS)) {
                    "Already under ${provider.label} version control in $dir. Choose a different directory."
                }
            }
            check(!Files.isDirectory(dir.resolve(".svn"))) { "Already under Subversion version control in $dir." }
            val bareGit =
                Files.isRegularFile(dir.resolve("HEAD")) &&
                    Files.isDirectory(dir.resolve("objects")) && Files.isDirectory(dir.resolve("refs"))
            check(!bareGit) { "This directory is inside a Git repository at $dir." }
        }
        return target
    }
}
