package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.CancellationException
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor

private const val HG_TIMEOUT = 30_000L
private const val LOG_FIELDS = 10
private const val LOG_TEMPLATE =
    "{node}\\0{node|short}\\0{desc|firstline}\\0{author|person}\\0{author|email}\\0{date|age}\\0" +
        "{branch}\\0{join(bookmarks, '\\x1f')}\\0{p1node}\\0{p2node}\\0"
private val nodePattern = Regex("[0-9a-f]{40}")

/** Local Mercurial review using machine-readable, NUL-delimited hg output. */
public class MercurialService(
    private val executor: ProcessExecutor,
    private val root: String,
    private val executable: String = "hg",
) : VcsReview {
    private suspend fun run(vararg args: String): String {
        val result =
            executor
                .executeRaw(
                    ProcessConfig(
                        command = listOf(executable, "--noninteractive", *args),
                        workingDirectory = root,
                        environment = mapOf("HGPLAIN" to "1", "HGENCODING" to "UTF-8"),
                        timeoutMillis = HG_TIMEOUT,
                    ),
                ).getOrThrow()
        check(result.isSuccess) { result.stderr.trim().ifBlank { "hg ${args.first()} failed" } }
        return result.stdout
    }

    override suspend fun status(): Result<VcsStatus> =
        hgResult {
            VcsStatus(branch = run("branch").trimEnd(), changes = changes(run("status", "-0")))
        }

    /** Lists every branch head separately, followed by bookmarks. */
    public suspend fun scopes(): Result<List<VcsBranch>> =
        hgResult {
            val current = run("log", "-r", ".", "-T", "{node}")
            val heads = run("log", "-r", "head()", "-T", "{branch}\\0{node}\\0").fields()
            val bookmarks = run("bookmarks", "-T", "{bookmark}\\0{node}\\0").fields()

            fun refs(
                values: List<String>,
                kind: VcsRefKind,
            ) = values.chunked(2).map { (name, node) ->
                VcsBranch(name, node == current, sha = node, kind = kind)
            }
            refs(heads, VcsRefKind.HEAD) + refs(bookmarks, VcsRefKind.BOOKMARK)
        }

    override suspend fun history(
        limit: Int,
        branch: VcsBranch?,
        offset: Int,
    ): Result<List<VcsRevision>> =
        hgResult {
            val revisions = if (branch == null) "all()" else "ancestors(${node(branch.sha.orEmpty())})"
            run("log", "-r", "limit(sort($revisions, -rev), $limit, $offset)", "-T", LOG_TEMPLATE)
                .fields()
                .chunked(LOG_FIELDS)
                .map { fields ->
                    VcsRevision(
                        fields[0],
                        fields[1],
                        fields[2],
                        fields[3],
                        fields[4],
                        fields[5],
                        refs = listOf(fields[6]) + fields[7].split('\u001f').filter(String::isNotEmpty),
                        parents = fields.takeLast(2).filter { parent -> parent.any { it != '0' } },
                    )
                }
        }

    override suspend fun diff(
        path: String,
        staged: Boolean,
    ): Result<String> =
        hgResult {
            require(!staged) { "Mercurial has no staging area." }
            run("diff", "--git", "--", "path:$path")
        }

    override suspend fun commitDetails(hash: String): Result<VcsRevisionDetails> =
        hgResult {
            val message = run("log", "-r", node(hash), "-T", "{desc}")
            val files = changes(run("status", "-0", "--change", hash))
            VcsRevisionDetails(hash, message, files.map { VcsRevisionFile(it.path, it.type) })
        }

    override suspend fun commitFileDiff(
        hash: String,
        path: String,
    ): Result<String> =
        hgResult {
            run("diff", "--git", "--change", node(hash), "--", "path:$path")
        }

    private fun changes(output: String): List<VcsChange> =
        output.fields().map { entry ->
            val type =
                when (entry.first()) {
                    'M' -> VcsChangeType.MODIFIED
                    'A' -> VcsChangeType.ADDED
                    'R', '!' -> VcsChangeType.DELETED
                    '?' -> VcsChangeType.UNTRACKED
                    else -> VcsChangeType.UNKNOWN
                }
            VcsChange(entry.drop(2), type, staged = false)
        }

    private fun String.fields(): List<String> = if (isEmpty()) emptyList() else removeSuffix("\u0000").split('\u0000')

    private fun node(hash: String): String = hash.also { require(nodePattern.matches(it)) }
}

private inline fun <T> hgResult(action: () -> T): Result<T> =
    try {
        Result.success(action())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
