package su.kidoz.jetaprog.vcs

/**
 * Parses `git log` output produced with a NUL-delimited
 * pretty format into [GitCommit]s.
 *
 * Expected per-line format:
 * `%H<NUL>%h<NUL>%s<NUL>%an<NUL>%ae<NUL>%ar<NUL>%D<NUL>%P`
 */
public object GitLogParser {
    /** NUL character used as the field delimiter in the pretty format. */
    public val fieldSeparator: String get() = "\u0000"

    /** The `--pretty=format:` string that produces parseable output. */
    public const val PRETTY_FORMAT: String =
        "%H%x00%h%x00%s%x00%an%x00%ae%x00%ar%x00%D%x00%P"

    private const val MIN_FIELDS = 6
    private const val REFS_INDEX = 6
    private const val PARENTS_INDEX = 7
    private const val HEAD_PREFIX = "HEAD -> "

    /** Parses [output] into commits, skipping any malformed lines. */
    public fun parse(output: String): List<GitCommit> =
        output
            .lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split(fieldSeparator)
                if (parts.size < MIN_FIELDS) return@mapNotNull null
                GitCommit(
                    hash = parts[0],
                    shortHash = parts[1],
                    message = parts[2],
                    author = parts[3],
                    authorEmail = parts[4],
                    relativeDate = parts[5],
                    refs = parts.getOrNull(REFS_INDEX).parseRefs(),
                    parents =
                        parts
                            .getOrNull(PARENTS_INDEX)
                            .orEmpty()
                            .split(' ')
                            .filter(String::isNotBlank),
                )
            }.toList()

    private fun String?.parseRefs(): List<String> =
        this
            ?.split(", ")
            ?.map { it.removePrefix(HEAD_PREFIX).trim() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()
}
