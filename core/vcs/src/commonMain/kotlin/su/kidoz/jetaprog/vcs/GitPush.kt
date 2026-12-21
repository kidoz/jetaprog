package su.kidoz.jetaprog.vcs

private const val PREVIEW_LIMIT = 250
private const val HEADS = "refs/heads/"

/** The target is opaque outside the service. In particular, never put a push URL in the UI. */
internal class PushTarget(
    val branch: String,
    val head: String,
    val remote: String,
    val destination: String,
    val expected: String?,
    private val url: String,
) {
    fun matches(other: PushTarget): Boolean =
        branch == other.branch && head == other.head && remote == other.remote &&
            destination == other.destination && expected == other.expected && url == other.url
}

/** A local snapshot of one branch and the last fetched destination. */
public class GitPushPreview internal constructor(
    internal val target: PushTarget,
    public val commits: List<GitCommit>,
    public val outgoing: Int,
    public val remoteOnly: Int,
) {
    public val branch: String get() = target.branch
    public val destination: String get() = "${target.remote}/${target.destination}"
    public val remoteTip: String? get() = target.expected
}

private suspend fun DefaultGitService.output(vararg args: String): String {
    val result = runRaw(args.toList()).getOrThrow()
    check(result.isSuccess) { result.stderr.ifBlank { "git ${args.first()} failed" } }
    return result.stdout.trimEnd('\n', '\r')
}

private suspend fun DefaultGitService.pushTarget(): PushTarget {
    val ref = runRaw(listOf("symbolic-ref", "--quiet", "HEAD")).getOrThrow().stdout.trim()
    check(ref.startsWith(HEADS)) { "Check out a local branch before pushing." }
    val branch = ref.removePrefix(HEADS)
    val format = "%(objectname)%09%(push:remotename)%09%(push:remoteref)%09%(push)"
    val fields = output("for-each-ref", "--format=$format", ref).split('\t')
    check(fields.size == 4 && fields.first().isNotBlank()) { "Create a commit before pushing." }
    val remotes = output("remote").lines().filter { it.isNotBlank() }
    val remote = fields[1].ifBlank { if ("origin" in remotes) "origin" else remotes.singleOrNull().orEmpty() }
    check(remote in remotes) { "Configure a push remote for $branch before pushing." }
    val urls = output("remote", "get-url", "--push", "--all", "--", remote).lines()
    check(urls.size == 1) { "Select a remote with a single push URL before pushing." }
    val trackingPrefix = "refs/remotes/$remote/"
    val destinationRef =
        fields[2].ifBlank {
            if (fields[3].startsWith(trackingPrefix)) HEADS + fields[3].removePrefix(trackingPrefix) else ref
        }
    check(destinationRef.startsWith(HEADS)) { "Push preview requires a branch destination." }
    val destination = destinationRef.removePrefix(HEADS)
    val tracking = "$trackingPrefix$destination"
    val tip = runRaw(listOf("rev-parse", "--verify", "--quiet", tracking)).getOrThrow()
    check(tip.isSuccess || tip.exitCode == 1) { "Could not read the remote-tracking branch." }
    return PushTarget(branch, fields.first(), remote, destination, tip.stdout.trim().ifEmpty { null }, urls.single())
}

/** Prepare without contacting the remote. A missing tracking ref can only create a new branch. */
public suspend fun DefaultGitService.previewPush(): Result<GitPushPreview> =
    gitCatching {
        val target = pushTarget()
        val base = target.expected
        val range = if (base == null) target.head else "$base..${target.head}"
        val outgoing = output("rev-list", "--count", range, "--").toInt()
        val remoteOnly = if (base == null) 0 else output("rev-list", "--count", "${target.head}..$base", "--").toInt()
        val log =
            output(
                "log",
                "--no-color",
                "--no-show-signature",
                "--topo-order",
                "-n",
                PREVIEW_LIMIT.toString(),
                "--pretty=format:${GitLogParser.PRETTY_FORMAT}",
                range,
                "--",
            )
        val commits = GitLogParser.parse(log)
        check(
            commits.size == minOf(outgoing, PREVIEW_LIMIT),
        ) { "Could not read the outgoing commits. Refresh and retry." }
        GitPushPreview(target, commits, outgoing, remoteOnly)
    }

/** Recheck checkout, destination and local tracking tip, then send only the reviewed object. */
public suspend fun DefaultGitService.pushReviewed(
    preview: GitPushPreview,
    force: Boolean,
): Result<String> =
    gitCatching {
        val target = preview.target
        check(target.matches(pushTarget())) { "Branch or destination changed. Review the push again." }
        check(!force || target.expected != null) { "Fetch the remote branch before force pushing." }
        check(force || preview.remoteOnly == 0) { "The remote has other commits. Update your branch before pushing." }
        val ref = HEADS + target.destination
        val args =
            buildList {
                add("push")
                add("--no-follow-tags")
                if (force || target.expected == null) add("--force-with-lease=$ref:${target.expected.orEmpty()}")
                add("--")
                add(target.remote)
                add("${target.head}:$ref")
            }
        val result = runRaw(args).getOrThrow()
        check(result.isSuccess) { result.stderr.ifBlank { "Push failed. Fetch the remote branch and review again." } }
        result.stderr.ifBlank { result.stdout }
    }
