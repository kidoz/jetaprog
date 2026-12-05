package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.platform.attention.SystemAttention

/** The pause between two requests, however much news arrives. */
private const val ATTENTION_INTERVAL_MILLIS = 5_000L

/**
 * Passes the news of the agent sessions on to the system, but only while the user is in another
 * program: inside JetaProg, the toasts and the badge already tell the story. News that arrives
 * while a request is still showing is not asked for again, so that the dock icon does not start
 * bouncing twice for sessions that finish together.
 *
 * Calls arrive on one thread, the one that collects the news.
 *
 * @param system Where the request goes.
 * @param intervalMillis How long a request covers.
 * @param now The clock, in milliseconds since the epoch.
 */
internal class AttentionSignal(
    private val system: SystemAttention,
    private val intervalMillis: Long = ATTENTION_INTERVAL_MILLIS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var requestedAt: Long? = null

    /** A session came to wait for the user, or finished with files to review. */
    fun news() {
        val time = now()
        if (system.isAppActive()) return
        val last = requestedAt
        if (last != null && time - last < intervalMillis) return
        requestedAt = time
        system.requestAttention()
    }
}
