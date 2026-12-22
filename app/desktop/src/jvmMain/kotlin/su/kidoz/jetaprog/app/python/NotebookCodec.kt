package su.kidoz.jetaprog.app.python

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.UUID

internal enum class NotebookCellType(
    val wire: String,
) {
    Code("code"),
    Markdown("markdown"),
    Raw("raw"),
    ;

    companion object {
        fun fromWire(value: String): NotebookCellType = entries.firstOrNull { it.wire == value } ?: Raw
    }
}

internal enum class NotebookOutputKind { Stdout, Stderr, Result, Error, Png, Html }

internal data class NotebookOutput(
    val kind: NotebookOutputKind,
    val text: String = "",
    val pngBase64: String? = null,
)

internal data class NotebookCell(
    val id: String,
    val type: NotebookCellType,
    val source: String,
    val executionCount: Int? = null,
    val outputs: List<NotebookOutput> = emptyList(),
)

internal data class NotebookDocument(
    val cells: List<NotebookCell>,
    val metadata: JsonObject,
)

/** Reads and writes nbformat 4 JSON files while preserving notebook metadata. */
internal object NotebookCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(text: String): NotebookDocument {
        val root = json.parseToJsonElement(text) as JsonObject
        val metadata = root["metadata"] as? JsonObject ?: defaultMetadata()
        val cells =
            (root["cells"] as? JsonArray).orEmpty().map { el ->
                val obj = el as JsonObject
                val id = (obj["id"] as? JsonPrimitive)?.content ?: UUID.randomUUID().toString()
                val type = NotebookCellType.fromWire((obj["cell_type"] as? JsonPrimitive)?.content.orEmpty())
                val source = joinLines(obj["source"])
                val execCount = (obj["execution_count"] as? JsonPrimitive)?.intOrNull
                val outputs =
                    if (type ==
                        NotebookCellType.Code
                    ) {
                        parseOutputs(obj["outputs"] as? JsonArray)
                    } else {
                        emptyList()
                    }
                NotebookCell(id, type, source, execCount, outputs)
            }
        return NotebookDocument(cells, metadata)
    }

    fun encode(
        cells: List<NotebookCell>,
        metadata: JsonObject = defaultMetadata(),
    ): String {
        val root =
            buildJsonObject {
                put("cells", buildJsonArray { cells.forEach { add(encodeCell(it)) } })
                put("metadata", metadata)
                put("nbformat", 4)
                put("nbformat_minor", 5)
            }
        return json.encodeToString(JsonElement.serializer(), root) + "\n"
    }

    fun defaultMetadata(): JsonObject =
        buildJsonObject {
            put(
                "kernelspec",
                buildJsonObject {
                    put("display_name", "Python 3")
                    put("language", "python")
                    put("name", "python3")
                },
            )
            put("language_info", buildJsonObject { put("name", "python") })
        }

    private fun encodeCell(cell: NotebookCell): JsonObject =
        buildJsonObject {
            put("id", cell.id)
            put("cell_type", cell.type.wire)
            put("metadata", buildJsonObject { })
            put("source", cell.source)
            if (cell.type == NotebookCellType.Code) {
                put("execution_count", cell.executionCount?.let { JsonPrimitive(it) } ?: JsonNull)
                put("outputs", buildJsonArray { cell.outputs.forEach { add(encodeOutput(it, cell.executionCount)) } })
            }
        }

    private fun encodeOutput(
        output: NotebookOutput,
        execCount: Int?,
    ): JsonObject =
        when (output.kind) {
            NotebookOutputKind.Stdout, NotebookOutputKind.Stderr -> {
                buildJsonObject {
                    put("output_type", "stream")
                    put("name", if (output.kind == NotebookOutputKind.Stdout) "stdout" else "stderr")
                    put("text", output.text)
                }
            }

            NotebookOutputKind.Png, NotebookOutputKind.Html, NotebookOutputKind.Result -> {
                buildJsonObject {
                    put(
                        "output_type",
                        if (output.kind ==
                            NotebookOutputKind.Result
                        ) {
                            "execute_result"
                        } else {
                            "display_data"
                        },
                    )
                    if (output.kind == NotebookOutputKind.Result) {
                        put("execution_count", execCount?.let { JsonPrimitive(it) } ?: JsonNull)
                    }
                    put("metadata", buildJsonObject { })
                    put(
                        "data",
                        buildJsonObject {
                            when (output.kind) {
                                NotebookOutputKind.Png -> {
                                    put(
                                        "image/png",
                                        (output.pngBase64 ?: output.text).chunked(76).joinToString("\n"),
                                    )
                                }

                                NotebookOutputKind.Html -> {
                                    put("text/html", output.text)
                                }

                                else -> {
                                    put("text/plain", output.text)
                                }
                            }
                        },
                    )
                }
            }

            NotebookOutputKind.Error -> {
                val summary =
                    output.text
                        .lineSequence()
                        .lastOrNull { it.isNotBlank() }
                        .orEmpty()
                buildJsonObject {
                    put("output_type", "error")
                    put("ename", "Error")
                    put("evalue", summary.take(200))
                    put("traceback", buildJsonArray { output.text.lines().forEach { add(JsonPrimitive(it)) } })
                }
            }
        }

    private fun parseOutputs(array: JsonArray?): List<NotebookOutput> {
        if (array == null) return emptyList()
        return array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            when ((obj["output_type"] as? JsonPrimitive)?.content) {
                "stream" -> {
                    val name = (obj["name"] as? JsonPrimitive)?.content
                    NotebookOutput(
                        kind = if (name == "stderr") NotebookOutputKind.Stderr else NotebookOutputKind.Stdout,
                        text = joinLines(obj["text"]),
                    )
                }

                "execute_result" -> {
                    extractRich(obj["data"] as? JsonObject, NotebookOutputKind.Result)
                }

                "display_data" -> {
                    extractRich(obj["data"] as? JsonObject, NotebookOutputKind.Result)
                }

                "error" -> {
                    val tb =
                        joinLines(obj["traceback"]).ifBlank {
                            "${(obj["ename"] as? JsonPrimitive)?.content.orEmpty()}: ${(obj["evalue"] as? JsonPrimitive)?.content.orEmpty()}"
                        }
                    NotebookOutput(NotebookOutputKind.Error, text = tb)
                }

                else -> {
                    null
                }
            }
        }
    }

    private fun extractRich(
        data: JsonObject?,
        defaultKind: NotebookOutputKind,
    ): NotebookOutput? {
        if (data == null) return null
        val png =
            (data["image/png"] as? JsonPrimitive)?.content ?: (data["image/png"] as? JsonArray)?.let { joinLines(it) }
        if (png != null) {
            return NotebookOutput(NotebookOutputKind.Png, pngBase64 = png.replace(Regex("\\s+"), ""))
        }
        val html =
            (data["text/html"] as? JsonPrimitive)?.content ?: (data["text/html"] as? JsonArray)?.let { joinLines(it) }
        if (html != null) return NotebookOutput(NotebookOutputKind.Html, text = html)
        return NotebookOutput(defaultKind, text = joinLines(data["text/plain"]))
    }

    private fun joinLines(el: JsonElement?): String =
        when (el) {
            is JsonPrimitive -> el.content
            is JsonArray -> el.joinToString("") { (it as? JsonPrimitive)?.content.orEmpty() }
            else -> ""
        }
}
