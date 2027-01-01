package su.kidoz.jetaprog.plugins.support

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.Disposable
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/** Passive server state. IDs expire on restart or when the owning plugin releases its registration. */
public data class LanguageServerHealth(
    val name: String,
    val languages: List<String>,
    val state: String,
    val timeouts: Int,
    val serverId: String?,
    val failure: String?,
    val automaticRestarts: Int = 0,
    val advice: String? = null,
)

/** Keep the plugin's original disposable authoritative across process replacements. */
internal class ServerRegistrations(
    private val manager: LanguageServerManager,
) {
    private class Entry(
        val config: LspServerConfig,
        val attach: suspend () -> Disposable,
    ) {
        val lock = Mutex()

        @Volatile
        var id: String? = null

        @Volatile
        var failure: String? = null

        @Volatile
        var automaticRestarts = 0
        var lastAttempt: TimeSource.Monotonic.ValueTimeMark? = null

        @Volatile
        var advice: String? = null

        private var registration: Disposable? = null
        private var closed = false

        @Synchronized
        fun install(next: Disposable): Boolean {
            if (closed) {
                next.dispose()
                return false
            }
            registration = next
            failure = null
            advice = null
            id = UUID.randomUUID().toString()
            return true
        }

        @Synchronized
        fun detach(close: Boolean) {
            if (close) closed = true
            id = null
            registration?.dispose()
            registration = null
        }
    }

    private val entries = ConcurrentHashMap<String, Entry>()

    suspend fun register(
        config: LspServerConfig,
        attach: suspend () -> Disposable,
    ): Disposable {
        val entry = Entry(config, attach)
        entries.compute(config.name) { _, old ->
            check(old == null || (old.failure != null && old.id == null)) { "Server is already registered." }
            entry
        }
        try {
            entry.lock.withLock { start(entry) }
        } catch (cancelled: CancellationException) {
            entries.remove(config.name, entry)
            throw cancelled
        }
        return Disposable {
            entry.detach(true)
            entries.remove(config.name, entry)
        }
    }

    private suspend fun start(entry: Entry) {
        try {
            if (!entry.install(entry.attach())) {
                withContext(NonCancellable) { manager.stopServer(entry.config.name) }
                error("Server registration was released.")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            entry.advice =
                when {
                    error.message?.contains("error=2,") == true -> "Check the executable and working directory."
                    error.message?.contains("error=13,") == true -> "Check server execute permissions."
                    else -> "Check the server runtime, workspace configuration and initialization logs."
                }
            entry.failure = error.javaClass.simpleName
            throw error
        }
    }

    fun health(
        servers: Map<String, LspLanguageServer>,
        accepts: (LspServerConfig) -> Boolean,
    ): List<LanguageServerHealth> =
        entries.values.filter { accepts(it.config) }.sortedBy { it.config.name }.map { entry ->
            val config = entry.config
            val server = servers[config.name]
            val id = entry.id
            val failure = entry.failure
            val state =
                when {
                    failure != null -> "initialization_failed"
                    id == null -> "starting"
                    server?.isRunning != true -> "disconnected"
                    else -> "running"
                }
            LanguageServerHealth(
                config.name,
                config.languageIds,
                state,
                server?.timeouts ?: 0,
                id,
                failure,
                entry.automaticRestarts,
                entry.advice
                    ?: if (state == "disconnected") "Check server logs and request a reviewed restart." else null,
            )
        }

    suspend fun recover(
        server: LspLanguageServer,
        allowed: () -> Boolean,
    ) {
        val name = server.config.name
        val id = entries[name]?.id ?: return
        if (manager.getServer(name) !== server || server.isRunning || !allowed()) return
        restart(id, allowed, automatic = true)
    }

    suspend fun restart(
        id: String,
        allowed: () -> Boolean,
        automatic: Boolean = false,
    ): String {
        val entry = entries.values.singleOrNull { it.id == id } ?: error("Expired server ID.")
        return entry.lock.withLock {
            val name = entry.config.name
            check(entries[name] === entry && entry.id == id && allowed()) { "Server or permissions changed." }
            if (automatic) {
                if (entry.lastAttempt?.elapsedNow()?.let { it < 1.minutes } == true) return@withLock id
                entry.lastAttempt = TimeSource.Monotonic.markNow()
                entry.automaticRestarts++
            }
            entry.detach(false)
            entry.failure = null
            try {
                manager.stopServer(name)
                check(entries[name] === entry && allowed()) { "Server or permissions changed." }
                start(entry)
                checkNotNull(entry.id)
            } finally {
                if (entries[name] === entry && entry.id == null) {
                    entry.failure = entry.failure ?: "Interrupted"
                    entry.id = UUID.randomUUID().toString()
                }
            }
        }
    }

    fun release(name: String) {
        entries.remove(name)?.detach(true)
    }

    fun clear() {
        entries.keys.toList().forEach(::release)
    }
}
