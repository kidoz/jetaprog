package su.kidoz.jetaprog.mcp.server.transport

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job

/** A bounded set of child jobs. Closing the gate cancels approvals before CIO drains the connections. */
internal class ActiveRequests(
    private val capacity: Int,
) {
    private val jobs = mutableSetOf<Job>()
    private var open = false

    @Synchronized
    fun open() {
        open = true
    }

    fun close() {
        val running =
            synchronized(this) {
                open = false
                jobs.toList()
            }
        running.forEach { it.cancel() }
    }

    suspend fun <T> run(block: suspend () -> T): T? =
        coroutineScope {
            val job = coroutineContext.job
            synchronized(this@ActiveRequests) {
                if (!open || jobs.size >= capacity) return@coroutineScope null
                jobs.add(job)
            }
            try {
                block()
            } finally {
                synchronized(this@ActiveRequests) { jobs.remove(job) }
            }
        }
}
