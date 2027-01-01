package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.CreateTerminalRequest
import su.kidoz.jetaprog.acp.protocol.EnvVariable
import su.kidoz.jetaprog.acp.protocol.KillTerminalRequest
import su.kidoz.jetaprog.acp.protocol.PermissionOption
import su.kidoz.jetaprog.acp.protocol.PermissionOptionKind
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall
import su.kidoz.jetaprog.acp.protocol.ReleaseTerminalRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.TerminalExitStatus
import su.kidoz.jetaprog.acp.protocol.TerminalOutputRequest
import su.kidoz.jetaprog.acp.protocol.TerminalOutputResponse
import su.kidoz.jetaprog.acp.protocol.ToolCallContent
import su.kidoz.jetaprog.acp.protocol.ToolCallStatus
import su.kidoz.jetaprog.acp.protocol.ToolKind
import su.kidoz.jetaprog.acp.protocol.WaitForTerminalExitRequest
import su.kidoz.jetaprog.acp.protocol.WaitForTerminalExitResponse
import su.kidoz.jetaprog.app.agent.AgentTerminalRunner
import su.kidoz.jetaprog.app.agent.AgentTerminalSnapshot
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.CheckStatus
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.agentChecks
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class FakeTerminalRunner : AgentTerminalRunner {
    data class Entry(
        val sessionId: String,
        var snapshot: AgentTerminalSnapshot,
        val onUpdate: (AgentTerminalSnapshot) -> Unit,
        val exitDeferred: CompletableDeferred<WaitForTerminalExitResponse> = CompletableDeferred(),
    )

    val entries = linkedMapOf<String, Entry>()
    val killedIds = mutableListOf<String>()
    var releasedAllCount = 0
    private var seq = 0

    override suspend fun create(
        sessionId: String,
        command: String,
        args: List<String>,
        cwd: String,
        env: List<EnvVariable>,
        outputByteLimit: Int?,
        onUpdate: (AgentTerminalSnapshot) -> Unit,
    ): String {
        val id = "term-${++seq}"
        val snap =
            AgentTerminalSnapshot(
                terminalId = id,
                commandLine = (listOf(command) + args).joinToString(" "),
                output = "",
                truncated = false,
                running = true,
            )
        entries[id] = Entry(sessionId, snap, onUpdate)
        onUpdate(snap)
        return id
    }

    fun emitOutput(
        terminalId: String,
        text: String,
        truncated: Boolean = false,
    ) {
        val entry = entries.getValue(terminalId)
        entry.snapshot = entry.snapshot.copy(output = entry.snapshot.output + text, truncated = truncated)
        entry.onUpdate(entry.snapshot)
    }

    fun finish(
        terminalId: String,
        exitCode: Int,
        signal: String? = null,
    ) {
        val entry = entries.getValue(terminalId)
        entry.snapshot = entry.snapshot.copy(running = false, exitCode = exitCode, signal = signal)
        entry.exitDeferred.complete(WaitForTerminalExitResponse(exitCode = exitCode, signal = signal))
        entry.onUpdate(entry.snapshot)
    }

    override fun output(
        sessionId: String,
        terminalId: String,
    ): TerminalOutputResponse? {
        val entry = entries[terminalId]?.takeIf { it.sessionId == sessionId } ?: return null
        val snap = entry.snapshot
        return TerminalOutputResponse(
            output = snap.output,
            truncated = snap.truncated,
            exitStatus = if (snap.running) null else TerminalExitStatus(snap.exitCode, snap.signal),
        )
    }

    override suspend fun waitForExit(
        sessionId: String,
        terminalId: String,
    ): WaitForTerminalExitResponse? {
        val entry = entries[terminalId]?.takeIf { it.sessionId == sessionId } ?: return null
        return entry.exitDeferred.await()
    }

    override fun kill(
        sessionId: String,
        terminalId: String,
    ): Boolean {
        val entry = entries[terminalId]?.takeIf { it.sessionId == sessionId } ?: return false
        killedIds += terminalId
        entry.snapshot = entry.snapshot.copy(running = false, signal = "SIGKILL")
        entry.exitDeferred.complete(WaitForTerminalExitResponse(exitCode = null, signal = "SIGKILL"))
        entry.onUpdate(entry.snapshot)
        return true
    }

    override fun release(
        sessionId: String,
        terminalId: String,
    ): Boolean {
        val entry = entries[terminalId]?.takeIf { it.sessionId == sessionId } ?: return false
        entries.remove(terminalId)
        if (!entry.exitDeferred.isCompleted) {
            entry.exitDeferred.complete(WaitForTerminalExitResponse(exitCode = null, signal = "SIGKILL"))
        }
        return true
    }

    override fun snapshot(terminalId: String): AgentTerminalSnapshot? = entries[terminalId]?.snapshot

    override fun releaseAll() {
        releasedAllCount++
        entries.values.forEach { entry ->
            if (!entry.exitDeferred.isCompleted) {
                entry.exitDeferred.complete(WaitForTerminalExitResponse(exitCode = null, signal = "SIGKILL"))
            }
        }
        entries.clear()
    }
}

private class TerminalProtocolTransport : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val releasePrompt = CompletableDeferred<Unit>()
    var initializeRequest: JsonObject? = null
    override val incoming: Flow<String> = inbound.receiveAsFlow()

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        val id = request["id"] ?: return
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                initializeRequest = request
                inbound.send(
                    """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}}""",
                )
            }

            "session/new" -> {
                inbound.send("""{"jsonrpc":"2.0","id":$id,"result":{"sessionId":"s1"}}""")
            }

            "session/prompt" -> {
                releasePrompt.await()
                inbound.send("""{"jsonrpc":"2.0","id":$id,"result":{"stopReason":"end_turn"}}""")
            }
        }
    }

    override suspend fun close() {
        releasePrompt.complete(Unit)
        inbound.close()
    }
}

/** End-to-end ViewModel tests for ACP terminal capabilities, permissions, live output, and kill. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentTerminalProtocolTest {
    private val fileSystem = mockk<FileSystem>()
    private val files = mutableMapOf<String, String>()
    private val viewModels = mutableListOf<AgentSessionViewModel>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        coEvery { fileSystem.exists(any()) } answers
            { files.containsKey(firstArg()) || firstArg<String>().endsWith("agent-history") }
        coEvery { fileSystem.createDirectory(any()) } returns Result.success(Unit)
        coEvery { fileSystem.readText(any(), any()) } answers { Result.success(files.getValue(firstArg())) }
        coEvery { fileSystem.writeText(any(), any(), any()) } answers {
            files[firstArg()] = secondArg()
            Result.success(Unit)
        }
        coEvery { fileSystem.listDirectory(any()) } answers {
            val directory = firstArg<String>()
            Result.success(
                files.keys.filter { it.startsWith("$directory/") }.map { path ->
                    FileEntry(path.substringAfterLast('/'), path, false, true, false, 0, 0, false)
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        try {
            // dispose() closes ACP asynchronously and can race resetMain().
            runTest {
                viewModels.forEach { it.shutdown() }
                runCurrent()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun advertisesTerminalCapabilityAndStreamsLiveOutputIntoToolAndChecks() =
        runTest {
            val transport = TerminalProtocolTransport()
            val runner = FakeTerminalRunner()
            val vm = createViewModel(transport, runner)

            vm.dispatch(AgentIntent.EnsureConnected)
            runCurrent()
            vm.dispatch(AgentIntent.SetPermission(PermissionKind.RUN, PermissionPolicy.AUTO))
            vm.dispatch(AgentIntent.Send("Run the tests"))
            runCurrent()

            val advertisedTerminal =
                transport.initializeRequest
                    ?.getValue("params")
                    ?.jsonObject
                    ?.getValue("clientCapabilities")
                    ?.jsonObject
                    ?.getValue("terminal")
                    ?.jsonPrimitive
                    ?.boolean
            assertEquals(true, advertisedTerminal)

            val created =
                vm.createTerminal(
                    CreateTerminalRequest(
                        sessionId = "s1",
                        command = "./gradlew",
                        args = listOf("test"),
                    ),
                )
            vm.sessionUpdate(
                SessionNotification(
                    sessionId = "s1",
                    update =
                        SessionUpdate.ToolCallStart(
                            toolCallId = "call-1",
                            title = "Run tests",
                            kind = ToolKind.EXECUTE,
                            status = ToolCallStatus.IN_PROGRESS,
                            content = listOf(ToolCallContent(type = "terminal", terminalId = created.terminalId)),
                        ),
                ),
            )
            runCurrent()

            runner.emitOutput(created.terminalId, "Compiling...\n")
            advanceTimeBy(60)
            runCurrent()

            val runningTool =
                vm.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .single()
                    .blocks
                    .filterIsInstance<Block.Tool>()
                    .single()
            assertEquals(created.terminalId, runningTool.terminalId)
            assertEquals("./gradlew test", runningTool.command)
            assertEquals("Compiling...\n", runningTool.result)
            assertTrue(runningTool.terminalRunning)

            val waitDeferred = async { vm.waitForTerminalExit(WaitForTerminalExitRequest("s1", created.terminalId)) }
            runCurrent()
            runner.emitOutput(created.terminalId, "BUILD SUCCESSFUL\n", truncated = true)
            runner.finish(created.terminalId, exitCode = 0)
            val exit = waitDeferred.await()
            assertEquals(0, exit.exitCode)

            val output = vm.terminalOutput(TerminalOutputRequest("s1", created.terminalId))
            assertTrue(output.output.contains("BUILD SUCCESSFUL"))
            assertTrue(output.truncated)

            vm.releaseTerminal(ReleaseTerminalRequest("s1", created.terminalId))
            vm.sessionUpdate(
                SessionNotification(
                    sessionId = "s1",
                    update =
                        SessionUpdate.ToolCallProgress(
                            toolCallId = "call-1",
                            status = ToolCallStatus.COMPLETED,
                        ),
                ),
            )
            transport.releasePrompt.complete(Unit)
            runCurrent()

            val finishedTool =
                vm.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .single()
                    .blocks
                    .filterIsInstance<Block.Tool>()
                    .single()
            assertFalse(finishedTool.terminalRunning)
            assertTrue(finishedTool.terminalOutputTruncated)
            assertEquals(0, finishedTool.exitCode)
            assertTrue(finishedTool.result.orEmpty().contains("BUILD SUCCESSFUL"))

            val checks = agentChecks(vm.state.value.turns, vm.state.value.workspaceRevision, isStreaming = false)
            assertEquals(1, checks.size)
            assertEquals(CheckStatus.PASSED, checks.single().status)
        }

    @Test
    fun terminalEnvironmentRequiresVisibleApprovalUnderAuto() =
        runTest {
            val runner = FakeTerminalRunner()
            val vm = createViewModel(TerminalProtocolTransport(), runner)
            vm.dispatch(AgentIntent.EnsureConnected)
            runCurrent()
            vm.dispatch(AgentIntent.Send("Run build"))
            vm.dispatch(AgentIntent.SetPermission(PermissionKind.RUN, PermissionPolicy.AUTO))
            runCurrent()
            val pending =
                async {
                    runCatching {
                        vm.createTerminal(
                            CreateTerminalRequest(
                                "s1",
                                "demo",
                                env = listOf(EnvVariable("PATH", "tools"), EnvVariable("API_TOKEN", "sample")),
                            ),
                        )
                    }
                }
            runCurrent()
            assertFalse(pending.isCompleted)
            val card =
                vm.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .last()
                    .blocks
                    .filterIsInstance<Block.Approval>()
                    .last()
            val command = requireNotNull(card.command)
            assertTrue("PATH=tools" in command && "API_TOKEN" in command)
            assertFalse("sample" in command)
            vm.dispatch(AgentIntent.SelectApproval(card.id, "reject"))
            runCurrent()
            assertTrue(pending.await().isFailure)
            assertTrue(runner.entries.isEmpty())
        }

    @Test
    fun enforcesWorkspaceCwdContainmentExecutePolicyAndApprovalDeduplication() =
        runTest {
            val transport = TerminalProtocolTransport()
            val runner = FakeTerminalRunner()
            val vm = createViewModel(transport, runner)

            vm.dispatch(AgentIntent.EnsureConnected)
            runCurrent()
            vm.dispatch(AgentIntent.Send("Run build"))
            runCurrent()

            // Escaping the project root is refused before any command launches.
            assertFailsWith<AcpRequestException> {
                vm.createTerminal(
                    CreateTerminalRequest(sessionId = "s1", command = "ls", cwd = "/etc"),
                )
            }
            assertTrue(runner.entries.isEmpty())

            // NEVER execute policy refuses direct terminal creation.
            vm.dispatch(AgentIntent.SetPermission(PermissionKind.RUN, PermissionPolicy.NEVER))
            runCurrent()
            assertFailsWith<AcpRequestException> {
                vm.createTerminal(
                    CreateTerminalRequest(sessionId = "s1", command = "ls"),
                )
            }
            assertTrue(runner.entries.isEmpty())

            // Prior requestPermission approval for EXECUTE satisfies terminal/create without a second prompt.
            vm.dispatch(AgentIntent.SetPermission(PermissionKind.RUN, PermissionPolicy.ASK))
            runCurrent()
            val permissionDeferred =
                async {
                    vm.requestPermission(
                        RequestPermissionRequest(
                            sessionId = "s1",
                            toolCall =
                                PermissionToolCall(
                                    toolCallId = "perm-exec",
                                    title = "Run gradle",
                                    kind = ToolKind.EXECUTE,
                                    rawInput = Json.parseToJsonElement("""{"command":"./gradlew","args":["check"]}"""),
                                ),
                            options =
                                listOf(
                                    PermissionOption("allow", "Allow once", PermissionOptionKind.ALLOW_ONCE),
                                    PermissionOption("reject", "Deny", PermissionOptionKind.REJECT_ONCE),
                                ),
                        ),
                    )
                }
            runCurrent()
            vm.dispatch(AgentIntent.SelectApproval("perm-exec", "allow"))
            runCurrent()
            permissionDeferred.await()

            val other =
                async {
                    runCatching { vm.createTerminal(CreateTerminalRequest("s1", "./gradlew", listOf("help"))) }
                }
            runCurrent()
            assertFalse(other.isCompleted)
            val card =
                vm.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .last()
                    .blocks
                    .filterIsInstance<Block.Approval>()
                    .last()
            assertEquals("./gradlew help", card.command)
            vm.dispatch(AgentIntent.SelectApproval(card.id, "reject"))
            runCurrent()
            assertTrue(other.await().isFailure)
            assertTrue(runner.entries.isEmpty())

            val created =
                vm.createTerminal(
                    CreateTerminalRequest(
                        sessionId = "s1",
                        command = "./gradlew",
                        args = listOf("check"),
                        cwd = File("/project").canonicalPath,
                    ),
                )
            assertNotNull(runner.snapshot(created.terminalId))

            // KillTerminal intent stops the running process cleanly.
            vm.dispatch(AgentIntent.KillTerminal(created.terminalId))
            runCurrent()
            assertEquals(listOf(created.terminalId), runner.killedIds)

            // Unknown terminal id is rejected.
            assertFailsWith<AcpRequestException> {
                vm.killTerminal(KillTerminalRequest("s1", "missing"))
            }

            transport.releasePrompt.complete(Unit)
            runCurrent()
            assertTrue(runner.releasedAllCount >= 1)
        }

    private fun createViewModel(
        transport: TerminalProtocolTransport,
        runner: FakeTerminalRunner,
    ): AgentSessionViewModel =
        AgentSessionViewModel(
            projectPath = "/project",
            fileSystem = fileSystem,
            transportFactory = { transport },
            terminalRunner = runner,
        ).also { viewModels += it }
}
