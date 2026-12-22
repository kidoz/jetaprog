package su.kidoz.jetaprog.mcp.server.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations

/**
 * A tool that can be invoked by AI agents.
 */
public data class Tool(
    /**
     * The tool name.
     */
    val name: String,
    /**
     * Description of what the tool does.
     */
    val description: String,
    /**
     * JSON Schema for the tool's input parameters.
     */
    val inputSchema: JsonObject,
    /** Optional result contract for structured clients. */
    val outputSchema: JsonObject? = null,
    /** Advisory behavior hints. Policy is checked independently. */
    val annotations: ToolAnnotations? = null,
    /** Optional missing field that a form-capable client can supply on retry. */
    val choice: ((JsonObject) -> ToolChoice?)? = null,
    /** Description hints keyed by the other tool that must be available to use each hint. */
    val followUps: Map<String, String> = emptyMap(),
    /**
     * The handler that executes the tool.
     */
    val handler: suspend (args: JsonObject) -> ToolResult,
)

/**
 * Result of a tool execution.
 */
public sealed interface ToolResult {
    /**
     * Successful tool execution.
     */
    public data class Success(
        val content: List<ToolContent>,
        /** Machine-readable result alongside legacy content. */
        val structuredContent: JsonObject? = null,
    ) : ToolResult

    /**
     * Failed tool execution.
     */
    public data class Error(
        val message: String,
    ) : ToolResult
}

/**
 * Content returned by a tool.
 */
public sealed interface ToolContent {
    /**
     * Text content.
     */
    public data class Text(
        val text: String,
    ) : ToolContent

    /**
     * Image content.
     */
    public data class Image(
        val data: ByteArray,
        val mimeType: String,
    ) : ToolContent {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Image) return false
            return data.contentEquals(other.data) && mimeType == other.mimeType
        }

        override fun hashCode(): Int {
            var result = data.contentHashCode()
            result = 31 * result + mimeType.hashCode()
            return result
        }
    }
}

/**
 * Registry for MCP tools.
 */
public class ToolsRegistry(
    private val allowed: (String) -> Boolean = { true },
) {
    /** Optional usage guidance based on the visible catalog at discovery time. */
    public var instructions: ((Set<String>) -> String?)? = null

    /** Optional task adapter for asynchronous operations. */
    public var tasks: ToolTasks? = null

    private val tools = mutableMapOf<String, Tool>()
    private var group: ReadOnlyGroup? = null

    /**
     * Optionally advertise selected read-only tools through one discovery and invocation tool.
     * Membership never grants access. Native calls still work for clients with cached catalogs.
     * Configure once before starting the server.
     */
    public fun groupReadOnly(
        name: String,
        members: Set<String>,
        enabled: () -> Boolean,
        recommend: () -> List<String>,
    ) {
        require(name !in tools && name !in members)
        group = ReadOnlyGroup(name, members.toSet(), enabled, recommend)
    }

    /**
     * Registers a tool.
     */
    public fun register(tool: Tool) {
        require(tool.name != group?.name) { "Tool name reserved for read-only discovery" }
        tools[tool.name] = tool
    }

    /**
     * Unregisters a tool.
     */
    public fun unregister(name: String) {
        tools.remove(name)
    }

    /** Release all registered callbacks, including entries currently hidden by policy. */
    public fun clear() {
        tools.clear()
        group = null
        instructions = null
        tasks = null
    }

    /**
     * Gets a tool by name.
     */
    public fun get(name: String): Tool? {
        if (name == group?.name) return list().find { it.name == name }
        return tools[name]?.takeIf { allowed(name) }?.withHints()
    }

    private fun Tool.withHints(): Tool {
        if (followUps.isEmpty()) return this
        val text =
            buildString {
                append(description)
                for ((target, hint) in followUps) {
                    if (target in tools && allowed(target)) append(" ").append(hint)
                }
            }
        return copy(description = text, followUps = emptyMap())
    }

    /**
     * Lists the tools advertised to clients under the current policy and discovery settings.
     */
    public fun list(): List<Tool> {
        val available = tools.values.filter { allowed(it.name) }.map { it.withHints() }
        val catalog = group ?: return available
        return if (catalog.enabled() && allowed(catalog.name)) catalog.project(this, available) else available
    }

    /**
     * Executes a tool.
     */
    public suspend fun execute(
        name: String,
        args: JsonObject,
    ): ToolResult {
        val tool = get(name) ?: return ToolResult.Error("Tool not found: $name")
        return try {
            tool.handler(args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult.Error(e.message ?: "Tool execution failed")
        }
    }
}
