package su.kidoz.jetaprog.app.mcp

import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy

/**
 * A sensitive MCP tool action, mapped onto the agent permission kinds.
 */
public enum class McpSensitiveAction {
    /** Writing a project file or changing a breakpoint. Uses the Edit policy. */
    EDIT,

    /** Edit requiring explicit review, including replacement without a base hash. */
    REVIEW,

    /** Running Gradle or controlling a debug session. Uses the Run policy. */
    RUN,

    /** Run action requiring individual review even under automatic or full access. */
    REVIEW_RUN,
}

/**
 * Applies the project's agent permission policy to an MCP tool call.
 *
 * Ask suspends in [ask] until the user allows or denies the action. Auto allows it.
 * Never denies it. A missing policy asks. A replacement without a base hash always requires review.
 *
 * @param permissions The current per-kind policies for the open project.
 * @param ask Shows the approval and returns the user's decision.
 * @param fullAccess Bypasses the regular policy for actions without a mandatory review.
 */
public class McpActionAuthorizer(
    private val permissions: suspend () -> Map<PermissionKind, PermissionPolicy>,
    private val ask: suspend (String) -> Boolean,
    private val fullAccess: () -> Boolean = { false },
) {
    /**
     * Whether [action] may proceed. [description] is the text shown when the policy asks.
     */
    public suspend fun allow(
        action: McpSensitiveAction,
        description: String,
    ): Boolean {
        val review = action == McpSensitiveAction.REVIEW || action == McpSensitiveAction.REVIEW_RUN
        if (!review && fullAccess()) return true
        val kind =
            when (action) {
                McpSensitiveAction.EDIT, McpSensitiveAction.REVIEW -> PermissionKind.EDIT
                McpSensitiveAction.RUN, McpSensitiveAction.REVIEW_RUN -> PermissionKind.RUN
            }
        val policy = permissions()[kind] ?: PermissionPolicy.ASK
        if (policy == PermissionPolicy.NEVER) return false
        if (!review && policy == PermissionPolicy.AUTO) return true
        return ask(description) && permissions()[kind] != PermissionPolicy.NEVER
    }
}
