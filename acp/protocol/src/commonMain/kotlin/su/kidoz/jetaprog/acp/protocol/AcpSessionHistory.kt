package su.kidoz.jetaprog.acp.protocol

import kotlinx.serialization.Serializable

/** Each present capability object enables the corresponding ACP v1 operation. */
@Serializable
public data class AgentSessionCapabilities(
    /** The agent lists stored sessions. */
    val list: SessionFeatureCapability? = null,
    /** The agent can remove sessions from its list. */
    val delete: SessionFeatureCapability? = null,
)

/** One checkout-scoped page request. */
@Serializable
public data class ListSessionsRequest(
    /** Absolute working directory. */
    val cwd: String,
    /** Opaque continuation token from the previous response. */
    val cursor: String? = null,
)

/** Session metadata only. Use session/load to replay the conversation. */
@Serializable
public data class SessionInfo(
    /** Opaque identifier owned by the agent. */
    val sessionId: String,
    /** Working directory reported by the agent. */
    val cwd: String,
    /** Agent-provided label, when available. */
    val title: String? = null,
    /** Last modification time in RFC 3339 format. */
    val updatedAt: String? = null,
)

/** A page may be empty even when another page is available. */
@Serializable
public data class ListSessionsResponse(
    /** Sessions in provider order. */
    val sessions: List<SessionInfo>,
    /** Opaque token for the next page, absent on the last page. */
    val nextCursor: String? = null,
)

/** Identifies the session to remove from the provider's listing. */
@Serializable
public data class DeleteSessionRequest(
    /** Agent-owned identifier from session/list. */
    val sessionId: String,
)
