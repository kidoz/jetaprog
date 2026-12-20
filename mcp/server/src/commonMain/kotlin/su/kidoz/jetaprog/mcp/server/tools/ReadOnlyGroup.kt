package su.kidoz.jetaprog.mcp.server.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.protocol.accepts
import su.kidoz.jetaprog.mcp.server.protocol.descriptor
import su.kidoz.jetaprog.mcp.server.protocol.issue
import su.kidoz.jetaprog.mcp.server.protocol.stringValue

/** A stable catalog for clients that cache tools. Only suggestions depend on live context. */
internal class ReadOnlyGroup(
    val name: String,
    private val members: Set<String>,
    val enabled: () -> Boolean,
    private val recommend: () -> List<String>,
) {
    private fun includes(tool: Tool): Boolean =
        tool.name in members && tool.annotations?.readOnlyHint == true && tool.annotations.destructiveHint != true

    fun project(
        registry: ToolsRegistry,
        available: List<Tool>,
    ): List<Tool> {
        val (grouped, direct) = available.partition(::includes)
        if (grouped.isEmpty()) return direct
        val names = grouped.map { it.name }
        return direct +
            Tool(
                name = name,
                description =
                    "Read-only queries. Omit both fields for suggestions, pass tool for its schema, " +
                        "or pass tool and arguments (even {}) to run it.",
                annotations = ToolAnnotations(readOnlyHint = true),
                inputSchema =
                    buildJsonObject {
                        put("type", "object")
                        put("additionalProperties", false)
                        putJsonObject("properties") {
                            putJsonObject("tool") {
                                put("type", "string")
                                putJsonArray("enum") { names.forEach { add(it) } }
                            }
                            putJsonObject("arguments") { put("type", "object") }
                        }
                    },
            ) { args ->
                if (args.isEmpty()) {
                    val current = names.filter { registry.get(it)?.let(::includes) == true }
                    val suggestions = recommend().distinct().filter { it in current }.take(3)
                    val ordered = suggestions + (current - suggestions.toSet())
                    return@Tool text(ordered.joinToString())
                }
                val target =
                    args
                        .stringValue("tool")
                        ?.takeIf { it in names }
                        ?.let(registry::get)
                        ?.takeIf(::includes) ?: return@Tool ToolResult.Error("Choose an available read-only tool.")
                if ("arguments" !in args) return@Tool text(target.descriptor().toString())
                val arguments = args["arguments"] as? JsonObject
                if (arguments == null) return@Tool ToolResult.Error("Expected an arguments object.")
                target.inputSchema.issue(arguments)?.let { return@Tool ToolResult.Error("${target.name} $it") }
                val result = registry.execute(target.name, arguments)
                if (result is ToolResult.Success && target.outputSchema?.accepts(result.structuredContent) == false) {
                    return@Tool ToolResult.Error("Invalid tool output")
                }
                result
            }
    }

    private fun text(value: String): ToolResult.Success = ToolResult.Success(listOf(ToolContent.Text(value)))
}
