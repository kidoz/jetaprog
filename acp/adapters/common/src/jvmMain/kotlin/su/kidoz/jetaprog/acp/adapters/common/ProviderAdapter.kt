package su.kidoz.jetaprog.acp.adapters.common

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.acp.agent.AcpAgent
import su.kidoz.jetaprog.acp.agent.AcpAgentServer
import su.kidoz.jetaprog.acp.agent.StdioServerTransport
import su.kidoz.jetaprog.acp.client.StdioAcpTransport
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.MAX_ACP_FRAME_CHARS
import java.util.concurrent.atomic.AtomicBoolean

/** A provider owns all CLI resources until its ACP connection ends. */
public interface ProviderAdapter : AcpAgent {
    public suspend fun close()
}

public typealias AdapterFactory = suspend (CoroutineScope, () -> Unit) -> ProviderAdapter

/** Runs the same ACP server as the standalone entry point, with bounded local queues. */
public suspend fun inProcessAdapter(create: AdapterFactory): AcpTransport {
    val requests = Channel<String>(16)
    val replies = Channel<String>(16)
    val endpoint = LocalEndpoint(requests, replies)
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val provider =
        try {
            create(scope) { endpoint.disconnect() }
        } catch (failure: Throwable) {
            scope.cancel()
            throw failure
        }
    val server = AcpAgentServer(provider, endpoint, scope)
    server.start()
    return object : AcpTransport by LocalEndpoint(replies, requests) {
        private val closed = AtomicBoolean()

        override suspend fun close() {
            if (!closed.compareAndSet(false, true)) return
            withContext(NonCancellable) {
                endpoint.disconnect()
                scope.cancel()
                server.close()
                provider.close()
            }
        }
    }
}

private class LocalEndpoint(
    private val input: Channel<String>,
    private val output: Channel<String>,
) : AcpTransport {
    override val incoming: Flow<String> = input.receiveAsFlow()

    override suspend fun send(line: String) {
        if (line.length > MAX_ACP_FRAME_CHARS) {
            disconnect()
            error("ACP frame exceeded the safety limit")
        }
        output.send(line)
    }

    fun disconnect() {
        input.close()
        output.close()
    }

    override suspend fun close(): Unit = disconnect()
}

/** Keep CLI diagnostics and JVM logging off the ACP stdout stream. */
public fun runStandaloneAdapter(create: AdapterFactory) {
    val output = System.out
    System.setOut(System.err)
    runBlocking {
        val done = CompletableDeferred<Unit>()
        val transport = StdioServerTransport(System.`in`, output)
        val observed =
            object : AcpTransport by transport {
                override val incoming = transport.incoming.onCompletion { done.complete(Unit) }
            }
        val provider = create(this) { done.complete(Unit) }
        val server = AcpAgentServer(provider, observed, this)
        try {
            server.start()
            transport.start()
            done.await()
        } finally {
            provider.close()
            server.close()
        }
    }
}

/** Reuse the bounded JSON-lines transport without logging raw provider diagnostics. */
public suspend fun launchProvider(config: StdioAgentConfig): AcpTransport {
    val process = StdioAcpTransport(config, logStderr = false)
    try {
        process.start()
        return process
    } catch (failure: Throwable) {
        withContext(NonCancellable) { process.close() }
        throw failure
    }
}
