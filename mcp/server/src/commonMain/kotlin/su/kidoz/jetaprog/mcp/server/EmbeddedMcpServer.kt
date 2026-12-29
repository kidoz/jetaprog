package su.kidoz.jetaprog.mcp.server

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.mcp.server.prompts.PromptsRegistry
import su.kidoz.jetaprog.mcp.server.protocol.McpDispatcher
import su.kidoz.jetaprog.mcp.server.protocol.ServerInfo
import su.kidoz.jetaprog.mcp.server.resources.ResourcesManager
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry
import su.kidoz.jetaprog.mcp.server.transport.McpTransport
import su.kidoz.jetaprog.mcp.server.transport.createMcpTransport
import kotlin.concurrent.Volatile

/**
 * Embedded MCP (Model Context Protocol) server for AI agent integration.
 *
 * Exposes IDE functionality to external AI agents (e.g. a terminal `claude` or
 * `codex`) over an HTTP transport. Register tools via [tools] before [start].
 */
public class EmbeddedMcpServer(
    private val config: McpServerConfig,
    private val serverVersion: String = "1.0.0",
    allowTool: (String) -> Boolean = { true },
    allowResource: (String) -> Boolean = { true },
    allowPrompt: (String) -> Boolean = { true },
) {
    private val toolsRegistry = ToolsRegistry { config.capabilities.tools && allowTool(it) }
    private val resourcesManager = ResourcesManager { config.capabilities.resources && allowResource(it) }
    private val promptsRegistry = PromptsRegistry { config.capabilities.prompts && allowPrompt(it) }

    /** Live, sanitized request history for this server only. */
    public val diagnostics: McpDiagnostics = McpDiagnostics { toolsRegistry.get(it) != null }

    private val lifecycle = Mutex()

    @Volatile private var transport: McpTransport? = null

    /**
     * Whether the server is running.
     */
    public val running: Boolean get() = transport != null

    /**
     * The endpoint clients connect to (e.g. `http://127.0.0.1:3000/mcp`), or null when not running.
     */
    public val endpoint: String? get() = transport?.endpointDescription

    /**
     * The bearer token clients must present, or null when authentication is disabled.
     */
    public val authToken: String? get() = config.security.authToken.takeIf { config.security.authenticationEnabled }

    /**
     * The tools registry.
     */
    public val tools: ToolsRegistry get() = toolsRegistry

    /**
     * The resources manager.
     */
    public val resources: ResourcesManager get() = resourcesManager

    /**
     * The prompts registry.
     */
    public val prompts: PromptsRegistry get() = promptsRegistry

    /**
     * Starts the MCP server.
     */
    public suspend fun start(useAvailablePort: Boolean = false) {
        lifecycle.withLock { bind(useAvailablePort) }
    }

    private suspend fun bind(useAvailablePort: Boolean) {
        if (running) return
        if (!config.enabled) return

        val dispatcher =
            McpDispatcher(
                serverInfo = ServerInfo(name = "jetaprog-ide", version = serverVersion, title = "JetaProg IDE"),
                tools = toolsRegistry,
                resources = resourcesManager,
                prompts = promptsRegistry,
                capabilities = config.capabilities,
                streaming = true,
            )
        // Publish the endpoint only after this instance owns the listening socket.
        val binding =
            if (useAvailablePort) {
                config.copy(transports = config.transports.copy(sse = config.transports.sse.copy(port = 0)))
            } else {
                config
            }
        val candidate = createMcpTransport(binding, diagnostics, dispatcher) ?: return
        candidate.start { request -> dispatcher.handle(request) }
        transport = candidate
    }

    /**
     * Stops the MCP server.
     */
    public suspend fun stop() {
        lifecycle.withLock {
            val active = transport ?: return
            active.stop()
            transport = null
            diagnostics.clear()
        }
    }
}
