package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption

private const val MAX_CONFLICT_BYTES = 2_000_000L
private const val TEXT_REQUIRED = "Use an external resolver for binary, large or non-UTF-8 files."

/** A snapshot of one unmerged text file. Stages two and three reflect Git's order during rebase too. */
public class GitConflict internal constructor(
    /** Repository-relative path of the conflicted file. */
    public val path: String,
    /** Common ancestor, absent for concurrent additions. */
    public val base: String?,
    /** Index stage two, the checked out side. */
    public val ours: String,
    /** Index stage three, the incoming side. */
    public val theirs: String,
    /** Working file at the time the editor was opened. */
    public val working: String,
    internal val index: String,
)

/** Loads the base, both sides and current working text without modifying the index. */
public suspend fun DefaultGitService.readConflict(path: String): Result<GitConflict> =
    gitCatching {
        withContext(Dispatchers.IO) {
            val file = conflictFile(path)
            val markerSize =
                rawOutput("check-attr", "-z", "conflict-marker-size", "--", path)
                    .split('\u0000')
                    .getOrNull(2)
                    ?.toIntOrNull()
            check(markerSize == null || markerSize !in 1..6) {
                "Resolve files with short custom conflict markers externally."
            }
            val index = rawOutput("ls-files", "-u", "-z", "--", path)
            val stages =
                index.split('\u0000').filter { it.isNotEmpty() }.associate { entry ->
                    val (mode, sha, stage) = entry.substringBefore('\t').split(' ')
                    check(mode.startsWith("100") && entry.substringAfter('\t') == path) {
                        "Only regular file conflicts can be edited here."
                    }
                    stage to sha
                }
            check("2" in stages && "3" in stages) { "Resolve this deletion or rename in the working tree." }
            GitConflict(
                path,
                stages["1"]?.let { blob(it) },
                blob(stages.getValue("2")),
                blob(stages.getValue("3")),
                Files.readString(file).checkedText(),
                index,
            )
        }
    }

/** Saves and stages the reviewed result only if the checkout and conflict have not changed. */
public suspend fun DefaultGitService.resolveConflict(
    snapshot: GitConflict,
    result: String,
): Result<Unit> =
    gitCatching {
        withContext(Dispatchers.IO) {
            val path = snapshot.path
            val file = conflictFile(path)
            check(
                rawOutput("ls-files", "-u", "-z", "--", path) == snapshot.index &&
                    Files.readString(file) == snapshot.working,
            ) { "The conflict changed. Reopen it before saving." }
            check(!containsConflictMarkers(result)) { "Resolve the remaining conflict markers before staging." }
            Files.writeString(
                file,
                result,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS,
            )
            stage(listOf(path)).getOrThrow()
        }
    }

/** Detects a remaining Git marker block, with default or longer markers. */
public fun containsConflictMarkers(text: String): Boolean = text.lineSequence().any(markerLine::matches)

private val markerLine = Regex("(<{7,}|>{7,}|[|]{7,})( .*)?")

private fun DefaultGitService.conflictFile(path: String): Path {
    val root = Path.of(repositoryPath).toRealPath()
    val file = root.resolve(path).normalize()
    check(file.startsWith(root) && file.toRealPath() == file && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
        "Expected a regular file inside the working tree."
    }
    check(Files.size(file) <= MAX_CONFLICT_BYTES) { TEXT_REQUIRED }
    return file
}

private suspend fun DefaultGitService.rawOutput(vararg args: String): String {
    val result = runRaw(args.toList()).getOrThrow()
    check(result.isSuccess) { result.stderr }
    return result.stdout
}

private suspend fun DefaultGitService.blob(sha: String): String {
    check(rawOutput("cat-file", "-s", sha).trim().toLong() <= MAX_CONFLICT_BYTES) { TEXT_REQUIRED }
    return rawOutput("cat-file", "blob", sha).checkedText()
}

private fun String.checkedText(): String {
    check('\u0000' !in this && '\uFFFD' !in this) { TEXT_REQUIRED }
    return this
}
