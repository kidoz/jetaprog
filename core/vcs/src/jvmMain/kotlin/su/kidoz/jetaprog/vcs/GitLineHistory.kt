package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

private const val MAX_BYTES = 2_000_000
private val objectId = Regex("[0-9a-f]{40}([0-9a-f]{24})?")

/** One immutable Git tree entry. Paths are literal and relative to the owning worktree. */
public data class GitLineSource(
    /** Full commit ID. */
    val commit: String,
    /** File name at that commit, including any historical directory. */
    val path: String,
)

/** One attributed line. Source line numbers are zero-based, including after a rename. */
public data class GitAttribution(
    /** Revision which last changed this line. */
    val origin: GitLineSource,
    /** Earlier file used by blame, when present. */
    val previous: GitLineSource?,
    /** Position in the originating revision. */
    val originalLine: Int,
    /** Name recorded on the commit. */
    val author: String,
    /** ISO date in the author's time zone. */
    val date: String,
    /** First line of the commit message. */
    val subject: String,
    /** Content used to verify line alignment. */
    val text: String,
)

/** A committed text snapshot and its repository for subsequent, revision-pinned queries. */
public class GitLineHistory private constructor(
    private val git: DefaultGitService,
    /** File at the resolved HEAD revision. */
    public val source: GitLineSource,
    /** Original text including the final line terminator. */
    public val text: String,
) {
    /** Loads one zero-based, inclusive range in this snapshot. */
    public suspend fun blame(lines: IntRange): List<GitAttribution> {
        require(lines.first >= 0 && !lines.isEmpty() && lines.last - lines.first < 100)
        val output =
            git.readLinesCommand(
                "blame",
                "--line-porcelain",
                "--encoding=UTF-8",
                "--no-textconv",
                "-L",
                "${lines.first + 1},${lines.last + 1}",
                source.commit,
                "--",
                source.path,
            )
        return parseBlame(output, lines)
    }

    /** Reads a regular text blob at either end of a historical change. */
    public suspend fun read(file: GitLineSource): String = if (file == source) text else git.readTextBlob(file)

    /** Entry point for observing the current file across checkouts and commits. */
    public companion object {
        /** Follows the closest repository, including linked worktrees, for the lifetime of the collector. */
        public fun observe(
            executor: ProcessExecutor,
            file: File,
        ): Flow<Result<GitLineHistory>> =
            flow<Result<GitLineHistory>> {
                val path = file.absoluteFile.normalize()
                val root =
                    generateSequence(path.parentFile) { it.parentFile }.firstOrNull {
                        it.resolve(".git").exists() || it.resolve(".hg").exists()
                    }
                if (root == null || !root.resolve(".git").exists()) {
                    emit(Result.failure(IllegalStateException("This file is outside a Git repository.")))
                    return@flow
                }
                val git = DefaultGitService(executor, root.path)
                val relative = path.relativeTo(root).invariantSeparatorsPath
                GitRepoInfoReader(root.path)
                    .metadataChanges()
                    .map {
                        gitCatching {
                            git.readLinesCommand("rev-parse", "--verify", "HEAD").trim().also {
                                check(objectId.matches(it)) { "No commits yet." }
                            }
                        }
                    }.distinctUntilChanged()
                    .collect { head ->
                        emit(
                            gitCatching {
                                val source = GitLineSource(head.getOrThrow(), relative)
                                GitLineHistory(git, source, git.readTextBlob(source))
                            },
                        )
                    }
            }.flowOn(Dispatchers.IO)
    }
}

private suspend fun DefaultGitService.readTextBlob(source: GitLineSource): String {
    require(objectId.matches(source.commit))
    val entry = readLinesCommand("ls-tree", "-lz", source.commit, "--", source.path)
    check(entry.substringAfter('\t', "") == source.path + '\u0000') { "No committed version of this file." }
    val fields = entry.substringBefore('\t').split(Regex(" +"))
    check(fields[0] in setOf("100644", "100755") && fields[1] == "blob") { "Select a regular text file." }
    check(fields[3].toLong() <= MAX_BYTES) { "File is too large for line inspection." }
    val content = readLinesCommand("cat-file", "blob", fields[2])
    check('\u0000' !in content && '\uFFFD' !in content) { "Line inspection requires UTF-8 text." }
    return content
}

private suspend fun DefaultGitService.readLinesCommand(vararg arguments: String): String {
    val result = runRaw(arguments.toList()).getOrThrow()
    check(result.isSuccess) {
        if (arguments.first() ==
            "rev-parse"
        ) {
            "No commits yet."
        } else {
            result.stderr.take(256).ifBlank { "Git history unavailable." }
        }
    }
    return result.stdout
}

internal fun parseBlame(
    output: String,
    lines: IntRange,
): List<GitAttribution> {
    val rows = mutableListOf<GitAttribution>()
    val records = output.splitToSequence('\n').iterator()
    while (records.hasNext()) {
        val header = records.next().split(' ')
        if (header.first().isEmpty()) break
        check(objectId.matches(header[0]) && header[2].toInt() == lines.first + rows.size + 1)
        val fields = mutableMapOf<String, String>()
        var record = records.next()
        while (!record.startsWith('\t')) {
            fields[record.substringBefore(' ')] = record.substringAfter(' ')
            record = records.next()
        }
        val previous =
            fields["previous"]?.let {
                GitLineSource(it.substringBefore(' '), decodeName(it.substringAfter(' ')))
            }
        val time = Instant.ofEpochSecond(fields.getValue("author-time").toLong())
        val zone = ZoneOffset.of(fields.getValue("author-tz"))
        rows +=
            GitAttribution(
                GitLineSource(header[0], decodeName(fields.getValue("filename"))),
                previous,
                header[1].toInt() - 1,
                fields.getValue("author").take(256),
                time.atOffset(zone).toLocalDate().toString(),
                fields["summary"].orEmpty().take(512),
                record.substring(1).removeSuffix("\r"),
            )
    }
    check(rows.size == lines.last - lines.first + 1) { "Git returned an incomplete line range." }
    return rows
}

// Git quotes paths containing control characters or non-ASCII bytes using C escapes.
private fun decodeName(value: String): String {
    if (!value.startsWith('"')) return value
    require(value.endsWith('"'))
    val data = value.substring(1, value.lastIndex).encodeToByteArray()
    val result = ByteArrayOutputStream()
    var i = 0
    while (i < data.size) {
        val byte = data[i++].toInt()
        if (byte != '\\'.code) {
            result.write(byte)
            continue
        }
        val escape = data[i++].toInt().toChar()
        if (escape in '0'..'7') {
            result.write(data.decodeToString(i - 1, i + 2).toInt(8))
            i += 2
        } else {
            val index = "abtnvfr\\\"".indexOf(escape)
            require(index >= 0)
            result.write("\u0007\b\t\n\u000b\u000c\r\\\""[index].code)
        }
    }
    return result.toByteArray().decodeToString(throwOnInvalidSequence = true)
}
