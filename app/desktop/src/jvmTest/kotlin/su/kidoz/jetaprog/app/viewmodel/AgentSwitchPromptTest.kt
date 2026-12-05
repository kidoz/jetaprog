package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentHistoryMessage
import su.kidoz.jetaprog.app.agent.AgentHistoryRole
import su.kidoz.jetaprog.app.agent.AgentHistoryStore
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.AgentWorktreeLauncher
import su.kidoz.jetaprog.app.ui.agent.AgentConnection
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentSwitchPrompt
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A scripted ACP peer that holds every prompt until it is answered.
 *
 * Unless [ignoresCancel] is set, a `session/cancel` ends the held prompt as the protocol asks.
 */
private class HeldTurnTransport(
    private val ignoresCancel: Boolean = false,
) : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val requests = mutableListOf<JsonObject>()
    val prompts = mutableListOf<String>()
    var closed = false
    private val held = mutableListOf<CompletableDeferred<Unit>>()

    val cancels: Int
        get() = requests.count { it.getValue("method").jsonPrimitive.content == "session/cancel" }

    override val incoming: Flow<String> = inbound.receiveAsFlow()

    /** Ends the oldest held prompt. */
    fun answer() {
        held.removeFirstOrNull()?.complete(Unit)
    }

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        requests += request
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                reply(request, """{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}""")
            }

            "session/new" -> {
                reply(request, """{"sessionId":"s1"}""")
            }

            "session/prompt" -> {
                prompts +=
                    request
                        .getValue("params")
                        .jsonObject
                        .getValue("prompt")
                        .jsonArray[0]
                        .jsonObject
                        .getValue("text")
                        .jsonPrimitive.content
                val gate = CompletableDeferred<Unit>()
                held += gate
                gate.await()
                reply(request, """{"stopReason":"cancelled"}""")
            }

            "session/cancel" -> {
                if (!ignoresCancel) answer()
            }
        }
    }

    private suspend fun reply(
        request: JsonObject,
        result: String,
    ) {
        val id = request["id"] ?: return
        inbound.send("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    override suspend fun close() {
        closed = true
        inbound.close()
    }
}

/** Leaving a conversation never cuts a running turn short before the user decides. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentSwitchPromptTest {
    private val fileSystem = mockk<FileSystem>()
    private val files = mutableMapOf<String, String>()
    private val viewModels = mutableListOf<AgentSessionViewModel>()
    private val mainDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        coEvery { fileSystem.exists(any()) } answers
            { files.containsKey(firstArg()) || firstArg<String>().endsWith("agent-history") }
        coEvery { fileSystem.createDirectory(any()) } returns Result.success(Unit)
        coEvery { fileSystem.readText(any(), any()) } answers { Result.success(files.getValue(firstArg())) }
        coEvery { fileSystem.writeText(any(), any(), any()) } answers {
            files[firstArg()] = secondArg()
            Result.success(Unit)
        }
        coEvery { fileSystem.delete(any()) } answers {
            files.remove(firstArg<String>())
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
        viewModels.forEach { it.dispose() }
        mainDispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun aNewChatWaitsForTheUserAndKeepsTheTurnRunning() =
        runTest {
            val agent = HeldTurnTransport()
            val vm = model(agent)
            startTurn(vm)

            vm.dispatch(AgentIntent.NewChat)
            runCurrent()

            assertEquals(AgentSwitchPrompt(), vm.state.value.switchPrompt)
            assertTrue(vm.state.value.isStreaming)
            assertEquals(0, agent.cancels)
            assertEquals(listOf("Build it"), userPrompts(vm))

            vm.dispatch(AgentIntent.CancelSwitch)
            runCurrent()

            assertNull(vm.state.value.switchPrompt)
            assertTrue(vm.state.value.isStreaming)
            assertEquals(0, agent.cancels)
        }

    @Test
    fun stopAndSwitchCancelsTheTurnAndKeepsAnAnsweringAgentConnected() =
        runTest {
            val agent = HeldTurnTransport()
            val vm = model(agent)
            startTurn(vm)

            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            vm.dispatch(AgentIntent.StopAndSwitch)
            runCurrent()

            assertEquals(1, agent.cancels)
            assertNull(vm.state.value.switchPrompt)
            assertFalse(vm.state.value.isStreaming)
            assertTrue(
                vm.state.value.turns
                    .isEmpty(),
            )

            advanceTimeBy(5_001)
            runCurrent()

            assertFalse(agent.closed)
            assertEquals(AgentConnection.CONNECTED, vm.state.value.connection)
        }

    @Test
    fun anAgentThatIgnoresTheCancelIsClosedOnceTheGracePeriodPasses() =
        runTest {
            val agent = HeldTurnTransport(ignoresCancel = true)
            val vm = model(agent)
            startTurn(vm)

            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            vm.dispatch(AgentIntent.StopAndSwitch)
            runCurrent()

            assertEquals(1, agent.cancels)
            advanceTimeBy(4_999)
            runCurrent()
            assertFalse(agent.closed)

            advanceTimeBy(2)
            runCurrent()

            assertTrue(agent.closed)
            assertEquals(AgentConnection.DISCONNECTED, vm.state.value.connection)
        }

    @Test
    fun restoringAnotherConversationWaitsForTheUserAsWell() =
        runTest {
            val record =
                AgentSessionRecord(
                    id = "saved",
                    projectPath = "/proj",
                    messages = listOf(AgentHistoryMessage(AgentHistoryRole.USER, "Old question")),
                )
            AgentHistoryStore(fileSystem, "/proj").save(record)
            val agent = HeldTurnTransport()
            val vm = model(agent)
            startTurn(vm)

            vm.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            assertEquals(AgentSwitchPrompt(record.id, false), vm.state.value.switchPrompt)
            assertTrue(vm.state.value.isStreaming)
            assertEquals(0, agent.cancels)

            vm.dispatch(AgentIntent.StopAndSwitch)
            runCurrent()

            assertEquals(1, agent.cancels)
            assertEquals("saved", vm.state.value.activeRecordId)
            assertEquals(listOf("Old question"), userPrompts(vm))
        }

    @Test
    fun switchingInANewWorktreeLeavesTheAgentRunning() =
        runTest {
            val agent = HeldTurnTransport()
            val tree = AgentWorktree("/repo.worktrees/abc12345", "jetaprog/abc12345")
            val launcher = CountingLauncher(tree)
            val opened = mutableListOf<AgentWorktree>()
            val vm = model(agent, launcher = launcher, onWorktreeReady = { opened += it })
            startTurn(vm)

            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            assertEquals(AgentSwitchPrompt(worktreeAvailable = true), vm.state.value.switchPrompt)

            vm.dispatch(AgentIntent.SwitchInWorktree)
            runCurrent()

            assertEquals(listOf(tree), opened)
            assertEquals(1, launcher.calls)
            assertNull(vm.state.value.switchPrompt)
            assertTrue(vm.state.value.isStreaming)
            assertEquals(0, agent.cancels)
            assertEquals(listOf("Build it"), userPrompts(vm))
        }

    @Test
    fun aWorktreeCheckoutIsNotOfferedAnotherWorktree() =
        runTest {
            val agent = HeldTurnTransport()
            val vm =
                model(
                    agent,
                    checkout = AgentCheckout.WORKTREE,
                    launcher = CountingLauncher(AgentWorktree("/repo.worktrees/abc12345", "jetaprog/abc12345")),
                )
            startTurn(vm)

            vm.dispatch(AgentIntent.NewChat)
            runCurrent()

            assertEquals(AgentSwitchPrompt(), vm.state.value.switchPrompt)
            assertTrue(vm.state.value.isStreaming)
        }

    @Test
    fun aTurnThatFinishedMeanwhileIsNotCancelled() =
        runTest {
            val agent = HeldTurnTransport()
            val vm = model(agent)
            startTurn(vm)

            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            agent.answer()
            runCurrent()
            assertFalse(vm.state.value.isStreaming)

            vm.dispatch(AgentIntent.StopAndSwitch)
            runCurrent()

            assertEquals(0, agent.cancels)
            assertNull(vm.state.value.switchPrompt)
            assertTrue(
                vm.state.value.turns
                    .isEmpty(),
            )
        }

    @Test
    fun deletingTheRunningConversationAlsoClosesAnAgentThatIgnoresTheCancel() =
        runTest {
            val agent = HeldTurnTransport(ignoresCancel = true)
            val vm = model(agent)
            startTurn(vm)

            val recordId = requireNotNull(vm.state.value.activeRecordId)
            vm.dispatch(AgentIntent.DeleteSession(recordId))
            runCurrent()
            assertFalse(agent.closed)

            advanceTimeBy(5_001)
            runCurrent()

            assertTrue(agent.closed)
        }

    private fun model(
        agent: HeldTurnTransport,
        checkout: AgentCheckout = AgentCheckout.MAIN,
        launcher: AgentWorktreeLauncher? = null,
        onWorktreeReady: (AgentWorktree) -> Unit = {},
    ): AgentSessionViewModel =
        AgentSessionViewModel(
            projectPath = "/proj",
            fileSystem = fileSystem,
            transportFactory = { agent },
            checkout = checkout,
            worktreeLauncher = launcher,
            onWorktreeReady = onWorktreeReady,
        ).also { viewModels += it }

    private fun kotlinx.coroutines.test.TestScope.startTurn(vm: AgentSessionViewModel) {
        vm.dispatch(AgentIntent.Send("Build it"))
        runCurrent()
        val streaming = vm.state.value.isStreaming
        check(streaming) { "The scripted agent should be working on the turn." }
    }

    private fun userPrompts(vm: AgentSessionViewModel): List<String> =
        vm.state.value.turns
            .filterIsInstance<Turn.User>()
            .map { it.text }

    private class CountingLauncher(
        private val tree: AgentWorktree,
    ) : AgentWorktreeLauncher {
        var calls: Int = 0

        override suspend fun create(projectPath: String): Result<AgentWorktree> {
            calls++
            return Result.success(tree)
        }
    }
}
