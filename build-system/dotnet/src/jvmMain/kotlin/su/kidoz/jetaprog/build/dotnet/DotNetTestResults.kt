package su.kidoz.jetaprog.build.dotnet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.dom.Element

private val discovered = Regex("""Discovered (\d+) tests? in assembly .*""")

internal fun platformTests(
    output: String,
    structured: Boolean,
): List<DotNetTest> {
    if (structured) {
        val start = Regex("""(?m)^\s*\{\s*"version"\s*:""").find(output)?.range?.first
        check(start != null) { "Missing test discovery JSON." }
        val root = Json.parseToJsonElement(output.substring(start, output.lastIndexOf('}') + 1)).jsonObject
        return root.getValue("testContainers").jsonArray.flatMap { container ->
            container.jsonObject.getValue("tests").jsonArray.map { item ->
                val data = item.jsonObject
                val type = data["typeName"]?.jsonPrimitive?.contentOrNull
                val method = data["methodName"]?.jsonPrimitive?.contentOrNull
                val namespace = data["namespace"]?.jsonPrimitive?.contentOrNull
                DotNetTest(
                    data.getValue("displayName").jsonPrimitive.content,
                    data.getValue("uid").jsonPrimitive.content,
                    platform = true,
                    qualifiedName =
                        if (type == null || method == null) {
                            null
                        } else {
                            listOfNotNull(namespace?.takeIf { it.isNotBlank() }, type, method).joinToString(".")
                        },
                )
            }
        }
    }
    // SDK 10 provides display names only. A TRX run supplies the IDs for subsequent runs.
    val lines = output.lines()
    val header = lines.indexOfFirst { discovered.matches(it) }
    check(header >= 0) { "Missing test discovery report." }
    val count = requireNotNull(discovered.matchEntire(lines[header])).groupValues[1].toInt()
    return lines.drop(header + 1).take(count).map { DotNetTest(it.trim(), null, platform = true) }
}

internal fun parseTestReport(
    text: String,
    platform: Boolean,
): List<DotNetTest> {
    val root = parseDotNetXml(text)
    require(root != null && root.tagName == "TestRun") { "Invalid TRX test report." }
    val names =
        root.elements("UnitTest").associate { definition ->
            val method = definition.elements("TestMethod").firstOrNull()
            val name =
                method?.let {
                    listOf(
                        it.getAttribute("className"),
                        it.getAttribute("name"),
                    ).filter(String::isNotBlank).joinToString(".")
                }
            definition.getAttribute("id") to name
        }
    return root
        .elements("UnitTestResult")
        .groupBy { result ->
            val id = result.getAttribute("testId")
            val name = names[id]?.takeIf(String::isNotBlank)
            if (platform) {
                DotNetTest(
                    result.getAttribute("testName"),
                    id.takeIf(String::isNotBlank),
                    platform = true,
                    qualifiedName = name,
                )
            } else {
                DotNetTest(name ?: result.getAttribute("testName"), name)
            }
        }.map { (test, results) -> test.copy(cases = results.map { it.result() }) }
}

private fun Element.result(): DotNetTestCase {
    val outcome =
        when (getAttribute("outcome")) {
            "Passed" -> TestOutcome.PASSED
            "NotExecuted", "Skipped", "Inconclusive" -> TestOutcome.SKIPPED
            else -> TestOutcome.FAILED
        }
    val details =
        listOf("Message", "StackTrace", "StdOut", "StdErr")
            .mapNotNull {
                elements(it)
                    .firstOrNull()
                    ?.textContent
                    ?.trim()
                    ?.takeIf(String::isNotBlank)
            }.joinToString("\n")
            .take(MAX_DETAILS)
    return DotNetTestCase(getAttribute("testName"), outcome, durationMillis(getAttribute("duration")), details)
}

private const val MAX_DETAILS = 8192
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L
private const val SECONDS_PER_DAY = 86400L

private fun durationMillis(duration: String): Long {
    val parts = duration.split(':')
    if (parts.size != 3) return 0
    val days = parts[0].substringBefore('.', "").toLongOrNull() ?: 0L
    val hours = parts[0].substringAfter('.').toLongOrNull() ?: 0L
    val minutes = parts[1].toLongOrNull() ?: 0L
    val seconds = parts[2].toDoubleOrNull() ?: 0.0
    return (
        (days * SECONDS_PER_DAY + hours * SECONDS_PER_HOUR + minutes * SECONDS_PER_MINUTE + seconds) *
            MILLIS_PER_SECOND
    ).toLong()
}
