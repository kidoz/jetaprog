package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

/** Uses the selected SDK and the solution's NuGet configuration. No shell or global source changes. */
public class NuGetClient(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
) {
    /** Query the configured feeds. Exact searches enumerate versions of one ID. */
    public suspend fun search(
        entry: String,
        term: String,
        prerelease: Boolean,
        exact: Boolean = false,
    ): NuGetResults =
        withContext(Dispatchers.IO) {
            val query = term.trim()
            require(query.isNotEmpty() && !query.startsWith('-') && !query.startsWith('@')) {
                "Enter a package name or search term."
            }
            val args =
                buildList {
                    addAll(listOf("package", "search", query, "--format", "json"))
                    if (prerelease) add("--prerelease")
                    if (exact) add("--exact-match") else addAll(listOf("--take", "30"))
                }
            parseNuGetResults(execute(entry, args))
        }

    /** List outdated top-level and optional transitive packages from configured feeds. */
    public suspend fun outdated(
        entry: String,
        project: String? = null,
        includeTransitive: Boolean = true,
    ): List<NuGetAuditPackage> {
        val target = project ?: entry
        val args =
            buildList {
                addAll(listOf("list", target, "package", "--outdated", "--format", "json"))
                if (includeTransitive) add("--include-transitive")
            }
        val output = withContext(Dispatchers.IO) { execute(target, args) }
        return parseNuGetAuditPackages(output)
    }

    /** List vulnerable top-level and transitive packages reported by configured NuGet sources. */
    public suspend fun vulnerable(
        entry: String,
        project: String? = null,
    ): List<NuGetAuditPackage> {
        val target = project ?: entry
        val args = listOf("list", target, "package", "--vulnerable", "--include-transitive", "--format", "json")
        val output = withContext(Dispatchers.IO) { execute(target, args) }
        return parseNuGetAuditPackages(output)
    }

    /** Install or update a package reference to an exact version via the SDK package command. */
    public suspend fun setPackageVersion(
        project: String,
        packageId: String,
        version: String,
    ): String {
        require(Regex("""^[A-Za-z0-9][A-Za-z0-9._-]*$""").matches(packageId)) { "Invalid package ID" }
        require(version.isNotBlank() && !version.startsWith('-')) { "Invalid package version" }
        withContext(Dispatchers.IO) {
            execute(project, listOf("package", "add", packageId, "--project", project, "--version", version))
        }
        return "Updated $packageId to $version"
    }

    /** Apply an explicitly reviewed change. Restore after removal to refresh the project's assets file. */
    public suspend fun apply(change: NuGetChange): Unit =
        withContext(Dispatchers.IO) {
            val file = File(change.project).canonicalPath
            val version = change.version
            if (version != null) {
                execute(change.entry, listOf("package", "add", change.id, "--project", file, "--version", version))
            } else {
                execute(change.entry, listOf("package", "remove", change.id, "--project", file))
                try {
                    execute(change.entry, listOf("restore", file))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error("Removed ${change.id}, but restore failed. ${failure.message}")
                }
            }
        }

    private suspend fun execute(
        entry: String,
        arguments: List<String>,
    ): String {
        val config =
            ProcessConfig(
                command = listOf(tools.cli) + arguments,
                workingDirectory = File(entry).canonicalFile.parent,
                environment = tools.environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                timeoutMillis = TIMEOUT_MS,
            )
        val result = processes.executeRaw(config).getOrThrow()
        check(result.isSuccess) {
            (result.stdout + "\n" + result.stderr)
                .trim()
                .takeLast(ERROR_LIMIT)
                .ifBlank { "NuGet exited with code ${result.exitCode}." }
        }
        return result.stdout
    }

    private companion object {
        const val TIMEOUT_MS = 120_000L
        const val ERROR_LIMIT = 1200
    }
}

private fun JsonObject.text(name: String): String? = get(name)?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

private fun JsonObject.problems(): List<String> =
    get("problems")?.jsonArray.orEmpty().mapNotNull { it.jsonObject.text("text") }

internal fun parseNuGetResults(output: String): NuGetResults {
    val start = output.indexOf('{')
    val end = output.lastIndexOf('}')
    check(start >= 0 && end > start) { "NuGet returned no search data." }
    val root = Json.parseToJsonElement(output.substring(start, end + 1)).jsonObject
    val hits = mutableListOf<NuGetHit>()
    val problems = root.problems().toMutableList()
    for (result in root["searchResult"]?.jsonArray.orEmpty()) {
        val source = result.jsonObject
        val name = source.text("sourceName").orEmpty()
        problems.addAll(source.problems().map { "$name · $it" })
        for (item in source["packages"]?.jsonArray.orEmpty()) {
            val pkg = item.jsonObject
            val id = pkg.text("id") ?: continue
            val version = pkg.text("latestVersion") ?: pkg.text("version") ?: continue
            hits.add(NuGetHit(id, version, name))
        }
    }
    return NuGetResults(hits.distinct(), problems.distinct())
}
