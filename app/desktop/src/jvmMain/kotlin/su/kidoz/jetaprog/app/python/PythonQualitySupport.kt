package su.kidoz.jetaprog.app.python

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal data class CoverageFileEntry(
    val path: String,
    val percent: Double,
    val covered: Int,
    val total: Int,
    val missingLines: List<Int>,
)

internal data class CoverageSummary(
    val percent: Double,
    val coveredLines: Int,
    val numStatements: Int,
    val files: List<CoverageFileEntry>,
)

internal data class ProfileRow(
    val functionName: String,
    val file: String,
    val line: Int,
    val calls: Long,
    val totalMs: Double,
    val cumulativeMs: Double,
)

internal data class DockerContainerInfo(
    val id: String,
    val name: String,
    val image: String,
    val status: String,
)

internal data class DevcontainerInfo(
    val name: String?,
    val image: String?,
    val service: String?,
    val workspaceFolder: String?,
    val composeFiles: List<String>,
)

internal data class VulnerablePackage(
    val name: String,
    val version: String,
    val vulnIds: List<String>,
    val fixVersions: List<String>,
)

private val qualityJson = Json { ignoreUnknownKeys = true }

internal fun parseCoverageJson(jsonText: String): CoverageSummary? =
    runCatching {
        val root = qualityJson.parseToJsonElement(jsonText).jsonObject
        val totals = root["totals"] as? JsonObject ?: JsonObject(emptyMap())
        val percent = (totals["percent_covered"] as? kotlinx.serialization.json.JsonPrimitive)?.doubleOrNull ?: 0.0
        val covered = (totals["covered_lines"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0
        val stmts = (totals["num_statements"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0
        val files = mutableListOf<CoverageFileEntry>()
        (root["files"] as? JsonObject)?.forEach { (path, el) ->
            val obj = el as? JsonObject ?: return@forEach
            val summary = obj["summary"] as? JsonObject ?: return@forEach
            val missing =
                (obj["missing_lines"] as? JsonArray)
                    .orEmpty()
                    .mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull }
            val filePercent =
                (summary["percent_covered"] as? kotlinx.serialization.json.JsonPrimitive)?.doubleOrNull ?: 0.0
            val cov = (summary["covered_lines"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0
            val tot = (summary["num_statements"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0
            files.add(CoverageFileEntry(path, filePercent, cov, tot, missing))
        }
        CoverageSummary(percent, covered, stmts, files.sortedBy { it.path })
    }.getOrNull()

internal fun parseProfileJson(jsonText: String): List<ProfileRow> =
    runCatching {
        val arr = qualityJson.parseToJsonElement(jsonText) as? JsonArray ?: return emptyList()
        arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val file = obj["file"]?.jsonPrimitive?.content ?: return@mapNotNull null
            ProfileRow(
                functionName = obj["func"]?.jsonPrimitive?.content.orEmpty(),
                file = file,
                line = (obj["line"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0,
                calls = (obj["calls"] as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull ?: 0L,
                totalMs = (obj["total_ms"] as? kotlinx.serialization.json.JsonPrimitive)?.doubleOrNull ?: 0.0,
                cumulativeMs = (obj["cumulative_ms"] as? kotlinx.serialization.json.JsonPrimitive)?.doubleOrNull ?: 0.0,
            )
        }
    }.getOrDefault(emptyList())

internal fun parseDockerPsJsonLines(text: String): List<DockerContainerInfo> =
    text
        .lineSequence()
        .mapNotNull { line ->
            val trimmed = line.trim()
            if (!trimmed.startsWith('{')) return@mapNotNull null
            val obj =
                runCatching { qualityJson.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = obj["ID"]?.jsonPrimitive?.content ?: obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            DockerContainerInfo(
                id = id,
                name = obj["Names"]?.jsonPrimitive?.content ?: obj["names"]?.jsonPrimitive?.content.orEmpty(),
                image = obj["Image"]?.jsonPrimitive?.content ?: obj["image"]?.jsonPrimitive?.content.orEmpty(),
                status = obj["Status"]?.jsonPrimitive?.content ?: obj["status"]?.jsonPrimitive?.content.orEmpty(),
            )
        }.toList()

internal fun parseDevcontainerJsonc(jsonc: String): DevcontainerInfo? =
    runCatching {
        val root = qualityJson.parseToJsonElement(LaunchJsonImport.stripJsonc(jsonc)) as? JsonObject ?: return null
        val composeFiles =
            when (val raw = root["dockerComposeFile"]) {
                is kotlinx.serialization.json.JsonPrimitive -> listOfNotNull(raw.content.takeIf { it.isNotBlank() })
                is JsonArray -> raw.mapNotNull { it.jsonPrimitive.content.takeIf { s -> s.isNotBlank() } }
                else -> emptyList()
            }
        DevcontainerInfo(
            name = (root["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content,
            image = (root["image"] as? kotlinx.serialization.json.JsonPrimitive)?.content,
            service = (root["service"] as? kotlinx.serialization.json.JsonPrimitive)?.content,
            workspaceFolder = (root["workspaceFolder"] as? kotlinx.serialization.json.JsonPrimitive)?.content,
            composeFiles = composeFiles,
        )
    }.getOrNull()

internal fun parsePipAuditJson(jsonText: String): List<VulnerablePackage>? =
    runCatching {
        val root = qualityJson.parseToJsonElement(jsonText).jsonObject
        val deps = root["dependencies"] as? JsonArray ?: return null
        deps.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val vulns = obj["vulns"] as? JsonArray ?: emptyList()
            if (vulns.isEmpty()) return@mapNotNull null
            val ids = vulns.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
            val fixes =
                vulns
                    .flatMap {
                        (it as? JsonObject)?.get("fix_versions")?.jsonArray.orEmpty().mapNotNull { v ->
                            v.jsonPrimitive.content
                        }
                    }.distinct()
            VulnerablePackage(
                name = obj["name"]?.jsonPrimitive?.content.orEmpty(),
                version = obj["version"]?.jsonPrimitive?.content.orEmpty(),
                vulnIds = ids,
                fixVersions = fixes,
            )
        }
    }.getOrNull()

/** Execution target for running Python commands locally, in Docker, or over SSH. */
internal sealed interface PythonExecTarget {
    data object Local : PythonExecTarget

    data class DockerExec(
        val container: String,
        val workdir: String? = null,
    ) : PythonExecTarget

    data class SshRemote(
        val host: String,
        val user: String = "",
        val port: Int? = null,
        val workdir: String? = null,
    ) : PythonExecTarget

    /** Wrap a base Python command with the transport needed to reach this target. */
    fun wrapCommand(base: List<String>): List<String> =
        when (this) {
            is Local -> {
                base
            }

            is DockerExec -> {
                listOf("docker", "exec") +
                    if (workdir.isNullOrBlank()) {
                        emptyList()
                    } else {
                        listOf("-w", workdir) +
                            listOf(container) + base
                    }
            }

            is SshRemote -> {
                val dest = if (user.isBlank()) host else "$user@$host"
                val inner = base.joinToString(" ") { shellQuoteSingle(it) }
                val remoteCmd = if (workdir.isNullOrBlank()) inner else "cd ${shellQuoteSingle(workdir)} && $inner"
                listOf("ssh", "-o", "BatchMode=yes") +
                    if (port == null) {
                        emptyList()
                    } else {
                        listOf("-p", port.toString()) +
                            listOf(dest, remoteCmd)
                    }
            }
        }
}

internal fun shellQuoteSingle(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

/** Split a shell-like command line on spaces while honoring single and double quotes. */
internal fun splitCommandLine(input: String): List<String> {
    val out = mutableListOf<String>()
    val current = StringBuilder()
    var quote: Char? = null
    var hasToken = false
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        when {
            quote != null -> {
                if (ch == quote) {
                    quote = null
                } else if (ch == '\\' && quote == '"' && i + 1 < input.length) {
                    current.append(input[i + 1])
                    i++
                } else {
                    current.append(ch)
                }
                hasToken = true
            }

            ch == '\'' || ch == '"' -> {
                quote = ch
                hasToken = true
            }

            ch.isWhitespace() -> {
                if (hasToken || current.isNotEmpty()) {
                    out.add(current.toString())
                    current.setLength(0)
                    hasToken = false
                }
            }

            else -> {
                current.append(ch)
                hasToken = true
            }
        }
        i++
    }
    if (hasToken || current.isNotEmpty()) out.add(current.toString())
    return out
}
