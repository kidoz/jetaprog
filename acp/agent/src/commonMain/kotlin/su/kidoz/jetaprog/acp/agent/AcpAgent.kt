package su.kidoz.jetaprog.acp.agent

import su.kidoz.jetaprog.acp.protocol.AcpError
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AuthenticateRequest
import su.kidoz.jetaprog.acp.protocol.CancelNotification
import su.kidoz.jetaprog.acp.protocol.DeleteSessionRequest
import su.kidoz.jetaprog.acp.protocol.InitializeRequest
import su.kidoz.jetaprog.acp.protocol.InitializeResponse
import su.kidoz.jetaprog.acp.protocol.ListSessionsRequest
import su.kidoz.jetaprog.acp.protocol.ListSessionsResponse
import su.kidoz.jetaprog.acp.protocol.LoadSessionRequest
import su.kidoz.jetaprog.acp.protocol.LoadSessionResponse
import su.kidoz.jetaprog.acp.protocol.NewSessionRequest
import su.kidoz.jetaprog.acp.protocol.NewSessionResponse
import su.kidoz.jetaprog.acp.protocol.PromptRequest
import su.kidoz.jetaprog.acp.protocol.PromptResponse
import su.kidoz.jetaprog.acp.protocol.SetSessionBooleanConfigRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigResponse
import su.kidoz.jetaprog.acp.protocol.SetSessionModeRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionModelRequest

/**
 * The Agent side of the Agent Client Protocol.
 *
 * Implement this to expose JetaProg (or any logic) as an agent that an external
 * editor can drive. Each method maps to an inbound client request; long-running
 * turns stream progress through the [AcpAgentSession] passed to [prompt].
 */
public interface AcpAgent {
    /**
     * Negotiates protocol version and capabilities.
     */
    public suspend fun initialize(request: InitializeRequest): InitializeResponse

    /**
     * Authenticates the client. The default treats authentication as a no-op.
     */
    public suspend fun authenticate(request: AuthenticateRequest) {
        // No authentication required by default.
    }

    /**
     * Creates a new session.
     */
    public suspend fun newSession(request: NewSessionRequest): NewSessionResponse

    /** Publishes initial session updates, such as commands, before the new session response. */
    public suspend fun sessionCreated(session: AcpAgentSession) {
        // Most agents have no initial updates.
    }

    /**
     * Loads a previously created session. The default rejects the request.
     */
    public suspend fun loadSession(request: LoadSessionRequest): LoadSessionResponse =
        throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "session/load is not supported")

    /** Replays history through [session] before returning the restored settings. */
    public suspend fun loadSession(
        request: LoadSessionRequest,
        session: AcpAgentSession,
    ): LoadSessionResponse = loadSession(request)

    /** Returns the next page of provider history for the requested workspace. */
    public suspend fun listSessions(request: ListSessionsRequest): ListSessionsResponse =
        throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "session/list is not supported")

    /** Removes the named session from the provider listing. */
    public suspend fun deleteSession(request: DeleteSessionRequest): Unit =
        throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "session/delete is not supported")

    /**
     * Runs a prompt turn, streaming updates through [session], and returns the
     * stop reason once the turn ends.
     */
    public suspend fun prompt(
        request: PromptRequest,
        session: AcpAgentSession,
    ): PromptResponse

    /**
     * Switches the active mode of a session. The default does nothing.
     */
    public suspend fun setMode(request: SetSessionModeRequest) {
        // Modes are optional.
    }

    /**
     * Selects the model for a session. The default does nothing.
     *
     * `session/set_model` is unstable in ACP 1, so implementations may reject it.
     */
    public suspend fun setModel(request: SetSessionModelRequest) {
        // Models are optional.
    }

    /**
     * Changes a select setting and returns the complete authoritative configuration.
     *
     * Implementations validate the session, setting identifier, and advertised value
     * before applying the change. Throw [AcpRequestException] to reject it. The
     * default rejects settings changes with [AcpError.METHOD_NOT_FOUND].
     */
    public suspend fun setConfigOption(request: SetSessionConfigRequest): SetSessionConfigResponse =
        throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "Select session configuration is not supported")

    /**
     * Changes a boolean setting and returns the complete authoritative configuration.
     *
     * [AcpAgentServer] only dispatches this overload after the client advertises
     * boolean configuration support. Implementations validate the session and
     * setting identifier before applying the change, or throw [AcpRequestException].
     * The default rejects the request with [AcpError.METHOD_NOT_FOUND].
     */
    public suspend fun setConfigOption(request: SetSessionBooleanConfigRequest): SetSessionConfigResponse =
        throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "Boolean session configuration is not supported")

    /**
     * Handles a cancellation request for an in-flight turn. The default does nothing.
     */
    public suspend fun cancel(notification: CancelNotification) {
        // Cancellation is cooperative and optional.
    }
}
