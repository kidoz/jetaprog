package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One MCP action waiting for Allow or Deny.
 *
 * @property title Short heading for the dialog.
 * @property message What the caller wants to do.
 */
public class McpApprovalRequest internal constructor(
    public val title: String,
    public val message: String,
    /** Positive action shown in the confirmation. */
    public val allowLabel: String,
    /** Negative action shown in the confirmation. */
    public val denyLabel: String,
    private val onDecision: (Boolean) -> Unit,
) {
    private val decided = AtomicBoolean(false)

    /** The user allowed the action. */
    public fun allow() {
        decide(true)
    }

    /** The user denied the action, or dismissed the dialog. */
    public fun deny() {
        decide(false)
    }

    private fun decide(allowed: Boolean) {
        if (decided.compareAndSet(false, true)) onDecision(allowed)
    }
}

/** Serializes decisions so another caller cannot replace an unanswered dialog. */
public class McpApprovalRequests {
    private val queue = Mutex()
    private val current = MutableStateFlow<McpApprovalRequest?>(null)

    /** The request currently awaiting an answer, or null. */
    public val requests: StateFlow<McpApprovalRequest?> = current.asStateFlow()

    /** Wait for an individual decision. Cancellation removes this request without approving another. */
    public suspend fun confirm(
        title: String,
        message: String,
        allowLabel: String = "Allow",
        denyLabel: String = "Deny",
    ): Boolean =
        queue.withLock {
            val result = CompletableDeferred<Boolean>()
            current.value = McpApprovalRequest(title, message, allowLabel, denyLabel) { result.complete(it) }
            try {
                result.await()
            } finally {
                current.value = null
                result.cancel()
            }
        }
}
