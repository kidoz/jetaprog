package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.process.ProcessExecutor

private const val LOOKUP_TIMEOUT_MS = 15000L
private val remotePattern =
    Regex(
        """(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)([a-z0-9-]+/[a-z0-9_.-]+)""",
        RegexOption.IGNORE_CASE,
    )

internal fun githubRepository(remote: String): String? =
    remotePattern
        .matchEntire(remote.trim().trimEnd('/').removeSuffix(".git"))
        ?.groupValues
        ?.get(1)
        ?.takeUnless { it.substringAfter('/') in setOf(".", "..") }

internal fun issueNumber(
    repository: String,
    input: String,
): Int? {
    val prefix = "https://github.com/$repository/issues/"
    val value = input.trim().trimEnd('/')
    val digits = if (value.startsWith(prefix, true)) value.drop(prefix.length) else value.removePrefix("#")
    return digits.takeIf { it.matches(Regex("[1-9][0-9]*")) }?.toIntOrNull()
}

@Serializable
internal data class GitHubIssue(
    val number: Int,
    val title: String,
    val url: String,
    val state: String,
) {
    val label: String get() = "#$number $title"
    val draft: String get() = "Review GitHub issue #$number and propose a fix.\n$url\nIssue title: $title"
}

internal suspend fun ProcessExecutor.originRepository(root: String): String {
    val result = execute(listOf("git", "remote", "get-url", "origin"), workingDirectory = root).getOrThrow()
    return githubRepository(result.stdout).takeIf { result.isSuccess }
        ?: error("Set a GitHub.com origin to load issues.")
}

/** Only send a validated number and repository to gh. Never forward a pasted URL or issue body. */
internal suspend fun ProcessExecutor.lookupIssue(
    root: String,
    input: String,
): Result<GitHubIssue> =
    try {
        val repo = originRepository(root)
        val number = issueNumber(repo, input) ?: error("Use an issue number or a GitHub issue URL from $repo.")
        val result =
            execute(
                listOf(
                    "gh",
                    "issue",
                    "view",
                    number.toString(),
                    "--repo",
                    "github.com/$repo",
                    "--json",
                    "number,title,url,state",
                ),
                workingDirectory = root,
                environment = mapOf("GH_PROMPT_DISABLED" to "1", "GH_NO_UPDATE_NOTIFIER" to "1"),
                timeoutMillis = LOOKUP_TIMEOUT_MS,
            ).getOrElse { error("Could not run GitHub CLI. Check that gh is installed and available.") }
        check(result.isSuccess) { "Could not read #$number. Check gh authentication, access and the issue number." }
        val issue = Json.decodeFromString<GitHubIssue>(result.stdout)
        check(issue.number == number && issue.url.equals("https://github.com/$repo/issues/$number", true)) {
            "Select an issue from $repo. Pull requests and moved issues are unsupported."
        }
        Result.success(issue.copy(title = issue.title.replace(Regex("\\s+"), " ").trim()))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
