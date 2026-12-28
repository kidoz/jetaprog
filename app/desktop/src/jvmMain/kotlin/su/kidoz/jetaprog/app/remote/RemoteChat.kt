package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.acp.client.AcpClient
import su.kidoz.jetaprog.acp.client.AcpClientHandler
import su.kidoz.jetaprog.acp.client.StdioAcpTransport
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.PermissionOptionKind
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionResponse
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.util.UUID
import kotlin.time.TimeSource

internal enum class ChatStatus(
    val label: String,
) {
    LOADING("Loading…"),
    OFFLINE("Disconnected"),
    CONNECTING("Connecting…"),
    RECONNECTING("Reconnecting…"),
    READY("Connected"),
    BUSY("Working…"),
    STOPPING("Stopping…"),
    CLOSING("Disconnecting…"),
}

internal data class ChatLine(
    val author: String,
    val text: String,
    val id: String? = null,
)

internal data class ChatApproval(
    val title: String,
    val input: String,
    val allow: String?,
)

@Immutable
internal data class RemoteChatState(
    val remote: Boolean = false,
    val status: ChatStatus = ChatStatus.LOADING,
    val adapter: String = "codex-acp",
    val canResume: Boolean = false,
    val lines: List<ChatLine> = emptyList(),
    val draft: String = "",
    val notice: String? = null,
    val approval: ChatApproval? = null,
    val task: WorktreeTask? = null,
    val chatKey: UUID? = null,
)

internal sealed interface ChatIntent {
    data class Show(
        val remote: Boolean,
    ) : ChatIntent

    data class Adapter(
        val value: String,
    ) : ChatIntent

    data class Draft(
        val value: String,
    ) : ChatIntent

    data class Decide(
        val request: ChatApproval,
        val allow: Boolean,
    ) : ChatIntent

    data object Connect : ChatIntent

    data object Resume : ChatIntent

    data object New : ChatIntent

    data object Disconnect : ChatIntent

    data object Send : ChatIntent

    data object Stop : ChatIntent
}

@Serializable
private data class ChatReference(
    val endpoint: String,
    val adapter: String,
    val session: String?,
)

/** One SSH process per open remote chat. Only the adapter and resume reference survive project shutdown. */
internal class RemoteChat(
    val target: SshEndpoint,
    parent: CoroutineScope,
    private val reference: File,
    private val trust: suspend () -> Boolean,
    private val command: (String) -> List<String> = target::agentCommand,
    private val backoff: List<Long> = listOf(2000L, 5000L, 10000L),
) {
    private val scope = CoroutineScope(parent.coroutineContext + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(RemoteChatState(chatKey = UUID.randomUUID()))
    val state = mutable.asStateFlow()
    private var saved: ChatReference? = null
    private var connection: Job? = null
    private var link: Link? = null
    private var assignment: Job? = null
    private var reportTask: ((WorktreeTask) -> Unit)? = null

    init {
        scope.launch {
            saved =
                withContext(Dispatchers.IO) {
                    runCatching { Json.decodeFromString<ChatReference>(reference.readText()) }
                        .getOrNull()
                        ?.takeIf { it.endpoint == target.id }
                }
            mutable.update {
                it
                    .copy(
                        status = ChatStatus.OFFLINE,
                        adapter = saved?.adapter ?: it.adapter,
                        canResume = saved?.session != null,
                    )
            }
        }
    }

    /** The project owns each turn, so navigation and closing the dashboard never resend it. */
    fun enqueue(
        entry: TaskAssignment,
        permits: Semaphore,
        reporter: TaskReporter? = null,
        verify: suspend () -> Boolean,
    ) {
        val queued = WorktreeTask(entry.row.branch, entry.row.head)
        check(state.value.acceptsTask())
        reportTask = reporter?.let { { task -> it.report(scope, entry, task) } }
        mutable.update { it.copy(task = queued) }
        reportTask?.invoke(queued)
        assignment =
            scope.launch {
                try {
                    permits.withPermit {
                        val initial = state.value
                        check(initial.task === queued && entry.matches(initial))
                        if (initial.status == ChatStatus.OFFLINE) {
                            check(verify())
                            currentCoroutineContext().ensureActive()
                            check(state.value.task === queued && state.value.status == ChatStatus.OFFLINE)
                            connect(initial.adapter, saved?.session?.takeIf { initial.canResume })
                            val connected = state.first { it.status != ChatStatus.CONNECTING }
                            check(connected.status == ChatStatus.READY)
                        }
                        val channel = checkNotNull(link)
                        check(verify())
                        currentCoroutineContext().ensureActive()
                        val ready = state.value
                        check(ready.task === queued && link === channel && ready.status == ChatStatus.READY)
                        check(ready.draft.isEmpty() && channel.outgoing.trySend(entry.prompt).isSuccess)
                        val running = queued.copy(phase = TaskPhase.RUNNING, startedAt = System.currentTimeMillis())
                        mutable.update {
                            it.copy(
                                task = running,
                                status = ChatStatus.BUSY,
                                notice = null,
                                lines = it.lines + ChatLine("You", entry.prompt),
                            )
                        }
                        reportTask?.invoke(running)
                        state.first { it.task !== running }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (state.value.task === queued) {
                        finishTask(TaskPhase.FAILED, "Check the chat, branch and working tree.")
                    }
                }
            }
    }

    private fun finishTask(
        phase: TaskPhase,
        reason: String? = null,
    ) {
        val task = state.value.task?.takeIf { it.active } ?: return
        val terminal = task.copy(phase = phase, reason = reason, finishedAt = System.currentTimeMillis())
        val report = reportTask
        reportTask = null
        mutable.update { it.copy(task = terminal) }
        report?.invoke(terminal)
    }

    private fun cancelQueued() {
        assignment?.cancel()
        finishTask(TaskPhase.CANCELLED)
        if (state.value.status == ChatStatus.CONNECTING) connection?.cancel()
    }

    fun dispatch(intent: ChatIntent) {
        scope.launch {
            val current = state.value
            if (current.task?.phase == TaskPhase.QUEUED && intent !is ChatIntent.Show && intent !is ChatIntent.Draft) {
                if (intent == ChatIntent.Stop || intent == ChatIntent.Disconnect) cancelQueued()
                if (intent != ChatIntent.Disconnect) return@launch
            }
            when (intent) {
                is ChatIntent.Show -> {
                    mutable.update { it.copy(remote = intent.remote) }
                }

                is ChatIntent.Draft -> {
                    mutable.update { it.copy(draft = intent.value) }
                }

                is ChatIntent.Adapter -> {
                    if (current.status == ChatStatus.OFFLINE) {
                        mutable.update {
                            it
                                .copy(
                                    adapter = intent.value,
                                    canResume = saved?.session != null && saved?.adapter == intent.value,
                                )
                        }
                    }
                }

                is ChatIntent.Decide -> {
                    if (intent.request === current.approval) link?.answer(intent)
                }

                ChatIntent.Resume -> {
                    if (current.status == ChatStatus.OFFLINE && current.canResume) {
                        saved?.session?.let { connect(current.adapter, it) }
                    }
                }

                ChatIntent.Connect, ChatIntent.New -> {
                    if (current.status == ChatStatus.OFFLINE) {
                        val resume = saved?.session?.takeIf { current.canResume && intent == ChatIntent.Connect }
                        connect(current.adapter, resume)
                    }
                }

                ChatIntent.Disconnect -> {
                    if (connection?.isActive == true) {
                        mutable.update { it.copy(status = ChatStatus.CLOSING, approval = null) }
                        connection?.cancel()
                    }
                }

                ChatIntent.Send -> {
                    if (current.status == ChatStatus.READY && current.draft.isNotBlank()) {
                        if (link?.outgoing?.trySend(current.draft)?.isSuccess == true) {
                            mutable.update {
                                it.copy(
                                    status = ChatStatus.BUSY,
                                    draft = "",
                                    notice = null,
                                    lines = it.lines + ChatLine("You", current.draft),
                                )
                            }
                        }
                    }
                }

                ChatIntent.Stop -> {
                    if (current.status == ChatStatus.BUSY) link?.stop()
                }
            }
        }
    }

    suspend fun shutdown() {
        withContext(Dispatchers.Main.immediate) {
            if (state.value.task?.phase == TaskPhase.QUEUED) cancelQueued()
            connection?.cancelAndJoin()
        }
    }

    private fun connect(
        adapter: String,
        resume: String?,
    ) {
        mutable.update { it.copy(status = ChatStatus.CONNECTING, notice = null) }
        connection =
            scope.launch {
                try {
                    if (!trust()) {
                        mutable.update { it.copy(notice = "Trust this workspace before connecting.") }
                        return@launch
                    }
                    currentCoroutineContext().ensureActive()
                    val args = command(adapter)
                    var id = resume
                    var retries = 0
                    var interrupted = false
                    while (true) {
                        val attempt = Link(id)
                        link = attempt
                        try {
                            attempt.run(args, adapter, interrupted)
                        } catch (cancelled: CancellationException) {
                            currentCoroutineContext().ensureActive()
                        } catch (_: Exception) {
                            currentCoroutineContext().ensureActive()
                        } finally {
                            link = null
                            interrupted =
                                state.value.status in listOf(ChatStatus.BUSY, ChatStatus.STOPPING) ||
                                (attempt.started == null && interrupted)
                            if (state.value.task?.phase == TaskPhase.RUNNING) {
                                finishTask(TaskPhase.FAILED, "Connection interrupted. Check chat before retrying.")
                            }
                            mutable.update { it.copy(approval = null) }
                        }
                        currentCoroutineContext().ensureActive()
                        val started = attempt.started
                        if (started != null) {
                            id = attempt.id
                            if (started.elapsedNow().inWholeSeconds >= 30) retries = 0
                        }
                        val reason =
                            when {
                                attempt.rejected -> "Session unavailable. Reconnect or start a new chat."
                                started == null && retries == 0 -> "Check SSH, the ACP executable and remote sign-in."
                                !state.value.canResume || id == null -> "Connection lost. Resume unavailable."
                                retries >= backoff.size -> "Connection lost. Reconnect when the host is available."
                                else -> null
                            }
                        if (reason != null) {
                            mutable.update { it.copy(notice = reason) }
                            break
                        }
                        val wait = backoff[retries++]
                        val warning = if (interrupted) "Turn interrupted. " else ""
                        mutable.update {
                            it
                                .copy(
                                    status = ChatStatus.RECONNECTING,
                                    notice = warning + "Attempt $retries of ${backoff.size}",
                                )
                        }
                        delay(wait)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IllegalArgumentException) {
                    mutable.update {
                        it.copy(notice = "Enter an ACP executable name or absolute path without arguments.")
                    }
                } catch (_: Exception) {
                    mutable.update { it.copy(notice = "Could not open the remote chat.") }
                } finally {
                    mutable.update { it.copy(status = ChatStatus.OFFLINE, approval = null) }
                }
            }
    }

    private inner class Link(
        var id: String?,
    ) : AcpClientHandler {
        val outgoing = Channel<String>(1)
        var started: TimeSource.Monotonic.ValueTimeMark? = null
        var rejected = false
        private lateinit var client: AcpClient
        private var stopJob: Job? = null
        private var pending: CompletableDeferred<PermissionOutcome>? = null
        private var replay = emptyList<ChatLine>()

        suspend fun run(
            args: List<String>,
            adapter: String,
            interrupted: Boolean,
        ) = coroutineScope {
            val process = StdioAcpTransport(StdioAgentConfig(args), logStderr = false)
            val wire =
                object : AcpTransport by process {
                    override val incoming = process.incoming.onCompletion { outgoing.close() }
                }
            client = AcpClient(wire, this, handler = this@Link)
            try {
                val referenceId = id
                val resumable =
                    withTimeout(30000L) {
                        process.start()
                        val load = client.initialize().agentCapabilities.loadSession
                        if (referenceId == null) {
                            id = client.newSession(target.folder).sessionId
                        } else {
                            if (!load) rejected = true
                            check(load)
                            try {
                                client.loadSession(referenceId, target.folder)
                            } catch (failure: Exception) {
                                rejected = client.isOpen && failure !is TimeoutCancellationException
                                throw failure
                            }
                        }
                        load
                    }
                val session = checkNotNull(id)
                check(session.isNotBlank())
                saved = ChatReference(target.id, adapter, session.takeIf { resumable })
                val stored =
                    JvmFileSystem(privateStorage = true)
                        .writeText(reference.path, Json.encodeToString(saved))
                        .isSuccess
                started = TimeSource.Monotonic.markNow()
                mutable.update {
                    it.copy(
                        status = ChatStatus.READY,
                        chatKey = UUID.randomUUID(),
                        canResume = resumable,
                        lines = if (referenceId != null && replay.isEmpty()) it.lines else replay,
                        notice =
                            when {
                                !stored -> "Could not save this session for later."
                                !resumable -> "This adapter does not support reconnecting."
                                interrupted -> "Turn interrupted. Check history before sending again."
                                else -> null
                            },
                    )
                }
                for (text in outgoing) {
                    try {
                        val outcome = client.promptText(session, text).stopReason
                        val notice = if (outcome == StopReason.END_TURN) null else "Turn ended · ${outcome.value}"
                        val phase =
                            when (outcome) {
                                StopReason.END_TURN -> TaskPhase.COMPLETED
                                StopReason.CANCELLED -> TaskPhase.CANCELLED
                                else -> TaskPhase.FAILED
                            }
                        finishTask(phase, notice)
                        mutable.update { it.copy(status = ChatStatus.READY, notice = notice) }
                    } catch (failure: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (!client.isOpen) throw failure
                        finishTask(TaskPhase.FAILED, "Remote prompt failed.")
                        mutable.update { it.copy(status = ChatStatus.READY, notice = "Remote prompt failed.") }
                    } finally {
                        stopJob?.cancel()
                        pending?.complete(PermissionOutcome.Cancelled)
                    }
                }
            } finally {
                outgoing.close()
                withContext(NonCancellable) { client.close() }
            }
        }

        fun stop() {
            mutable.update { it.copy(status = ChatStatus.STOPPING) }
            pending?.complete(PermissionOutcome.Cancelled)
            stopJob =
                scope.launch {
                    val delivered = runCatching { withTimeout(3000L) { client.cancel(checkNotNull(id)) } }
                    if (delivered.isSuccess) delay(5000L)
                    if (link === this@Link && state.value.status == ChatStatus.STOPPING) connection?.cancel()
                }
        }

        fun answer(choice: ChatIntent.Decide) {
            val option = choice.request.allow?.takeIf { choice.allow }
            pending?.complete(option?.let { PermissionOutcome.Selected(it) } ?: PermissionOutcome.Cancelled)
        }

        override suspend fun requestPermission(request: RequestPermissionRequest): RequestPermissionResponse {
            if (request.sessionId != id || pending != null || state.value.status != ChatStatus.BUSY) {
                return RequestPermissionResponse(PermissionOutcome.Cancelled)
            }
            val allow = request.options.find { it.kind == PermissionOptionKind.ALLOW_ONCE }?.optionId
            val tool = request.toolCall
            val ask = ChatApproval(tool.title ?: "Remote tool", tool.rawInput?.toString().orEmpty(), allow)
            val result = CompletableDeferred<PermissionOutcome>()
            pending = result
            mutable.update { it.copy(approval = ask) }
            return try {
                RequestPermissionResponse(result.await())
            } finally {
                pending = null
                mutable.update { it.copy(approval = null) }
            }
        }

        override suspend fun sessionUpdate(notification: SessionNotification) {
            if (notification.sessionId != id) return
            val update = notification.update
            if (started == null) {
                replay = replay.withUpdate(update)
            } else {
                mutable.update { it.copy(lines = it.lines.withUpdate(update)) }
            }
        }
    }
}

private fun List<ChatLine>.withUpdate(update: SessionUpdate): List<ChatLine> {
    val line =
        when (update) {
            is SessionUpdate.AgentMessageChunk -> {
                ChatLine("Agent", (update.content as? ContentBlock.Text)?.text ?: return this, update.messageId)
            }

            is SessionUpdate.UserMessageChunk -> {
                ChatLine("You", (update.content as? ContentBlock.Text)?.text ?: return this, update.messageId)
            }

            is SessionUpdate.ToolCallStart -> {
                ChatLine("Tool", update.title, update.toolCallId)
            }

            is SessionUpdate.ToolCallProgress -> {
                return map {
                    if (it.author == "Tool" && it.id == update.toolCallId) {
                        it
                            .copy(
                                text =
                                    (update.title ?: it.text.substringBefore(" · ")) + " · " +
                                        (update.status?.value ?: "working"),
                            )
                    } else {
                        it
                    }
                }
            }

            else -> {
                return this
            }
        }
    val last = lastOrNull()
    return if (last != null && last.author == line.author && last.id == line.id && line.author != "Tool") {
        dropLast(1) + line.copy(text = last.text + line.text)
    } else {
        this + line
    }
}
