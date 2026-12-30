package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

internal data class PortForward(
    val local: Int,
    val remote: Int,
    val listening: Boolean = false,
    val clients: Int = 0,
    val error: String? = null,
    val host: String = "",
)

/** Only the local machine can reach a listener. Each client gets one OpenSSH stdio channel. */
internal class PortForwards(
    private val scope: CoroutineScope,
    private val command: (SshEndpoint, Int) -> List<String> = SshEndpoint::forwardCommand,
    private val trust: suspend () -> Boolean,
) {
    private val mutable = MutableStateFlow<Map<Int, PortForward>>(emptyMap())
    val state = mutable.asStateFlow()
    private val jobs = mutableMapOf<Int, Job>()
    private val clients = Semaphore(8)
    private var closed = false

    @Synchronized
    fun start(
        target: SshEndpoint,
        local: Int,
        remote: Int,
    ) {
        require(local in 1024..65535 && remote in 1..65535 && target.problem == null)
        if (closed || jobs[local]?.isCompleted == false) return
        mutable.update { it + (local to PortForward(local, remote, host = target.host)) }
        val job =
            scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                var failure: String? = null
                try {
                    if (trust()) {
                        listen(local, command(target, remote))
                    } else {
                        failure = "Trust the workspace to forward ports."
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    failure = "Cannot listen on this local port. Choose another port."
                } finally {
                    val reason = failure
                    if (reason == null) {
                        mutable.update { it - local }
                    } else {
                        change(local) { it.copy(listening = false, error = reason) }
                    }
                }
            }
        jobs[local] = job
        job.invokeOnCompletion {
            synchronized(this) {
                if (jobs[local] === job && job.isCancelled) {
                    mutable.update { it - local }
                    jobs.remove(local)
                }
            }
        }
        job.start()
    }

    @Synchronized
    fun stop(local: Int) {
        val job = jobs[local]
        if (job == null || job.isCompleted) {
            mutable.update { it - local }
            jobs.remove(local)
        } else {
            job.cancel()
        }
    }

    suspend fun shutdown() {
        val pending =
            synchronized(this) {
                closed = true
                jobs.values.toList()
            }
        pending.forEach { it.cancel() }
        pending.joinAll()
        mutable.value = emptyMap()
    }

    private fun change(
        local: Int,
        transform: (PortForward) -> PortForward,
    ) {
        mutable.update { records ->
            val item = records[local] ?: return@update records
            records + (local to transform(item))
        }
    }

    private suspend fun listen(
        local: Int,
        args: List<String>,
    ): Unit =
        coroutineScope {
            val listener = ServerSocket()
            try {
                listener.bind(InetSocketAddress("127.0.0.1", local))
                change(local) { it.copy(listening = true) }
                launch {
                    while (isActive) {
                        val socket =
                            try {
                                listener.accept()
                            } catch (closedSocket: SocketException) {
                                if (listener.isClosed) break else throw closedSocket
                            }
                        if (!clients.tryAcquire()) {
                            socket.close()
                            change(local) { it.copy(error = "Too many clients. Retry after a connection closes.") }
                            continue
                        }
                        launch {
                            try {
                                change(local) { it.copy(clients = it.clients + 1, error = null) }
                                relay(socket, args)
                            } catch (_: IOException) {
                                change(local) { it.copy(error = "Connection failed. Check SSH and the service port.") }
                            } finally {
                                change(local) { it.copy(clients = it.clients - 1) }
                            }
                        }.invokeOnCompletion {
                            clients.release()
                            socket.close()
                        }
                    }
                }
                awaitCancellation()
            } finally {
                listener.close()
            }
        }

    private suspend fun relay(
        socket: Socket,
        args: List<String>,
    ) = coroutineScope {
        val process = ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            launch {
                process.outputStream.use { output ->
                    val input = socket.getInputStream()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (isActive) {
                        val count =
                            try {
                                input.read(buffer)
                            } catch (failure: SocketException) {
                                if (socket.isClosed) break else throw failure
                            }
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        output.flush()
                    }
                }
            }
            val response = launch { process.inputStream.use { it.copyTo(socket.getOutputStream()) } }
            val code = runInterruptible { process.waitFor() }
            response.join()
            if (code != 0) throw IOException("SSH channel failed")
        } finally {
            socket.close()
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
