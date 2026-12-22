package su.kidoz.jetaprog.build.dotnet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Line coverage for one source file. */
public data class DotNetFileCoverage(
    val path: String,
    val lineHits: Map<Int, Int>,
) {
    /** Covered line count. */
    public val coveredLines: Int get() = lineHits.values.count { it > 0 }

    /** Total instrumented line count. */
    public val totalLines: Int get() = lineHits.size

    /** Coverage ratio in 0.0..1.0, or 0 when no lines were instrumented. */
    public val lineRate: Double get() = if (totalLines == 0) 0.0 else coveredLines.toDouble() / totalLines
}

/** Aggregated coverage report for a test run. */
public data class DotNetCoverageReport(
    val files: List<DotNetFileCoverage>,
) {
    /** Total instrumented lines across all files. */
    public val totalLines: Int get() = files.sumOf { it.totalLines }

    /** Covered lines across all files. */
    public val coveredLines: Int get() = files.sumOf { it.coveredLines }

    /** Aggregate line coverage ratio in 0.0..1.0. */
    public val lineRate: Double get() = if (totalLines == 0) 0.0 else coveredLines.toDouble() / totalLines
}

/** Parse Cobertura XML (`coverage.cobertura.xml`) into per-file line hit maps. */
public fun parseCoberturaCoverage(xml: String): DotNetCoverageReport {
    val sourceRoot =
        SOURCE_REGEX
            .find(xml)
            ?.groupValues
            ?.get(1)
            ?.let { unescapeXml(it) }
            .orEmpty()
    val files = mutableListOf<DotNetFileCoverage>()
    for (classMatch in CLASS_BLOCK_REGEX.findAll(xml)) {
        val attrs = classMatch.groupValues[1]
        val body = classMatch.groupValues[2]
        val filename =
            Regex("""filename\s*=\s*"([^"]*)"""").find(attrs)?.groupValues?.get(1)
                ?: Regex("""filename\s*=\s*'([^']*)'""").find(attrs)?.groupValues?.get(1)
                ?: continue
        val lineHits = mutableMapOf<Int, Int>()
        for (lineMatch in LINE_TAG_REGEX.findAll(body)) {
            val attrText = lineMatch.groupValues[1]
            val number =
                Regex("""number\s*=\s*"(\d+)"""")
                    .find(attrText)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull() ?: continue
            val hits =
                Regex("""hits\s*=\s*"(\d+)"""")
                    .find(attrText)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull() ?: 0
            lineHits[number] = maxOf(lineHits[number] ?: 0, hits)
        }
        if (lineHits.isNotEmpty()) {
            val decodedName = unescapeXml(filename)
            val resolvedPath =
                if (sourceRoot.isNotBlank() && !decodedName.startsWith('/')) {
                    sourceRoot.trimEnd('/') + "/" + decodedName.trimStart('/')
                } else {
                    decodedName
                }
            files += DotNetFileCoverage(resolvedPath, lineHits)
        }
    }
    return DotNetCoverageReport(mergeByPath(files))
}

/** Parse coverlet JSON coverage format into per-file line hit maps. */
public fun parseCoverletJsonCoverage(jsonText: String): DotNetCoverageReport {
    val root =
        runCatching { Json.parseToJsonElement(jsonText).jsonObject }.getOrNull()
            ?: return DotNetCoverageReport(emptyList())
    val files = mutableListOf<DotNetFileCoverage>()
    for ((path, classesElement) in root) {
        val classes = classesElement as? kotlinx.serialization.json.JsonObject ?: continue
        val hits = mutableMapOf<Int, Int>()
        for ((_, methodsElement) in classes) {
            val methods = methodsElement as? kotlinx.serialization.json.JsonObject ?: continue
            for ((_, linesElement) in methods) {
                val obj = linesElement as? kotlinx.serialization.json.JsonObject ?: continue
                val lines = obj["Lines"] as? kotlinx.serialization.json.JsonObject ?: obj
                for ((lineNumber, count) in lines) {
                    val n = lineNumber.toIntOrNull() ?: continue
                    val h = count.jsonPrimitive.intOrNull ?: continue
                    hits[n] = maxOf(hits[n] ?: 0, h)
                }
            }
        }
        if (hits.isNotEmpty()) files += DotNetFileCoverage(path, hits)
    }
    return DotNetCoverageReport(mergeByPath(files))
}

private fun mergeByPath(files: List<DotNetFileCoverage>): List<DotNetFileCoverage> =
    files
        .groupBy { it.path }
        .map { (path, group) ->
            val hits = mutableMapOf<Int, Int>()
            group.forEach { f -> f.lineHits.forEach { (line, count) -> hits[line] = maxOf(hits[line] ?: 0, count) } }
            DotNetFileCoverage(path, hits)
        }.sortedBy { it.path }

private fun unescapeXml(text: String): String =
    text
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

private val CLASS_BLOCK_REGEX = Regex("""<class\b([^>]*)>([\s\S]*?)</class>""")
private val SOURCE_REGEX = Regex("""<source>([^<]+)</source>""")
private val LINE_TAG_REGEX = Regex("""<line\b([^>]*)/?>""")
