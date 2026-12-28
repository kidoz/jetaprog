package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.net.URLEncoder

private const val GITHUB_TIMEOUT = 45000L
private const val LOG_LIMIT = 16000
private const val COMMENT_LIMIT = 4000
private const val SHA_LENGTH = 8
private const val PULL_FIELDS =
    "number,title,url,state,headRefName,headRefOid,baseRefName," +
        "isCrossRepository,isDraft,statusCheckRollup,reviewDecision"
private val githubJson = Json { ignoreUnknownKeys = true }
private val commitId = Regex("[a-f0-9]{40}|[a-f0-9]{64}")
private val runSuffix = Regex("""([1-9][0-9]*)(?:/job/[0-9]+)?/?""")
private val githubEnvironment =
    mapOf(
        "GH_PROMPT_DISABLED" to "1",
        "GH_NO_UPDATE_NOTIFIER" to "1",
        "GIT_TERMINAL_PROMPT" to "0",
        "GH_HOST" to "github.com",
        "NO_COLOR" to "1",
    )

internal enum class CiStatus(
    val label: String,
) {
    NONE("No checks"),
    RUNNING("CI pending"),
    FAILED("CI failed"),
    PASSED("CI passed"),
    SKIPPED("CI skipped"),
}

@Serializable
internal data class PullCheck(
    val name: String? = null,
    val workflowName: String? = null,
    val detailsUrl: String? = null,
    val conclusion: String? = null,
    val status: String? = null,
    val context: String? = null,
    val state: String? = null,
) {
    val label: String get() =
        listOfNotNull(workflowName?.takeIf(String::isNotBlank), name ?: context ?: "Check")
            .joinToString(" / ")
    val result: String get() = conclusion?.takeIf(String::isNotBlank) ?: state ?: status ?: "Pending"
    val ci: CiStatus get() =
        when (result.uppercase()) {
            "SUCCESS" -> CiStatus.PASSED
            "NEUTRAL", "SKIPPED" -> CiStatus.SKIPPED
            "FAILURE", "ERROR", "CANCELLED", "TIMED_OUT", "ACTION_REQUIRED" -> CiStatus.FAILED
            "STARTUP_FAILURE", "STALE" -> CiStatus.FAILED
            else -> CiStatus.RUNNING
        }

    fun runId(repository: String): Long? {
        val prefix = "https://github.com/$repository/actions/runs/"
        val link = detailsUrl?.takeIf { it.startsWith(prefix, true) } ?: return null
        return runSuffix
            .matchEntire(link.drop(prefix.length))
            ?.groupValues
            ?.get(1)
            ?.toLongOrNull()
    }
}

@Serializable
internal data class GitHubReview(
    val author: PullAuthor? = null,
    val state: String,
)

@Serializable
internal data class GitHubPull(
    val number: Int,
    val title: String,
    val url: String,
    val state: String,
    val headRefName: String,
    val headRefOid: String,
    val baseRefName: String,
    val isCrossRepository: Boolean,
    val isDraft: Boolean = false,
    val statusCheckRollup: List<PullCheck>? = null,
    val reviewDecision: String? = null,
    val latestReviews: List<GitHubReview> = emptyList(),
) {
    val checks: List<PullCheck> get() = statusCheckRollup.orEmpty()
    val open: Boolean get() = state == "OPEN"
    val ci: CiStatus get() =
        when {
            checks.isEmpty() -> CiStatus.NONE
            checks.any { it.ci == CiStatus.FAILED } -> CiStatus.FAILED
            checks.any { it.ci == CiStatus.RUNNING } -> CiStatus.RUNNING
            checks.any { it.ci == CiStatus.PASSED } -> CiStatus.PASSED
            else -> CiStatus.SKIPPED
        }
    val badge: String get() =
        when (state) {
            "MERGED" -> "#$number merged"
            "CLOSED" -> "#$number closed"
            else -> "#$number · ${ci.label}"
        }
    val ready: Boolean get() =
        open && !isDraft && ci !in setOf(CiStatus.FAILED, CiStatus.RUNNING) &&
            reviewDecision !in setOf("CHANGES_REQUESTED", "REVIEW_REQUIRED")
}

internal data class PullCheckout(
    val path: String,
    val repository: String,
    val branch: String,
    val sha: String,
)

internal data class PullReport(
    val checkout: PullCheckout,
    val base: String,
    val pull: GitHubPull?,
) {
    val current: Boolean get() = pull?.headRefOid == checkout.sha
    val revision: String get() = checkout.sha.take(SHA_LENGTH)
}

@Serializable
internal data class PullAuthor(
    val login: String,
)

@Serializable
internal data class PullComment(
    val user: PullAuthor? = null,
    val body: String? = null,
    val path: String? = null,
    val line: Int? = null,
    val state: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("submitted_at") val submittedAt: String? = null,
) {
    val heading: String get() =
        listOfNotNull(
            user?.login ?: "GitHub",
            state,
            path?.let { if (line == null) it else "$it:$line" },
        ).joinToString(" · ")
}

@Serializable
private data class RunIdentity(
    val databaseId: Long,
    val headSha: String,
)

@Serializable
private data class MergeResult(
    val merged: Boolean,
)

internal sealed interface PullAction {
    data object Refresh : PullAction

    data class Create(
        val base: String,
        val title: String,
        val body: String,
    ) : PullAction

    data object Push : PullAction

    data object Merge : PullAction

    data object Comments : PullAction

    data class Log(
        val check: PullCheck,
    ) : PullAction

    data class Retry(
        val check: PullCheck,
    ) : PullAction

    data object Cleanup : PullAction
}

/** All operations target the checkout shown in the preview. No agent or remote text is executed as a command. */
internal class GitHubPulls(
    private val processes: ProcessExecutor,
) {
    private suspend fun command(
        path: String,
        args: List<String>,
        failure: String,
        input: String? = null,
    ): String {
        val config = ProcessConfig(args, path, githubEnvironment, GITHUB_TIMEOUT, standardInput = input)
        val result =
            processes.executeRaw(config).getOrElse {
                if (it is CancellationException) throw it
                error("Could not run ${args.first()}. Check installation and project trust.")
            }
        check(result.isSuccess) { failure }
        return result.stdout.trim()
    }

    private suspend fun checkout(path: String): PullCheckout {
        val repository = processes.originRepository(path)
        val branch = command(path, listOf("git", "symbolic-ref", "--short", "HEAD"), "Switch to a local branch first.")
        val sha = command(path, listOf("git", "rev-parse", "--verify", "HEAD"), "Commit your changes first.")
        check(branch.isNotBlank() && !branch.startsWith("-") && commitId.matches(sha)) { "Invalid branch or revision." }
        return PullCheckout(path, repository, branch, sha)
    }

    private suspend fun PullCheckout.gh(vararg args: String): String =
        command(
            path,
            listOf("gh") + args + listOf("--repo", "github.com/$repository"),
            "GitHub request failed. Check gh authentication and repository access.",
        )

    private suspend fun PullCheckout.api(
        endpoint: String,
        method: String = "GET",
        json: String? = null,
    ): String {
        val args = listOf("gh", "api", "--hostname", "github.com", "--method", method, "repos/$repository$endpoint")
        val input = if (json == null) emptyList() else listOf("--input", "-")
        return command(
            path,
            args + input,
            "GitHub rejected the request. Refresh and check access and branch rules.",
            json,
        )
    }

    suspend fun load(path: String): PullReport = load(checkout(path))

    private fun GitHubPull.belongsTo(target: PullCheckout): Boolean =
        !isCrossRepository && headRefName == target.branch && number > 0 &&
            url.equals("https://github.com/${target.repository}/pull/$number", true) && commitId.matches(headRefOid)

    suspend fun load(
        target: PullCheckout,
        reviews: Boolean = false,
    ): PullReport {
        val fields = if (reviews) "$PULL_FIELDS,latestReviews" else PULL_FIELDS
        val raw =
            target.gh("pr", "list", "--head", target.branch, "--state", "all", "--limit", "10", "--json", fields)
        val pulls =
            githubJson.decodeFromString<List<GitHubPull>>(raw).filter {
                it.belongsTo(target)
            }
        val pull = pulls.firstOrNull { it.open } ?: pulls.firstOrNull { it.headRefOid == target.sha }
        val base =
            if (pull?.open == true) {
                pull.baseRefName
            } else {
                githubJson.parseToJsonElement(target.api("")).let { repo ->
                    repo.jsonObject
                        .getValue("default_branch")
                        .jsonPrimitive.content
                }
            }
        return PullReport(target, base, pull)
    }

    suspend fun tracked(
        target: PullCheckout,
        number: Int,
    ): GitHubPull {
        val raw = target.gh("pr", "view", number.toString(), "--json", "$PULL_FIELDS,latestReviews")
        val pull = githubJson.decodeFromString<GitHubPull>(raw)
        check(pull.number == number && pull.belongsTo(target)) { "GitHub returned a different pull request." }
        return pull
    }

    /** Only the generated integration ref may be queried or submitted by the remote dashboard. */
    suspend fun published(target: PullCheckout): Boolean {
        require(target.branch == "jetaprog/verified-${target.sha.take(12)}" && commitId.matches(target.sha))
        val sha = branchTip(target, target.branch) ?: return false
        check(sha == target.sha) { "The publication branch now points to a different commit." }
        return true
    }

    suspend fun checkBase(
        target: PullCheckout,
        base: String,
    ) {
        val tip = checkNotNull(branchTip(target, base)) { "The base branch is missing on GitHub." }
        check(tip != target.sha) { "The base branch already points to the verified commit." }
    }

    private suspend fun branchTip(
        target: PullCheckout,
        branch: String,
    ): String? {
        val ref = "heads/$branch"
        val encoded = ref.split('/').joinToString("/") { URLEncoder.encode(it, Charsets.UTF_8) }
        val raw = target.api("/git/matching-refs/$encoded")
        val matches =
            githubJson.parseToJsonElement(raw).jsonArray.filter {
                it.jsonObject
                    .getValue("ref")
                    .jsonPrimitive.content == "refs/$ref"
            }
        if (matches.isEmpty()) return null
        val sha =
            matches
                .single()
                .jsonObject
                .getValue("object")
                .jsonObject
                .getValue("sha")
                .jsonPrimitive.content
        check(commitId.matches(sha)) { "GitHub returned an invalid commit." }
        return sha
    }

    suspend fun draft(
        target: PullCheckout,
        request: PullAction.Create,
    ): Int {
        check(published(target)) { "The verified branch is missing on GitHub. Refresh before retrying." }
        val payload =
            buildJsonObject {
                put("head", target.branch)
                put("base", request.base)
                put("title", request.title.trim())
                put("body", request.body)
                put("draft", true)
            }
        val response = githubJson.parseToJsonElement(target.api("/pulls", "POST", payload.toString())).jsonObject
        val number =
            response
                .getValue("number")
                .jsonPrimitive.content
                .toInt()
        check(number > 0 && response.getValue("draft").jsonPrimitive.content == "true")
        check(
            response
                .getValue("head")
                .jsonObject
                .getValue("sha")
                .jsonPrimitive.content == target.sha,
        )
        check(
            response
                .getValue("base")
                .jsonObject
                .getValue("ref")
                .jsonPrimitive.content == request.base,
        )
        check(
            response.getValue("html_url").jsonPrimitive.content.equals(
                "https://github.com/${target.repository}/pull/$number",
                true,
            ),
        )
        return number
    }

    private suspend fun verify(report: PullReport): GitHubPull {
        val expected = checkNotNull(report.pull)
        val latest = load(report.checkout.path)
        val current = latest.pull
        check(
            latest.checkout == report.checkout && current != null && current.number == expected.number &&
                current.headRefOid == expected.headRefOid && current.baseRefName == expected.baseRefName &&
                current.state == expected.state,
        ) { "Checkout or pull request changed. Refresh first." }
        return current
    }

    private suspend fun push(target: PullCheckout) {
        val remote =
            command(
                target.path,
                listOf("git", "remote", "get-url", "--push", "--all", "origin"),
                "Cannot read the push destination.",
            )
        check(githubRepository(remote).equals(target.repository, true)) { "Push destination differs from origin." }
        command(
            target.path,
            listOf("git", "push", "--", remote, "${target.sha}:refs/heads/${target.branch}"),
            "Push failed. Check authentication and update the branch before retrying.",
        )
    }

    suspend fun create(
        report: PullReport,
        request: PullAction.Create,
    ) {
        val target = report.checkout
        val latest = load(target.path)
        check(latest.checkout == target && latest.pull?.open != true) {
            "Branch changed or a PR already exists. Refresh first."
        }
        val base = request.base.trim()
        require(base.isNotEmpty() && base != target.branch && request.title.isNotBlank()) {
            "Choose a different base and a title."
        }
        command(target.path, listOf("git", "check-ref-format", "refs/heads/$base"), "Invalid base branch.")
        push(target)
        val payload =
            buildJsonObject {
                put("head", target.branch)
                put("base", base)
                put("title", request.title.trim())
                put("body", request.body)
            }
        try {
            target.api("/pulls", "POST", payload.toString())
        } catch (failure: IllegalStateException) {
            if (failure is CancellationException) throw failure
            error("Pushed ${report.revision}. Could not confirm PR creation. Refresh and check the base and access.")
        }
    }

    suspend fun publish(report: PullReport) {
        check(verify(report).open && !report.current) { "Refresh the pull request before pushing." }
        push(report.checkout)
    }

    suspend fun merge(report: PullReport) {
        val current = verify(report)
        check(current.ready && report.current) { "Check the latest revision, reviews and CI before merging." }
        val payload =
            buildJsonObject {
                put("sha", current.headRefOid)
                put("merge_method", "merge")
            }
        val result = report.checkout.api("/pulls/${current.number}/merge", "PUT", payload.toString())
        check(githubJson.decodeFromString<MergeResult>(result).merged) { "GitHub did not merge this pull request." }
    }

    suspend fun checkCleanup(report: PullReport) {
        check(verify(report).state == "MERGED" && report.current) {
            "Only a merged, unchanged checkout can be removed."
        }
        val status =
            command(
                report.checkout.path,
                listOf("git", "status", "--porcelain", "--ignored", "--untracked-files=all"),
                "Could not check the worktree.",
            )
        check(status.isEmpty()) { "Local or ignored files remain. Use the worktree tab to review and close it." }
    }

    suspend fun comments(report: PullReport): List<PullComment> {
        val number = verify(report).number
        val endpoints = listOf("/issues/$number/comments", "/pulls/$number/reviews", "/pulls/$number/comments")
        return endpoints
            .flatMap {
                val raw = report.checkout.api("$it?per_page=100")
                githubJson.decodeFromString<List<PullComment>>(raw)
            }.filter { !it.body.isNullOrBlank() || it.state != null }
            .sortedByDescending { it.submittedAt ?: it.createdAt }
            .map { it.copy(body = it.body?.take(COMMENT_LIMIT)) }
    }

    private suspend fun runId(
        report: PullReport,
        check: PullCheck,
    ): Long {
        val current = verify(report)
        val target = report.checkout
        val id = check.runId(target.repository)
        check(
            id != null && check.ci == CiStatus.FAILED &&
                current.checks.any {
                    it.runId(target.repository) == id && it.ci == CiStatus.FAILED
                },
        ) { "This failed GitHub Actions run is no longer available." }
        val raw = target.gh("run", "view", id.toString(), "--json", "databaseId,headSha")
        val identity = githubJson.decodeFromString<RunIdentity>(raw)
        check(identity.databaseId == id && identity.headSha == current.headRefOid) {
            "The run belongs to another revision."
        }
        return id
    }

    suspend fun failedLog(
        report: PullReport,
        check: PullCheck,
    ): String {
        val id = runId(report, check)
        val log = report.checkout.gh("run", "view", id.toString(), "--log-failed")
        return log.takeLast(LOG_LIMIT).ifBlank { "No failed step output available." }
    }

    suspend fun retry(
        report: PullReport,
        check: PullCheck,
    ) {
        val id = runId(report, check)
        check(report.pull?.open == true) { "This pull request is closed." }
        report.checkout.gh("run", "rerun", id.toString(), "--failed")
    }
}
