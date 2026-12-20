package su.kidoz.jetaprog.acp.protocol

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable

/**
 * Identifies an implementation (client or agent) by name and version.
 */
@Serializable
public data class Implementation(
    /** The implementation name. */
    val name: String,
    /** The implementation version, if known. */
    val version: String? = null,
)

/**
 * Parameters of the `initialize` request sent by the client.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class InitializeRequest(
    /**
     * The protocol version the client wishes to use. Always serialized — the
     * agent rejects `initialize` when it is absent, even at its default value.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val protocolVersion: Int = AcpMethod.PROTOCOL_VERSION,
    /** Capabilities the client provides to the agent. */
    val clientCapabilities: ClientCapabilities = ClientCapabilities(),
    /** Optional information about the client implementation. */
    val clientInfo: Implementation? = null,
)

/**
 * Result of the `initialize` request returned by the agent.
 */
@Serializable
public data class InitializeResponse(
    /** The protocol version the agent will use. */
    @Required
    val protocolVersion: Int = AcpMethod.PROTOCOL_VERSION,
    /** Capabilities the agent supports. */
    val agentCapabilities: AgentCapabilities = AgentCapabilities(),
    /** Authentication methods the agent accepts, if any. */
    val authMethods: List<AuthMethod> = emptyList(),
    /** Optional information about the agent implementation. */
    val agentInfo: Implementation? = null,
)

/**
 * Capabilities the client advertises to the agent.
 */
@Serializable
public data class ClientCapabilities(
    /** File-system operations the client can perform on the agent's behalf. */
    val fs: FileSystemCapability = FileSystemCapability(),
    /** Whether the client can host terminals for the agent. */
    val terminal: Boolean = false,
    /** Optional session features; omitted by clients that do not implement them. */
    val session: ClientSessionCapabilities? = null,
    /** Optional structured-input modes. */
    val elicitation: ElicitationCapabilities? = null,
)

/**
 * File-system capabilities provided by the client.
 */
@Serializable
public data class FileSystemCapability(
    /** Whether `fs/read_text_file` is supported. */
    val readTextFile: Boolean = false,
    /** Whether `fs/write_text_file` is supported. */
    val writeTextFile: Boolean = false,
)

/**
 * Capabilities the agent advertises to the client.
 */
@Serializable
public data class AgentCapabilities(
    /** Whether the agent supports loading previously created sessions. */
    val loadSession: Boolean = false,
    /** Optional MCP transports accepted by the agent. */
    val mcpCapabilities: McpCapabilities = McpCapabilities(),
    /** Prompt content types the agent accepts. */
    val promptCapabilities: PromptCapabilities = PromptCapabilities(),
    /** Optional history operations supported by this connection. */
    val sessionCapabilities: AgentSessionCapabilities? = null,
)

/**
 * Content types the agent accepts in `session/prompt` requests.
 */
@Serializable
public data class PromptCapabilities(
    /** Whether [ContentBlock.Image] is supported in prompts. */
    val image: Boolean = false,
    /** Whether [ContentBlock.Audio] is supported in prompts. */
    val audio: Boolean = false,
    /** Whether [ContentBlock.Resource] embedded context is supported in prompts. */
    val embeddedContext: Boolean = false,
)

/**
 * An authentication method the agent supports.
 */
@Serializable
public data class AuthMethod(
    /** Stable identifier passed to `authenticate`. */
    val id: String,
    /** Human-readable name. */
    val name: String,
    /** Optional description of the method. */
    val description: String? = null,
)

/**
 * Parameters of the `authenticate` request.
 */
@Serializable
public data class AuthenticateRequest(
    /** The identifier of the chosen [AuthMethod]. */
    val methodId: String,
)

/** Optional MCP transports advertised during ACP initialization. */
@Serializable
public data class McpCapabilities(
    /** Whether streamable HTTP server configurations are accepted. */
    val http: Boolean = false,
    /** Whether legacy SSE server configurations are accepted. */
    val sse: Boolean = false,
)

/** Optional session features supported by a client. */
@Serializable
public data class ClientSessionCapabilities(
    /** Supported configuration extensions. */
    val configOptions: SessionConfigCapabilities? = null,
    /** Presence opts into live notices. */
    val notices: SessionFeatureCapability? = null,
    /** Presence opts into compaction updates and summary chunks. */
    val compaction: SessionFeatureCapability? = null,
)

/** Configuration controls beyond the baseline select type. */
@Serializable
public data class SessionConfigCapabilities(
    /** Presence advertises support for boolean settings; absence does not. */
    val boolean: SessionConfigBooleanCapability? = null,
)

/** Empty capability object required by ACP to opt into boolean settings. */
@Serializable
public data object SessionConfigBooleanCapability

/** Empty opt-in object for supported session features. */
@Serializable
public data object SessionFeatureCapability
