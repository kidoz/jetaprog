package su.kidoz.jetaprog.build.dotnet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Advisory entry reported for a vulnerable NuGet package. */
public data class NuGetVulnerability(
    val severity: String,
    val advisoryUrl: String?,
)

/** Package reported by outdated or vulnerability listing. */
public data class NuGetAuditPackage(
    val id: String,
    val requestedVersion: String?,
    val resolvedVersion: String?,
    val latestVersion: String?,
    val autoReferenced: Boolean,
    val transitive: Boolean,
    val vulnerabilities: List<NuGetVulnerability>,
)

private val auditJson = Json { ignoreUnknownKeys = true }

/** Extract the JSON document from CLI output that may include banners or warnings around it. */
internal fun extractJsonObjectText(output: String): String? {
    val start = output.indexOf('{')
    val end = output.lastIndexOf('}')
    return if (start >= 0 && end > start) output.substring(start, end + 1) else null
}

/** Parse `dotnet list package --outdated|--vulnerable --format json` output. */
public fun parseNuGetAuditPackages(output: String): List<NuGetAuditPackage> {
    val jsonText = extractJsonObjectText(output) ?: return emptyList()
    val root = runCatching { auditJson.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return emptyList()
    val result = mutableListOf<NuGetAuditPackage>()
    for (project in root["projects"]?.jsonArray.orEmpty()) {
        for (framework in project.jsonObject["frameworks"]?.jsonArray.orEmpty()) {
            val obj = framework.jsonObject
            for ((key, isTransitive) in listOf("topLevelPackages" to false, "transitivePackages" to true)) {
                for (pkg in obj[key]?.jsonArray.orEmpty()) {
                    val item = pkg.jsonObject
                    val id = item["id"]?.jsonPrimitive?.contentOrNull ?: continue
                    val vulns =
                        item["vulnerabilities"]?.jsonArray.orEmpty().mapNotNull { v ->
                            val vo = v as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                            NuGetVulnerability(
                                severity = vo["severity"]?.jsonPrimitive?.contentOrNull ?: "Unknown",
                                advisoryUrl =
                                    vo["advisoryurl"]?.jsonPrimitive?.contentOrNull
                                        ?: vo["advisoryUrl"]?.jsonPrimitive?.contentOrNull,
                            )
                        }
                    result +=
                        NuGetAuditPackage(
                            id = id,
                            requestedVersion = item["requestedVersion"]?.jsonPrimitive?.contentOrNull,
                            resolvedVersion = item["resolvedVersion"]?.jsonPrimitive?.contentOrNull,
                            latestVersion = item["latestVersion"]?.jsonPrimitive?.contentOrNull,
                            autoReferenced = item["autoReferenced"]?.jsonPrimitive?.contentOrNull == "true",
                            transitive = isTransitive,
                            vulnerabilities = vulns,
                        )
                }
            }
        }
    }
    return result.distinctBy { Triple(it.id, it.transitive, it.latestVersion) }
}

/** Parse `obj/project.assets.json` into package id -> direct dependency package ids for the first target. */
public fun parseTransitiveDependencies(assetsJson: String): Map<String, List<String>> {
    val root = runCatching { auditJson.parseToJsonElement(assetsJson).jsonObject }.getOrNull() ?: return emptyMap()
    val targets = root["targets"]?.jsonObject ?: return emptyMap()
    val target =
        targets.values.filterIsInstance<kotlinx.serialization.json.JsonObject>().firstOrNull() ?: return emptyMap()
    val result = linkedMapOf<String, List<String>>()
    for ((key, value) in target) {
        val id = key.substringBefore('/')
        if (id == key || id.startsWith("net")) continue
        val deps =
            (value as? kotlinx.serialization.json.JsonObject)
                ?.get("dependencies")
                ?.jsonObject
                ?.keys
                .orEmpty()
        if (id !in result) result[id] = deps.toList()
    }
    return result
}
