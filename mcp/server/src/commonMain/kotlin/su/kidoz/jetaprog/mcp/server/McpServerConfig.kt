package su.kidoz.jetaprog.mcp.server

import kotlinx.serialization.Serializable

/**
 * Configuration for the embedded MCP server.
 */
@Serializable
public data class McpServerConfig(
    /**
     * Whether the MCP server is enabled.
     */
    val enabled: Boolean = true,
    /**
     * Transport configurations.
     */
    val transports: TransportsConfig = TransportsConfig(),
    /**
     * Security configuration.
     */
    val security: SecurityConfig = SecurityConfig(),
    /**
     * Server capabilities.
     */
    val capabilities: CapabilitiesConfig = CapabilitiesConfig(),
)

/**
 * Transport configurations.
 */
@Serializable
public data class TransportsConfig(
    /**
     * stdio transport configuration.
     */
    val stdio: StdioConfig = StdioConfig(),
    /**
     * Streamable HTTP binding, using the legacy SSE settings key.
     */
    val sse: SseConfig = SseConfig(),
    /**
     * WebSocket transport configuration.
     */
    val webSocket: WebSocketConfig = WebSocketConfig(),
)

/**
 * stdio transport configuration.
 */
@Serializable
public data class StdioConfig(
    val enabled: Boolean = false,
)

/**
 * Streamable HTTP binding, using the legacy SSE settings key.
 */
@Serializable
public data class SseConfig(
    val enabled: Boolean = true,
    val port: Int = 3000,
)

/**
 * WebSocket transport configuration.
 */
@Serializable
public data class WebSocketConfig(
    val enabled: Boolean = false,
    val port: Int = 3001,
)

/**
 * Security configuration.
 */
@Serializable
public data class SecurityConfig(
    /**
     * Whether authentication is enabled.
     */
    val authenticationEnabled: Boolean = false,
    /**
     * Bearer token required on every request when [authenticationEnabled] is set.
     *
     * Generated per open project and handed to clients through private user storage,
     * never persisted in settings.
     */
    val authToken: String? = null,
    /**
     * Rate limiting configuration. The HTTP transport enforces this window.
     * Browser requests are rejected separately: any `Origin` header is refused.
     */
    val rateLimiting: RateLimitingConfig = RateLimitingConfig(),
    /** Resource budgets for individual HTTP calls. */
    val limits: RequestLimits = RequestLimits(),
)

/** Bounds applied independently of the rolling rate limit. */
@Serializable
public data class RequestLimits(
    /** Maximum UTF-8 request size, including the JSON envelope. */
    val maxBodyBytes: Int = 2 * 1024 * 1024,
    /** Maximum number of simultaneous body readers and handlers together. */
    val maxConcurrent: Int = 8,
    /** Maximum time to receive a request body. */
    val readMillis: Long = 10_000,
    /** Cooperative execution deadline, including approval time. */
    val executionMillis: Long = 120_000,
) {
    init {
        require(maxBodyBytes in 1 until Int.MAX_VALUE && maxConcurrent > 0)
        require(readMillis > 0 && executionMillis > 0)
    }
}

/**
 * Rate limiting configuration.
 */
@Serializable
public data class RateLimitingConfig(
    val enabled: Boolean = true,
    val requestsPerMinute: Int = 60,
)

/**
 * Server capabilities configuration.
 */
@Serializable
public data class CapabilitiesConfig(
    val tools: Boolean = true,
    val resources: Boolean = true,
    val prompts: Boolean = true,
    val sampling: Boolean = false,
)
