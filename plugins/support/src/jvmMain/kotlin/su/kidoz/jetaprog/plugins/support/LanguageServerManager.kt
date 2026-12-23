package su.kidoz.jetaprog.plugins.support

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.lsp.client.LspClient
import su.kidoz.jetaprog.lsp.client.LspClientConfig
import su.kidoz.jetaprog.lsp.client.transport.StdioTransport
import su.kidoz.jetaprog.lsp.client.transport.TransportConfig
import java.util.concurrent.ConcurrentHashMap

private val logger = KotlinLogging.logger {}

/**
 * JVM implementation of LanguageServerManager.
 */
public actual class LanguageServerManager {
    private val mutex = Mutex()
    private val pending = mutableMapOf<String, Deferred<LspLanguageServer>>()
    private val servers = ConcurrentHashMap<String, LspLanguageServerEntry>()

    /** Initialized server processes still alive in this session, keyed by server name. */
    public fun runningProcesses(): Map<String, Long> =
        servers.entries
            .mapNotNull { (name, entry) ->
                entry.transport.processId?.let { name to it }
            }.toMap()

    private data class LspLanguageServerEntry(
        val server: LspLanguageServer,
        val client: LspClient,
        val transport: StdioTransport,
    )

    /**
     * Start an LSP server with the given configuration.
     */
    public actual suspend fun startServer(
        config: LspServerConfig,
        clientConfig: LspClientConfig,
    ): LspLanguageServer =
        supervisorScope {
            val name = config.name
            val start =
                mutex.withLock {
                    servers[name]?.let { return@supervisorScope it.server }
                    pending.getOrPut(name) {
                        async(start = CoroutineStart.LAZY) { initialize(config, clientConfig) }
                    }
                }
            try {
                start.await()
            } finally {
                if (start.isCompleted) {
                    withContext(NonCancellable) { mutex.withLock { pending.remove(name, start) } }
                }
            }
        }

    private suspend fun initialize(
        config: LspServerConfig,
        clientConfig: LspClientConfig,
    ): LspLanguageServer {
        logger.info { "Starting LSP server: ${config.name}" }
        logger.debug { "Command: ${config.command.joinToString(" ")}" }

        // Create transport
        val transportConfig =
            TransportConfig.Stdio(
                command = config.command,
                workingDirectory = config.workingDirectory,
                environment = config.environment,
            )
        val transport = StdioTransport(transportConfig)

        val localConfig =
            clientConfig.copy(
                processId = ProcessHandle.current().pid().toInt(),
                requiresShutdownParams = config.requiresShutdownParams,
            )
        val client = LspClient(transport, localConfig)
        try {
            transport.start()
            client.start()
            val server = LspLanguageServer(config, client)
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                servers[config.name] = LspLanguageServerEntry(server, client, transport)
                pending.remove(config.name)
            }
            return server
        } catch (failure: Exception) {
            withContext(NonCancellable) { client.stop() }
            throw failure
        }
    }

    /** Cancel a pending handshake or shut down an initialized server. */
    public actual suspend fun stopServer(name: String) {
        val (start, entry) =
            mutex.withLock {
                pending.remove(name)?.also { it.cancel() } to servers.remove(name)
            }
        withContext(NonCancellable) {
            start?.join()
            entry?.client?.stop()
        }
    }

    /**
     * Get a running server by name.
     */
    public actual fun getServer(name: String): LspLanguageServer? = servers[name]?.server

    /**
     * Get all running servers.
     */
    public actual fun getAllServers(): List<LspLanguageServer> = servers.values.map { it.server }

    /**
     * Stop all servers.
     */
    public actual suspend fun stopAll() {
        val (starting, running) =
            mutex.withLock {
                val snapshot = pending.values.toList() to servers.values.toList()
                pending.values.forEach { it.cancel() }
                pending.clear()
                servers.clear()
                snapshot
            }
        withContext(NonCancellable) {
            supervisorScope {
                val jobs = running.map { async { it.client.stop() } }
                starting.forEach { it.join() }
                jobs.forEach { it.await() }
            }
        }
    }
}
