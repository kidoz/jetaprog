package su.kidoz.jetaprog.plugins.infrastructure

import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Compose
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.events.Event
import org.snakeyaml.engine.v2.exceptions.Mark
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import org.snakeyaml.engine.v2.exceptions.YamlEngineException
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode
import org.snakeyaml.engine.v2.nodes.Tag
import org.snakeyaml.engine.v2.schema.CoreSchema
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import java.util.IdentityHashMap

internal data class Problem(
    val message: String,
    val range: TextRange,
    val info: Boolean = false,
)

internal data class Field(
    val range: TextRange,
    val tag: Tag,
    val value: String = "",
    val entries: Map<String, Field> = emptyMap(),
    val keys: Map<String, TextRange> = emptyMap(),
    val items: List<Field> = emptyList(),
) {
    operator fun get(key: String) = entries[key]

    fun string(key: String) = entries[key]?.value.orEmpty()
}

internal fun isTemplate(
    path: String,
    text: String,
): Boolean = "/templates/" in path.replace('\\', '/') && "{{" in text

/** Keep marks from the YAML composer. No object constructors or environment substitutions. */
internal class Manifest(
    private val text: String,
) {
    private val lines by lazy { text.lines() }
    private val unicodeColumns = mutableMapOf<Int, IntArray>()
    val problems = mutableListOf<Problem>()
    private val seen = IdentityHashMap<Node, Field?>()
    private var remaining = 100_000

    fun parse(): List<Field> {
        if (text.length > 1_000_000) return emptyList()
        return try {
            // Reject deep structures before the recursive composer sees them.
            var depth = 0
            for (event in Parse(settings).parseString(text)) {
                when (event.eventId) {
                    Event.ID.MappingStart, Event.ID.SequenceStart -> depth++
                    Event.ID.MappingEnd, Event.ID.SequenceEnd -> depth--
                    else -> Unit
                }
                if (depth > 100) return emptyList()
            }
            Compose(settings).composeAllFromString(text).map { field(it) }
        } catch (error: MarkedYamlEngineException) {
            val pos = position(error.problemMark.orElse(null))
            problems.add(Problem(error.problem ?: "Invalid YAML", TextRange(pos, pos)))
            emptyList()
        } catch (_: YamlEngineException) {
            problems.add(
                Problem("Invalid YAML or alias limit exceeded", TextRange(TextPosition.Zero, TextPosition.Zero)),
            )
            emptyList()
        }
    }

    private fun position(mark: Mark?): TextPosition {
        if (mark == null) return TextPosition.Zero
        val row = mark.line.coerceAtMost(lines.lastIndex)
        val line = lines[row]
        // Avoid rescanning long single-line JSON for every field's start and end.
        val columns =
            unicodeColumns.getOrPut(row) {
                if (line.none { it.isHighSurrogate() }) {
                    IntArray(0)
                } else {
                    var index = 0
                    IntArray(line.codePointCount(0, line.length) + 1) {
                        val column = index
                        if (index < line.length) index += Character.charCount(line.codePointAt(index))
                        column
                    }
                }
            }
        val column = if (columns.isEmpty()) mark.column else columns.getOrElse(mark.column) { line.length }
        return TextPosition(row, column.coerceAtMost(line.length))
    }

    private fun field(node: Node): Field {
        val start = position(node.startMark.orElse(null))
        val end = position(node.endMark.orElse(null))
        val range = TextRange(start, if (end.line == start.line && end >= start) end else start)
        if (--remaining < 0 || seen.containsKey(node)) {
            return seen[node] ?: Field(range, Tag.NULL)
        }
        seen[node] = null
        val result =
            when (node) {
                is MappingNode -> {
                    val keys = mutableMapOf<String, TextRange>()
                    val values = mutableMapOf<String, Field>()
                    for (pair in node.value) {
                        val key = pair.keyNode as? ScalarNode ?: continue
                        val keyRange = field(key).range
                        if (keys.put(key.value, keyRange) != null && problems.size < 100) {
                            problems.add(Problem("Duplicate mapping key", keyRange))
                        }
                        values[key.value] = field(pair.valueNode)
                    }
                    Field(range, Tag.MAP, entries = values, keys = keys)
                }

                is SequenceNode -> {
                    Field(range, Tag.SEQ, items = node.value.map(::field))
                }

                is ScalarNode -> {
                    Field(range, node.tag, node.value)
                }

                else -> {
                    Field(range, Tag.NULL)
                }
            }
        seen[node] = result
        return result
    }

    private companion object {
        val settings =
            LoadSettings
                .builder()
                .setSchema(CoreSchema())
                .setMaxAliasesForCollections(32)
                .setUseMarks(true)
                .setCodePointLimit(1_000_000)
                .build()
    }
}
