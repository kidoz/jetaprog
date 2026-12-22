package su.kidoz.jetaprog.app.python

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

internal data class StructguruLogRecord(
    val timestamp: String,
    val level: String,
    val levelRank: Int,
    val message: String,
    val logger: String,
    val service: String,
    val stack: String?,
    val fields: Map<String, String>,
    val rawJson: JsonObject,
)

/**
 * Parses structguru's native JSON log lines (`logger`, `level`, `severity`,
 * `timestamp`, `message` plus context fields such as `request_id` and `service`).
 */
internal object StructguruLogParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val ansiRegex = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
    private val reservedKeys = setOf("logger", "level", "severity", "timestamp", "message", "service", "stack")

    fun hasStructuredLogs(lines: List<String>): Boolean = lines.any { parseLine(it) != null }

    fun parseLine(line: String): StructguruLogRecord? {
        val stripped = if ('\u001B' in line) ansiRegex.replace(line, "") else line
        val text = stripped.trim()
        if (!text.startsWith('{') || !text.endsWith('}')) return null
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val levelRaw = obj.stringOrNull("level")?.uppercase() ?: return null
        val message = obj.stringOrNull("message") ?: return null
        val severity = (obj["severity"] as? JsonPrimitive)?.intOrNull
        val levelLabel =
            when (levelRaw) {
                "TRACE" -> "TRACE"
                "WARN", "WARNING" -> "WARNING"
                "SUCCESS", "INFO" -> "INFO"
                "EXCEPTION", "ERROR" -> "ERROR"
                "FATAL", "CRITICAL" -> "CRITICAL"
                "DEBUG" -> "DEBUG"
                else -> canonicalFromSeverity(severity) ?: levelRaw
            }
        val rank =
            when (levelLabel) {
                "TRACE" -> 5
                "DEBUG" -> 10
                "INFO" -> 20
                "WARNING" -> 30
                "ERROR" -> 40
                "CRITICAL" -> 50
                else -> severityRank(severity)
            }
        val fields =
            obj.entries
                .filter { it.key !in reservedKeys }
                .sortedBy { it.key }
                .associate { it.key to renderValue(it.value) }
        return StructguruLogRecord(
            timestamp = obj.stringOrNull("timestamp").orEmpty(),
            level = levelLabel,
            levelRank = rank,
            message = message,
            logger = obj.stringOrNull("logger").orEmpty(),
            service = obj.stringOrNull("service").orEmpty(),
            stack = obj.stringOrNull("stack"),
            fields = fields,
            rawJson = obj,
        )
    }

    private fun canonicalFromSeverity(severity: Int?): String? =
        when (severity) {
            0, 1, 2 -> "CRITICAL"
            3 -> "ERROR"
            4 -> "WARNING"
            5, 6 -> "INFO"
            7 -> "DEBUG"
            else -> null
        }

    private fun severityRank(severity: Int?): Int = canonicalFromSeverity(severity)?.let { levelRankFor(it) } ?: 20

    private fun levelRankFor(label: String): Int =
        when (label) {
            "DEBUG" -> 10
            "INFO" -> 20
            "WARNING" -> 30
            "ERROR" -> 40
            "CRITICAL" -> 50
            else -> 20
        }

    private fun renderValue(element: JsonElement): String =
        when (element) {
            is JsonPrimitive -> element.content
            else -> element.toString()
        }

    private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.content
}
