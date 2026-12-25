package su.kidoz.jetaprog.app.viewmodel

import androidx.compose.ui.text.TextRange
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.app.agent.AgentConversationView
import su.kidoz.jetaprog.app.agent.AgentDraft
import su.kidoz.jetaprog.app.agent.AgentGoal
import su.kidoz.jetaprog.app.agent.AgentGoalStatus
import su.kidoz.jetaprog.app.agent.AgentHistoryMessage
import su.kidoz.jetaprog.app.agent.AgentHistoryRole
import su.kidoz.jetaprog.app.agent.AgentHistoryStore
import su.kidoz.jetaprog.app.agent.AgentLaunch
import su.kidoz.jetaprog.app.agent.AgentNavigationState
import su.kidoz.jetaprog.app.agent.AgentNavigationStore
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.AgentTaskNavigation
import su.kidoz.jetaprog.app.mcp.McpConnections
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.ui.agent.AgentConnection
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentNeed
import su.kidoz.jetaprog.app.ui.agent.AgentNeedKind
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.EditorSnippet
import su.kidoz.jetaprog.app.ui.agent.SessionRestoration
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.agentNeed
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.McpTransport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A scripted ACP peer exercising the real client, including asynchronous history replay. */
private class RestoringAgentTransport(
    private val canLoad: Boolean = true,
    private val rejectLoad: Boolean = false,
    private val pauseLoad: Boolean = false,
    private val rejectPrompt: Boolean = false,
    private val historyCapabilities: String? = null,
    private val rejectDelete: Boolean = false,
    private val http: Boolean = false,
) : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val requests = mutableListOf<JsonObject>()
    var closed = false
    private var newSessionCount = 0

    override val incoming: Flow<String> = inbound.receiveAsFlow()

    val methods: List<String>
        get() = requests.map { it.getValue("method").jsonPrimitive.content }

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        assertEquals("2.0", request.getValue("jsonrpc").jsonPrimitive.content)
        requests += request
        val id = request["id"] ?: return
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                val capabilities =
                    """{"loadSession":$canLoad,"mcpCapabilities":{"http":$http},""" +
                        """"sessionCapabilities":$historyCapabilities}"""
                reply(id, """{"protocolVersion":1,"agentCapabilities":$capabilities}""")
            }

            "session/list" -> {
                val cursor =
                    request
                        .getValue("params")
                        .jsonObject["cursor"]
                        ?.jsonPrimitive
                        ?.content
                val first =
                    """{"sessionId":"old-session","cwd":"/project","title":"External","updatedAt":"2026-01-01T10:00:00Z"}"""
                val other = """{"sessionId":"other","cwd":"/project-other"}"""
                val second = """{"sessionId":"second","cwd":"/project"}"""
                val rows = if (cursor == null) "$other,$first" else "$first,$second"
                reply(id, """{"sessions":[$rows],"nextCursor":"opaque:1"}""")
            }

            "session/delete" -> {
                if (rejectDelete) {
                    inbound.send("""{"jsonrpc":"2.0","id":$id,"error":{"code":-32603,"message":"Denied"}}""")
                } else {
                    reply(id, "{}")
                }
            }

            "session/new" -> {
                reply(id, """{"sessionId":"new-${++newSessionCount}"}""")
            }

            "session/load" -> {
                if (historyCapabilities != null) {
                    val session =
                        request
                            .getValue("params")
                            .jsonObject
                            .getValue("sessionId")
                            .jsonPrimitive.content
                    for (chunk in listOf("Old ", "question")) {
                        inbound.send(
                            """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$session","update":{"sessionUpdate":"user_message_chunk","content":{"type":"text","text":"$chunk"}}}}""",
                        )
                    }
                    update("other", "Wrong session")
                    update(session, "Old answer")
                    inbound.send(
                        """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$session","update":{"sessionUpdate":"tool_call","toolCallId":"past","title":"Read file"}}}""",
                    )
                }
                if (!pauseLoad) {
                    if (rejectLoad) {
                        inbound.send(
                            """{"jsonrpc":"2.0","id":$id,"error":{"code":-32002,"message":"Saved session not found"}}""",
                        )
                    } else {
                        val session =
                            request
                                .getValue("params")
                                .jsonObject
                                .getValue("sessionId")
                                .jsonPrimitive.content
                        update(session, "Replayed answer")
                        finishLoad(id)
                    }
                }
            }

            "session/prompt" -> {
                if (rejectPrompt) {
                    inbound.send("""{"jsonrpc":"2.0","id":$id,"error":{"code":-32603,"message":"Model unavailable"}}""")
                    return
                }
                val session =
                    request
                        .getValue("params")
                        .jsonObject
                        .getValue("sessionId")
                        .jsonPrimitive.content
                update(session, "New answer")
                reply(id, """{"stopReason":"end_turn"}""")
            }
        }
    }

    suspend fun finishLoad(id: JsonElement = requests.last().getValue("id")) {
        reply(
            id,
            """{"models":{"currentModelId":"saved-model","availableModels":[{"modelId":"saved-model","name":"Saved model"}]}}""",
        )
    }

    private suspend fun reply(
        id: JsonElement,
        result: String,
    ) {
        inbound.send("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    private suspend fun update(
        session: String,
        text: String,
    ) {
        inbound.send(
            """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$session","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"$text"}}}}""",
        )
    }

    override suspend fun close() {
        closed = true
        inbound.close()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AgentSessionRestorationTest {
    private val fileSystem = mockk<FileSystem>()
    private val files = mutableMapOf<String, String>()
    private val history = AgentHistoryStore(fileSystem, "/project")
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
        coEvery { fileSystem.listDirectory(any()) } answers {
            val directory = firstArg<String>()
            Result.success(
                files.keys.filter { it.startsWith("$directory/") }.map { path ->
                    FileEntry(path.substringAfterLast('/'), path, false, true, false, 0, 0, false)
                },
            )
        }
        coEvery { fileSystem.delete(any()) } answers {
            files.remove(firstArg())
            Result.success(Unit)
        }
    }

    @AfterTest
    fun tearDown() {
        viewModels.forEach { it.dispose() }
        mainDispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    private val historyWithDelete = """{"list":{},"delete":{}}"""

    @Test
    fun kimiMergesTerminalAndAcpResultsForThisCheckoutAndFallsBackOnCliFailure() =
        runTest {
            val processes = mockk<ProcessExecutor>()
            val command = slot<ProcessConfig>()
            val output =
                """
                [
                  {"id":"old-session","workDir":"/project","title":"Duplicate"},
                  {"id":"terminal","workDir":"/project","title":"Terminal question","updatedAt":123},
                  {"id":"untitled","workDir":"/project","metadata":{}},
                  {"id":"outside","workDir":"/project-other"},
                  {"id":"hidden","workDir":"/project","archived":true}
                ]
                """.trimIndent()
            coEvery { processes.executeRaw(capture(command)) } returns Result.success(ProcessResult(0, output, ""))
            val transport = RestoringAgentTransport(historyCapabilities = historyWithDelete)
            val launch = AgentLaunch("kimi", "Kimi", listOf("/bin/kimi", "acp"))
            val vm =
                AgentSessionViewModel(
                    "/project",
                    fileSystem,
                    discoverAgents = { listOf(launch) },
                    discoverCatalog = { emptyList() },
                    transportFactory = { transport },
                    historyProcesses = processes,
                ).also { viewModels += it }

            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            assertFalse(command.isCaptured)
            vm.dispatch(AgentIntent.BrowseExternal("kimi"))
            runCurrent()
            assertEquals(
                listOf("/bin/kimi", "session", "list", "--cwd", "/project", "--json"),
                command.captured.command,
            )
            val combined = requireNotNull(vm.state.value.externalHistory)
            assertFalse(combined.cliUnavailable)
            assertEquals(listOf("old-session", "terminal", "untitled"), combined.rows.map { it.id })
            assertEquals("External", combined.rows.first().title)
            assertEquals("Terminal question", combined.rows[1].title)
            coEvery { processes.executeRaw(any()) } returns Result.success(ProcessResult(1, "", "Unavailable"))
            vm.dispatch(AgentIntent.BrowseExternal("kimi"))
            runCurrent()
            val fallback = requireNotNull(vm.state.value.externalHistory)
            assertTrue(fallback.cliUnavailable)
            assertEquals("old-session", fallback.rows.single().id)
        }

    @Test
    fun codexSessionsAreScopedToCodex() = verifyProvider("codex", "Codex", canDelete = true)

    @Test
    fun kimiSessionsAreScopedToKimi() = verifyProvider("kimi", "Kimi", canDelete = true)

    @Test
    fun grokAllowsResumeButCannotDeleteWithoutCapability() = verifyProvider("grok", "Grok", canDelete = false)

    private fun verifyProvider(
        id: String,
        name: String,
        canDelete: Boolean,
    ) = runTest {
        val legacy = savedRecord()
        history.save(legacy)
        val agent =
            RestoringAgentTransport(historyCapabilities = if (canDelete) historyWithDelete else """{"list":{}}""")
        val vm =
            AgentSessionViewModel(
                "/project",
                fileSystem,
                discoverCatalog = { emptyList() },
                discoverAgents = { listOf(AgentLaunch(id, name, listOf(id))) },
                transportFactory = { config ->
                    assertEquals(listOf(id), config.command)
                    agent
                },
            ).also { viewModels += it }

        fun dispatch(intent: AgentIntent) {
            vm.dispatch(intent)
            runCurrent()
        }

        dispatch(AgentIntent.ShowHistory)
        dispatch(AgentIntent.BrowseExternal("claude"))
        assertTrue(agent.methods.isEmpty())
        dispatch(AgentIntent.BrowseExternal(id))
        val page = requireNotNull(vm.state.value.externalHistory)
        assertEquals(id, page.agent.id)
        assertEquals(name, page.agent.name)
        assertFalse(page.rows.single().saved)
        assertTrue(page.canLoad)
        assertEquals(canDelete, page.canDelete)
        dispatch(AgentIntent.ResumeExternal("claude", "old-session"))
        dispatch(AgentIntent.DeleteExternal("claude", "old-session"))
        assertEquals(listOf("initialize", "session/list"), agent.methods)

        dispatch(AgentIntent.ResumeExternal(id, "old-session"))
        assertEquals(SessionRestoration.Resumed, vm.state.value.restoration)
        assertEquals("Old question", transcript(vm).first())
        val local = history.list().single { it.agentId == id }
        assertEquals("old-session", local.agentSessionId)
        assertTrue(local.id != legacy.id)
        dispatch(AgentIntent.Send("Continue"))
        val prompt = agent.requests.single { it["method"]?.jsonPrimitive?.content == "session/prompt" }
        assertEquals(
            "old-session",
            prompt
                .getValue("params")
                .jsonObject
                .getValue("sessionId")
                .jsonPrimitive.content,
        )
        dispatch(AgentIntent.NewChat)
        dispatch(AgentIntent.Send("Fresh"))
        assertEquals(listOf("Fresh", "New answer"), transcript(vm))
        dispatch(AgentIntent.ShowHistory)
        dispatch(AgentIntent.BrowseExternal(id))
        assertTrue(requireNotNull(vm.state.value.externalHistory).rows.single().saved)
        dispatch(AgentIntent.DeleteExternal(id, "old-session"))
        assertEquals(canDelete, "session/delete" in agent.methods)
        val retained = history.list().single { it.id == local.id }
        assertEquals(if (canDelete) null else "old-session", retained.agentSessionId)
        assertTrue(legacy in history.list())
        assertTrue(retained.messages.isNotEmpty())
    }

    @Test
    fun externalHistoryPaginatesByCheckoutAndContinuesWithoutPromptReplay() =
        runTest {
            val agent = RestoringAgentTransport(historyCapabilities = historyWithDelete)
            val vm = viewModel(agent)
            vm.dispatch(AgentIntent.SetComposerInput("Unsent"))
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            assertTrue(agent.methods.isEmpty())
            vm.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            assertEquals(listOf("initialize", "session/list"), agent.methods)
            assertEquals(
                "/project",
                agent.requests
                    .last()
                    .getValue("params")
                    .jsonObject
                    .getValue("cwd")
                    .jsonPrimitive.content,
            )
            assertEquals(
                listOf("old-session"),
                vm.state.value.externalHistory
                    ?.rows
                    ?.map { it.id },
            )
            assertTrue(history.list().isEmpty())
            vm.dispatch(AgentIntent.BrowseExternal("claude", more = true))
            runCurrent()
            assertEquals(
                "opaque:1",
                agent.requests
                    .last()
                    .getValue("params")
                    .jsonObject
                    .getValue("cursor")
                    .jsonPrimitive.content,
            )
            assertEquals(
                listOf("old-session", "second"),
                vm.state.value.externalHistory
                    ?.rows
                    ?.map { it.id },
            )
            assertFalse(requireNotNull(vm.state.value.externalHistory).more)
            vm.dispatch(AgentIntent.ResumeExternal("claude", "old-session"))
            runCurrent()
            assertEquals(SessionRestoration.Resumed, vm.state.value.restoration)
            assertEquals(listOf("Old question", "Old answer", "Tool · Read file", "Replayed answer"), transcript(vm))
            assertEquals("old-session", history.list().single().agentSessionId)
            assertFalse(vm.state.value.historyVisible)
            assertFalse("session/prompt" in agent.methods)
            vm.dispatch(AgentIntent.Send("Continue"))
            runCurrent()
            val prompt = agent.requests.single { it["method"]?.jsonPrimitive?.content == "session/prompt" }
            assertEquals(
                "old-session",
                prompt
                    .getValue("params")
                    .jsonObject
                    .getValue("sessionId")
                    .jsonPrimitive.content,
            )
            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            assertEquals("Unsent", vm.state.value.composerInput)
            vm.dispatch(AgentIntent.Send("Fresh"))
            runCurrent()
            assertEquals(1, agent.methods.count { it == "session/new" })
            assertEquals(listOf("Fresh", "New answer"), transcript(vm))
        }

    @Test
    fun externalReplayPreservesMatchingRecordAndBlocksActiveDeletion() =
        runTest {
            history.save(savedRecord())
            val agent = RestoringAgentTransport(historyCapabilities = historyWithDelete)
            val vm = viewModel(agent)
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            vm.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            assertTrue(requireNotNull(vm.state.value.externalHistory).rows.single().saved)
            vm.dispatch(AgentIntent.ResumeExternal("claude", "old-session"))
            runCurrent()
            assertEquals("old-record", history.list().single().id)
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            vm.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            vm.dispatch(AgentIntent.DeleteExternal("claude", "old-session"))
            runCurrent()
            assertFalse("session/delete" in agent.methods)
            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            vm.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            vm.dispatch(AgentIntent.DeleteExternal("claude", "other"))
            runCurrent()
            assertFalse("session/delete" in agent.methods)
            vm.dispatch(AgentIntent.DeleteExternal("claude", "old-session"))
            runCurrent()
            assertEquals(1, agent.methods.count { it == "session/delete" })
            assertNull(history.list().single().agentSessionId)
            assertEquals(
                "Old question",
                history
                    .list()
                    .single()
                    .messages
                    .first()
                    .text,
            )
            assertTrue(requireNotNull(vm.state.value.externalHistory).rows.isEmpty())
        }

    @Test
    fun externalReplayKeepsDivergentLocalHistoryAndUnrelatedProviderRecords() =
        runTest {
            val original = savedRecord().copy(messages = listOf(AgentHistoryMessage(AgentHistoryRole.USER, "Other")))
            val unrelated = savedRecord().copy(id = "codex-record", agentId = "codex")
            history.save(original)
            history.save(unrelated)
            val agent = RestoringAgentTransport(historyCapabilities = historyWithDelete)
            val vm = viewModel(agent)
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            vm.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            vm.dispatch(AgentIntent.ResumeExternal("claude", "old-session"))
            runCurrent()
            val records = history.list()
            assertEquals(3, records.size)
            assertTrue(original in records)
            assertTrue(unrelated in records)
            val replayed = records.single { it.id == vm.state.value.activeRecordId }
            assertEquals("claude", replayed.agentId)
            assertTrue(replayed.checkpoints.isEmpty())
        }

    @Test
    fun localRemovalFailureKeepsNavigationAndNeverCallsClaude() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(historyCapabilities = historyWithDelete)
            val vm = viewModel(agent)
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            vm.dispatch(AgentIntent.SetSessionPinned(record.id, true))
            runCurrent()
            coEvery { fileSystem.delete(any()) } returns Result.failure(IllegalStateException("Read only"))
            vm.dispatch(AgentIntent.DeleteSession(record.id))
            runCurrent()
            assertTrue(vm.state.value.historyError != null)
            assertTrue(
                vm.state.value.taskNavigation.tasks
                    .getValue(record.id)
                    .pinned,
            )
            assertEquals(record, history.list().single())
            assertTrue(agent.methods.isEmpty())
        }

    @Test
    fun rejectedClaudeLoadAndDeleteLeaveDraftAndLocalRecordUntouched() =
        runTest {
            history.save(savedRecord())
            val agent =
                RestoringAgentTransport(
                    historyCapabilities = historyWithDelete,
                    rejectLoad = true,
                    rejectDelete = true,
                )
            val vm = viewModel(agent)
            vm.dispatch(AgentIntent.SetComposerInput("Keep me"))
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            vm.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            vm.dispatch(AgentIntent.ResumeExternal("claude", "old-session"))
            runCurrent()
            assertTrue(transcript(vm).isEmpty())
            assertEquals("Keep me", vm.state.value.composerInput)
            assertTrue(
                vm.state.value.externalHistory
                    ?.error != null,
            )
            vm.dispatch(AgentIntent.DeleteExternal("claude", "old-session"))
            runCurrent()
            assertTrue(
                vm.state.value.externalHistory
                    ?.error != null,
            )
            assertEquals(savedRecord(), history.list().single())
            assertEquals(
                1,
                vm.state.value.externalHistory
                    ?.rows
                    ?.size,
            )
        }

    @Test
    fun missingCapabilitiesAndCancelledReplayCannotStartOrReplaceAChat() =
        runTest {
            val unsupported = RestoringAgentTransport()
            val first = viewModel(unsupported)
            first.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            first.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            assertEquals(listOf("initialize"), unsupported.methods)
            assertTrue(
                first.state.value.externalHistory
                    ?.error != null,
            )
            val stalled = RestoringAgentTransport(historyCapabilities = """{"list":{}}""", pauseLoad = true)
            val vm = viewModel(stalled)
            vm.dispatch(AgentIntent.ShowHistory)
            runCurrent()
            vm.dispatch(AgentIntent.BrowseExternal("claude"))
            runCurrent()
            vm.dispatch(AgentIntent.DeleteExternal("claude", "old-session"))
            runCurrent()
            assertFalse("session/delete" in stalled.methods)
            vm.dispatch(AgentIntent.ResumeExternal("claude", "old-session"))
            runCurrent()
            vm.dispatch(AgentIntent.Send("Ignored"))
            vm.dispatch(AgentIntent.HideHistory)
            runCurrent()
            assertTrue(stalled.closed)
            assertFalse("session/prompt" in stalled.methods)
            assertTrue(transcript(vm).isEmpty())
            assertTrue(history.list().isEmpty())
            assertNull(vm.state.value.externalHistory)
        }

    @Test
    fun disconnectedRestoreReconnectsAndContinuesTheOriginalSessionWithoutDuplicatingReplay() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport()
            val viewModel = viewModel(agent)

            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            assertEquals(listOf("initialize", "session/load"), agent.methods)
            assertEquals(SessionRestoration.Resumed, viewModel.state.value.restoration)
            assertEquals(
                "saved-model",
                viewModel.state.value.model
                    ?.id,
            )
            assertEquals(listOf("Old question", "Old answer"), transcript(viewModel))

            viewModel.dispatch(AgentIntent.Send("Continue"))
            runCurrent()

            val prompt = agent.requests.last { it["method"]?.jsonPrimitive?.content == "session/prompt" }
            assertEquals(
                "old-session",
                prompt
                    .getValue("params")
                    .jsonObject
                    .getValue("sessionId")
                    .jsonPrimitive.content,
            )
            assertEquals(listOf("Old question", "Old answer", "Continue", "New answer"), transcript(viewModel))
            assertEquals("old-session", history.list().single().agentSessionId)
        }

    @Test
    fun connectedRestoreReusesTheAgentAndLoadsTheSavedSession() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport()
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.EnsureConnected)
            runCurrent()

            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            assertEquals(listOf("initialize", "session/new", "session/load"), agent.methods)
            assertEquals(SessionRestoration.Resumed, viewModel.state.value.restoration)
        }

    @Test
    fun unsupportedLoadKeepsTheOriginalRecordAndStartsASeparateChatOnTheNextPrompt() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(canLoad = false)
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            val outcome = assertIs<SessionRestoration.TranscriptOnly>(viewModel.state.value.restoration)
            assertTrue(outcome.reason.contains("does not support"))
            assertEquals(listOf("initialize"), agent.methods)
            assertEquals(listOf("Old question", "Old answer"), transcript(viewModel))

            viewModel.dispatch(AgentIntent.Send("Fresh question"))
            runCurrent()

            assertNull(viewModel.state.value.restoration)
            assertEquals(listOf("Fresh question", "New answer"), transcript(viewModel))
            val records = history.list()
            assertEquals(2, records.size)
            assertEquals(record, records.single { it.id == record.id })
            assertEquals("new-1", records.single { it.id != record.id }.agentSessionId)
        }

    @Test
    fun transcriptContextOmitsOlderTextAndPrivateBlocks() {
        val saved = SessionRestoration.TranscriptOnly("Unavailable", includeTranscript = true, agentId = "claude")
        val state =
            AgentUiState(
                restoration = saved,
                turns =
                    listOf(
                        Turn.User("u", "Oldest" + "a".repeat(32_000), ""),
                        Turn.Agent(
                            "a",
                            "",
                            listOf(Block.Text("1", "Hidden", thought = true), Block.Text("2", "Recent")),
                        ),
                    ),
            )
        val context = state.transcriptContext("claude")
        assertTrue("Recent" in context)
        assertFalse("Oldest" in context)
        assertFalse("Hidden" in context)
        assertEquals("", state.copy(restoration = saved.copy(includeTranscript = false)).transcriptContext("claude"))
        assertEquals("", state.transcriptContext("codex"))
    }

    @Test
    fun failedResumeCanIncludeTranscriptOnceWithoutReplacingTheOriginal() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(rejectLoad = true)
            val vm = viewModel(agent)
            vm.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            vm.dispatch(AgentIntent.SetTranscriptContext("another", true))
            runCurrent()
            assertFalse(assertIs<SessionRestoration.TranscriptOnly>(vm.state.value.restoration).includeTranscript)
            vm.dispatch(AgentIntent.SetTranscriptContext(record.id, true))
            runCurrent()
            assertEquals(listOf("initialize", "session/load"), agent.methods)
            vm.dispatch(AgentIntent.Send("Follow up"))
            runCurrent()
            vm.dispatch(AgentIntent.Send("Next turn"))
            runCurrent()
            val prompts = agent.requests.filter { it["method"]?.jsonPrimitive?.content == "session/prompt" }
            assertEquals(2, prompts.size)
            val first = prompts.first().toString()
            assertTrue(first.indexOf("Old question") >= 0)
            assertTrue(first.indexOf("Old answer") > first.indexOf("Old question"))
            assertTrue(first.indexOf("Follow up") > first.indexOf("Old answer"))
            assertFalse(prompts.last().toString().contains("Old answer"))
            assertEquals(listOf("Follow up", "New answer", "Next turn", "New answer"), transcript(vm))
            assertEquals(record, history.list().single { it.id == record.id })
        }

    @Test
    fun failedLoadShowsTheFailureAndDoesNotCreateAnUnrelatedSession() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(rejectLoad = true)
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            val outcome = assertIs<SessionRestoration.TranscriptOnly>(viewModel.state.value.restoration)
            assertTrue(outcome.reason.contains("Saved session not found"))
            assertEquals(listOf("initialize", "session/load"), agent.methods)
            assertEquals(record, history.list().single())
            assertEquals(AgentConnection.CONNECTED, viewModel.state.value.connection)
        }

    @Test
    fun reconnectFailureTakesPriorityOverTheSavedFailureEvenWithTheSameMessage() =
        runTest {
            val message = "Agent executable missing"
            val record = savedRecord().copy(status = AgentSessionStatus.FAILED, failure = message)
            history.save(record)
            val vm =
                AgentSessionViewModel("/project", fileSystem, transportFactory = { error(message) })
                    .also { viewModels += it }

            vm.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            assertIs<SessionRestoration.TranscriptOnly>(vm.state.value.restoration)
            assertEquals(AgentConnection.ERROR, vm.state.value.connection)
            assertEquals(AgentNeed(AgentNeedKind.FAILURE, message), agentNeed(vm.state.value))
            assertEquals(record, history.list().single())
        }

    @Test
    fun failedReconnectKeepsTheTranscriptAndCanBeRetriedFromHistory() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport()
            var attempts = 0
            val viewModel =
                AgentSessionViewModel("/project", fileSystem, transportFactory = {
                    if (attempts++ == 0) error("Agent executable missing")
                    agent
                }).also { viewModels += it }
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            assertIs<SessionRestoration.TranscriptOnly>(viewModel.state.value.restoration)
            assertEquals(AgentConnection.ERROR, viewModel.state.value.connection)
            assertEquals(listOf("Old question", "Old answer"), transcript(viewModel))

            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            assertEquals(SessionRestoration.Resumed, viewModel.state.value.restoration)
            assertNull(viewModel.state.value.error)
            assertEquals(2, attempts)
        }

    @Test
    fun legacyRecordWithoutASessionIdIsClearlyTranscriptOnly() =
        runTest {
            val record = savedRecord().copy(agentSessionId = null)
            history.save(record)
            val agent = RestoringAgentTransport()
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            assertIs<SessionRestoration.TranscriptOnly>(viewModel.state.value.restoration)
            assertTrue(agent.requests.isEmpty())
            assertEquals(record, history.list().single())
        }

    @Test
    fun timedOutLoadFallsBackToTranscriptOnlyAndClosesTheStalledConnection() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(pauseLoad = true)
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            assertEquals(SessionRestoration.Loading, viewModel.state.value.restoration)

            advanceTimeBy(120_001)
            runCurrent()

            assertIs<SessionRestoration.TranscriptOnly>(viewModel.state.value.restoration)
            assertEquals(AgentConnection.DISCONNECTED, viewModel.state.value.connection)
            assertTrue(agent.closed)
            assertEquals(record, history.list().single())
        }

    @Test
    fun newChatCancelsAnInProgressRestoreAndIgnoresItsLateResponse() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(pauseLoad = true)
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            assertEquals(SessionRestoration.Loading, viewModel.state.value.restoration)
            val abandonedLoadId = agent.requests.last().getValue("id")

            viewModel.dispatch(AgentIntent.NewChat)
            runCurrent()
            agent.finishLoad(abandonedLoadId)
            runCurrent()

            assertNull(viewModel.state.value.restoration)
            assertTrue(
                viewModel.state.value.turns
                    .isEmpty(),
            )
            assertNull(viewModel.state.value.model)
            viewModel.dispatch(AgentIntent.Send("New topic"))
            runCurrent()
            assertEquals(listOf("New topic", "New answer"), transcript(viewModel))
            assertEquals(record, history.list().single { it.id == record.id })
        }

    @Test
    fun selectingAnotherRecordCancelsThePreviousRestore() =
        runTest {
            val first = savedRecord()
            val second = savedRecord().copy(id = "second-record", agentSessionId = "second-session")
            history.save(first)
            history.save(second)
            val agent = RestoringAgentTransport(pauseLoad = true)
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(first.id))
            runCurrent()
            val abandonedLoadId = agent.requests.last().getValue("id")
            viewModel.dispatch(AgentIntent.RestoreSession(second.id))
            runCurrent()

            agent.finishLoad()
            runCurrent()
            agent.finishLoad(abandonedLoadId)
            runCurrent()
            viewModel.dispatch(AgentIntent.Send("Continue second"))
            runCurrent()

            val promptSession =
                agent.requests
                    .last()
                    .getValue(
                        "params",
                    ).jsonObject
                    .getValue("sessionId")
                    .jsonPrimitive.content
            assertEquals("second-session", promptSession)
            assertEquals(SessionRestoration.Resumed, viewModel.state.value.restoration)
        }

    @Test
    fun reconnectAfterAgentExitReloadsContextBeforeSendingTheNextPrompt() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val firstAgent = RestoringAgentTransport()
            val secondAgent = RestoringAgentTransport()
            val agents = ArrayDeque(listOf(firstAgent, secondAgent))
            val viewModel =
                AgentSessionViewModel("/project", fileSystem, transportFactory = { agents.removeFirst() })
                    .also { viewModels += it }
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            firstAgent.inbound.close()
            runCurrent()

            viewModel.dispatch(AgentIntent.Send("Continue after reconnect"))
            runCurrent()

            assertEquals(listOf("initialize", "session/load", "session/prompt"), secondAgent.methods)
            assertEquals(SessionRestoration.Resumed, viewModel.state.value.restoration)
            assertEquals(
                listOf("Old question", "Old answer", "Continue after reconnect", "New answer"),
                transcript(viewModel),
            )
        }

    @Test
    fun failedReloadAfterAgentExitPreservesTheDraftAndExplainsTheFallbackBeforeSending() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val firstAgent = RestoringAgentTransport()
            val secondAgent = RestoringAgentTransport(canLoad = false)
            val agents = ArrayDeque(listOf(firstAgent, secondAgent))
            val viewModel =
                AgentSessionViewModel("/project", fileSystem, transportFactory = { agents.removeFirst() })
                    .also { viewModels += it }
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            firstAgent.inbound.close()
            runCurrent()

            viewModel.dispatch(AgentIntent.SetComposerInput("Keep this draft"))
            viewModel.dispatch(AgentIntent.Send("Keep this draft"))
            runCurrent()

            assertIs<SessionRestoration.TranscriptOnly>(viewModel.state.value.restoration)
            assertEquals("Keep this draft", viewModel.state.value.composerInput)
            assertEquals(listOf("initialize"), secondAgent.methods)
            assertEquals(listOf("Old question", "Old answer"), transcript(viewModel))

            viewModel.dispatch(AgentIntent.Send("Keep this draft"))
            runCurrent()
            assertEquals(listOf("Keep this draft", "New answer"), transcript(viewModel))
            assertEquals(record, history.list().single { it.id == record.id })
        }

    @Test
    fun deletingTheSelectedRecordCancelsItsRestoreAndIgnoresTheLateResponse() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(pauseLoad = true)
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            val abandonedLoadId = agent.requests.last().getValue("id")

            viewModel.dispatch(AgentIntent.DeleteSession(record.id))
            runCurrent()
            agent.finishLoad(abandonedLoadId)
            runCurrent()

            assertTrue(
                viewModel.state.value.turns
                    .isEmpty(),
            )
            assertNull(viewModel.state.value.restoration)
            assertTrue(history.list().isEmpty())
        }

    @Test
    fun sendIsIgnoredWhileHistoryIsLoading() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val agent = RestoringAgentTransport(pauseLoad = true)
            val viewModel = viewModel(agent)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            viewModel.dispatch(AgentIntent.SetComposerInput("Keep this draft"))
            viewModel.dispatch(AgentIntent.Send("Keep this draft"))
            runCurrent()

            assertFalse(agent.methods.contains("session/prompt"))
            assertEquals("Keep this draft", viewModel.state.value.composerInput)
            agent.finishLoad()
            runCurrent()
            assertEquals(SessionRestoration.Resumed, viewModel.state.value.restoration)
        }

    @Test
    fun switchingTasksKeepsSeparateDraftsAndSelectionContextAcrossRestart() =
        runTest {
            val first = savedRecord()
            val second = first.copy(id = "second", agentSessionId = "second-session")
            history.save(first)
            history.save(second)
            val viewModel = viewModel(RestoringAgentTransport())
            viewModel.dispatch(AgentIntent.SetComposerInput("New task draft"))
            runCurrent()
            viewModel.dispatch(AgentIntent.RestoreSession(first.id))
            runCurrent()
            assertEquals("", viewModel.state.value.composerInput)
            viewModel.dispatch(AgentIntent.SetComposerInput("First task draft"))
            viewModel.dispatch(AgentIntent.AttachCurrentSelection)
            runCurrent()
            viewModel.dispatch(AgentIntent.RestoreSession(second.id))
            runCurrent()
            assertEquals("", viewModel.state.value.composerInput)
            assertTrue(
                viewModel.state.value.composerAttachments
                    .isEmpty(),
            )
            viewModel.dispatch(AgentIntent.SetComposerInput("Second task draft"))
            runCurrent()
            viewModel.dispatch(AgentIntent.RestoreSession(first.id))
            runCurrent()
            assertEquals("First task draft", viewModel.state.value.composerInput)
            assertEquals(
                "/project/Main.kt",
                viewModel.state.value.composerAttachments
                    .single()
                    .path,
            )
            viewModel.shutdown()

            val restarted = viewModel(RestoringAgentTransport())
            runCurrent()
            assertEquals("First task draft", restarted.state.value.composerInput)
            assertEquals(SessionRestoration.Pending, restarted.state.value.restoration)
            restarted.dispatch(AgentIntent.RestoreSession(second.id))
            runCurrent()
            assertEquals("Second task draft", restarted.state.value.composerInput)
            restarted.dispatch(AgentIntent.RestoreSession(first.id))
            runCurrent()
            assertEquals("First task draft", restarted.state.value.composerInput)
            assertEquals(
                "/project/Main.kt",
                restarted.state.value.composerAttachments
                    .single()
                    .path,
            )
            restarted.dispatch(AgentIntent.NewChat)
            runCurrent()
            assertEquals("New task draft", restarted.state.value.composerInput)
        }

    @Test
    fun pinAndArchiveSurviveTranscriptUpdatesAndDeletionRemovesNavigation() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val viewModel = viewModel(RestoringAgentTransport())
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            viewModel.dispatch(AgentIntent.SetSessionPinned(record.id, true))
            viewModel.dispatch(AgentIntent.SetSessionArchived(record.id, true))
            runCurrent()
            assertEquals(record.id, viewModel.state.value.activeRecordId)
            assertEquals(SessionRestoration.Resumed, viewModel.state.value.restoration)
            viewModel.dispatch(AgentIntent.Send("Continue this archived task"))
            runCurrent()
            val navigation = AgentNavigationStore(fileSystem, "/project").load()
            assertTrue(navigation.tasks.getValue(record.id).pinned)
            assertTrue(navigation.tasks.getValue(record.id).archived)
            assertTrue(
                history
                    .list()
                    .single()
                    .messages
                    .any { it.text == "Continue this archived task" },
            )
            viewModel.dispatch(AgentIntent.DeleteSession(record.id))
            runCurrent()
            assertFalse(AgentNavigationStore(fileSystem, "/project").load().tasks.containsKey(record.id))
        }

    @Test
    fun submittedDraftDoesNotReappearInNewChatOrOriginalTranscript() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val viewModel = viewModel(RestoringAgentTransport(canLoad = false))
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            viewModel.dispatch(AgentIntent.SetComposerInput("A fresh continuation"))
            runCurrent()
            viewModel.dispatch(AgentIntent.Send("A fresh continuation"))
            runCurrent()
            assertEquals("", viewModel.state.value.composerInput)
            viewModel.dispatch(AgentIntent.NewChat)
            runCurrent()
            assertEquals("", viewModel.state.value.composerInput)
            viewModel.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            assertEquals("", viewModel.state.value.composerInput)
            assertEquals(record, history.list().single { it.id == record.id })
        }

    @Test
    fun textTypedDuringInitialConnectionMovesToTheNewConversation() =
        runTest {
            val ready = CompletableDeferred<Unit>()
            val agent = RestoringAgentTransport()
            val viewModel =
                AgentSessionViewModel("/project", fileSystem, transportFactory = {
                    ready.await()
                    agent
                }).also { viewModels += it }
            viewModel.dispatch(AgentIntent.Send("First question"))
            runCurrent()
            viewModel.dispatch(AgentIntent.SetComposerInput("Follow up draft"))
            runCurrent()
            ready.complete(Unit)
            runCurrent()
            val id = viewModel.state.value.activeRecordId!!
            assertEquals("Follow up draft", viewModel.state.value.composerInput)
            assertEquals(
                "Follow up draft",
                viewModel.state.value.taskNavigation.tasks
                    .getValue(id)
                    .draft.text,
            )
            viewModel.dispatch(AgentIntent.NewChat)
            runCurrent()
            assertEquals("", viewModel.state.value.composerInput)
            viewModel.dispatch(AgentIntent.RestoreSession(id))
            runCurrent()
            assertEquals("Follow up draft", viewModel.state.value.composerInput)
        }

    @Test
    fun editingAnUnsentDraftIsSavedWithoutNeedingTaskSwitchOrShutdown() =
        runTest {
            val viewModel = viewModel(RestoringAgentTransport())
            viewModel.dispatch(AgentIntent.SetComposerInput("Persist while typing"))
            advanceUntilIdle()
            assertEquals("Persist while typing", AgentNavigationStore(fileSystem, "/project").load().newChatDraft.text)
        }

    @Test
    fun taskReadingPositionAndReverseDraftSelectionSurviveRestartAndIgnoreLateDeletedUpdates() =
        runTest {
            val first = savedRecord()
            val second = first.copy(id = "second", agentSessionId = "second-session")
            history.save(first)
            history.save(second)
            val vm = viewModel(RestoringAgentTransport())
            vm.dispatch(AgentIntent.RestoreSession(first.id))
            runCurrent()
            vm.dispatch(AgentIntent.SetComposerInput("alpha beta", 10, 6))
            val view = AgentConversationView("message", 3, 24, false)
            vm.dispatch(AgentIntent.SaveConversationView(first.id, view))
            runCurrent()
            vm.dispatch(AgentIntent.RestoreSession(second.id))
            runCurrent()
            vm.dispatch(AgentIntent.SetComposerInput("alpha beta", 0, 0))
            runCurrent()
            vm.shutdown()
            val restarted = viewModel(RestoringAgentTransport())
            restarted.dispatch(AgentIntent.RestoreSession(first.id))
            runCurrent()
            assertEquals(TextRange(10, 6), restarted.state.value.composerSelection)
            assertEquals(
                view,
                restarted.state.value.taskNavigation.tasks
                    .getValue(first.id)
                    .view,
            )
            restarted.dispatch(AgentIntent.RestoreSession(second.id))
            runCurrent()
            assertEquals(TextRange(0), restarted.state.value.composerSelection)
            restarted.dispatch(AgentIntent.DeleteSession(first.id))
            runCurrent()
            restarted.dispatch(AgentIntent.SaveConversationView(first.id, view))
            runCurrent()
            assertFalse(
                restarted.state.value.taskNavigation.tasks
                    .containsKey(first.id),
            )
        }

    @Test
    fun delayedHistoryAndExplicitResumeStayQuietUntilTheSameFailureHappensAgain() =
        runTest {
            val record = savedRecord().copy(status = AgentSessionStatus.FAILED, failure = "Model unavailable")
            history.save(record)
            AgentNavigationStore(fileSystem, "/project").save(AgentNavigationState(selectedRecordId = record.id))
            // Let the tracker observe the empty session before the selected transcript arrives.
            val ready = CompletableDeferred<Unit>()
            coEvery { fileSystem.readText("/project/.jetaprog/agent-navigation.json", any()) } coAnswers {
                ready.await()
                Result.success(files.getValue(firstArg()))
            }
            val agent = RestoringAgentTransport(rejectPrompt = true)
            val vm = viewModel(agent)
            val notifications = NotificationCenter()
            val tracker =
                AgentAttentionTracker(
                    sessions = MutableStateFlow(listOf(AgentAttentionSession("/project", "Main", vm.state))),
                    notifications = notifications,
                    show = { _, _ -> },
                    scope = backgroundScope,
                )
            val news = mutableListOf<String>()
            backgroundScope.launch { tracker.news.collect { news += it } }
            runCurrent()
            ready.complete(Unit)
            runCurrent()

            assertEquals(SessionRestoration.Pending, vm.state.value.restoration)
            assertTrue(agent.methods.isEmpty())
            assertEquals(record.failure, vm.state.value.error)
            assertTrue(notifications.notifications.value.isEmpty())
            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(news.isEmpty())

            vm.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            assertEquals(SessionRestoration.Resumed, vm.state.value.restoration)
            assertEquals(record.failure, vm.state.value.error)
            assertEquals(record, history.list().single())
            assertTrue(notifications.notifications.value.isEmpty())
            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(news.isEmpty())

            vm.dispatch(AgentIntent.Send("Retry"))
            runCurrent()
            assertEquals(listOf("initialize", "session/load", "session/prompt"), agent.methods)
            assertEquals(
                record.failure,
                notifications.notifications.value
                    .single()
                    .message,
            )
            assertEquals(AgentUnseen(listOf("/project"), needsDecision = true), tracker.unseen.value)
            assertEquals(listOf("/project"), news)
            tracker.close()
        }

    @Test
    fun reopeningSelectedConversationIsLocalUntilExplicitResumeAndNeverReplaysPrompts() =
        runTest {
            val record = savedRecord().copy(goal = AgentGoal("Finish the task", AgentGoalStatus.PAUSED))
            history.save(record)
            val view = AgentConversationView("old-user", 1, 23, false)
            AgentNavigationStore(fileSystem, "/project").save(
                AgentNavigationState(
                    tasks =
                        mapOf(
                            record.id to
                                AgentTaskNavigation(
                                    draft = AgentDraft("Keep draft", selectionStart = 7, selectionEnd = 2),
                                    view = view,
                                ),
                        ),
                    selectedRecordId = record.id,
                ),
            )
            val agent = RestoringAgentTransport()
            val vm = viewModel(agent)
            runCurrent()
            assertEquals(record.id, vm.state.value.activeRecordId)
            assertEquals(SessionRestoration.Pending, vm.state.value.restoration)
            assertEquals(listOf("Old question", "Old answer"), transcript(vm))
            assertEquals("Keep draft", vm.state.value.composerInput)
            assertEquals(TextRange(7, 2), vm.state.value.composerSelection)
            assertEquals(
                view,
                vm.state.value.taskNavigation.tasks
                    .getValue(record.id)
                    .view,
            )
            vm.dispatch(AgentIntent.ResumeGoal)
            vm.dispatch(AgentIntent.EnsureConnected)
            vm.dispatch(AgentIntent.Send("Keep draft"))
            runCurrent()
            assertTrue(agent.methods.isEmpty())
            assertEquals(
                AgentGoalStatus.PAUSED,
                vm.state.value.goal
                    ?.status,
            )
            assertEquals("Keep draft", vm.state.value.composerInput)
            vm.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            assertEquals(listOf("initialize", "session/load"), agent.methods)
            assertEquals(SessionRestoration.Resumed, vm.state.value.restoration)
            assertEquals("Keep draft", vm.state.value.composerInput)
            assertEquals(record, history.list().single())
        }

    @Test
    fun missingSelectedConversationFallsBackToNewDraftWithoutStartingAnAgent() =
        runTest {
            AgentNavigationStore(fileSystem, "/project").save(
                AgentNavigationState(newChatDraft = AgentDraft("New draft"), selectedRecordId = "missing"),
            )
            val agent = RestoringAgentTransport()
            val vm = viewModel(agent)
            runCurrent()
            assertNull(vm.state.value.activeRecordId)
            assertEquals("New draft", vm.state.value.composerInput)
            assertTrue(
                vm.state.value.agentNotice!!
                    .contains("unavailable"),
            )
            assertTrue(agent.methods.isEmpty())
        }

    @Test
    fun newChatSelectionSurvivesRestartAndDeletingSelectedHistoryDoesNotResurrectIt() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val vm = viewModel(RestoringAgentTransport())
            vm.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            vm.dispatch(AgentIntent.SetComposerInput("Unsent new task"))
            runCurrent()
            vm.shutdown()
            val restarted = viewModel(RestoringAgentTransport())
            runCurrent()
            assertNull(restarted.state.value.activeRecordId)
            assertEquals("Unsent new task", restarted.state.value.composerInput)
            restarted.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            restarted.dispatch(AgentIntent.DeleteSession(record.id))
            runCurrent()
            restarted.shutdown()
            val afterDelete = viewModel(RestoringAgentTransport())
            runCurrent()
            assertNull(afterDelete.state.value.activeRecordId)
            assertTrue(history.list().isEmpty())
            assertNull(AgentNavigationStore(fileSystem, "/project").load().selectedRecordId)
        }

    @Test
    fun resumedLegacyConversationNeverReusesSavedMessageIdsAcrossRestarts() =
        runTest {
            val record =
                savedRecord().copy(
                    messages =
                        listOf(
                            AgentHistoryMessage(AgentHistoryRole.USER, "First question", "usr-0"),
                            AgentHistoryMessage(AgentHistoryRole.USER, "Second question", "usr-1"),
                            AgentHistoryMessage(AgentHistoryRole.AGENT, "Old answer", "agt-2"),
                        ),
                )
            history.save(record)
            repeat(2) { restart ->
                val vm = viewModel(RestoringAgentTransport())
                vm.dispatch(AgentIntent.RestoreSession(record.id))
                runCurrent()
                vm.dispatch(AgentIntent.Send("Continue $restart"))
                runCurrent()
                val ids =
                    vm.state.value.turns
                        .map { it.id }
                assertEquals(ids.size, ids.toSet().size)
                assertEquals("usr-0", ids.first())
                assertEquals("usr-1", ids[1])
                assertTrue(transcript(vm).contains("Continue $restart"))
                vm.shutdown()
            }
            val persisted =
                history
                    .list()
                    .single()
                    .messages
                    .filter { it.role == AgentHistoryRole.USER }
                    .map { it.id }
            assertEquals(persisted.size, persisted.toSet().size)
        }

    @Test
    fun duplicateSavedIdsAreRepairedWithoutLosingMessagesAndStayStableOnReopen() =
        runTest {
            val messages =
                listOf(
                    AgentHistoryMessage(AgentHistoryRole.USER, "First question", "usr-1"),
                    AgentHistoryMessage(AgentHistoryRole.AGENT, "First answer", "usr-1"),
                    AgentHistoryMessage(AgentHistoryRole.USER, "Second question", "usr-1"),
                    AgentHistoryMessage(AgentHistoryRole.USER, "Reserved fallback", "restored-old-record-2"),
                    AgentHistoryMessage(AgentHistoryRole.AGENT, "Legacy without id"),
                )
            val record = savedRecord().copy(messages = messages)
            history.save(record)
            val first = viewModel(RestoringAgentTransport())
            first.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            assertEquals(messages.map { it.text }, transcript(first))
            val ids =
                first.state.value.turns
                    .map { it.id }
            assertEquals(ids.size, ids.toSet().size)
            assertEquals("usr-1", ids.first())
            assertEquals("restored-old-record-2", ids[3])
            val second = viewModel(RestoringAgentTransport())
            second.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()
            assertEquals(
                ids,
                second.state.value.turns
                    .map { it.id },
            )
        }

    @Test
    fun mcpForwardingUsesFreshApprovedSettingsOnBothRequests() =
        runTest {
            val record = savedRecord()
            history.save(record)
            val local = McpServerConfig(name = "local", command = "helper", args = listOf("two words", ""))
            val remote =
                McpServerConfig(
                    name = "remote",
                    command = "",
                    url = "https://example.org/mcp",
                    transport = McpTransport.HTTP,
                    tokenVariable = "TEST",
                )
            var configs = mapOf("local" to local, "remote" to remote, "off" to local.copy(enabled = false))
            var credential = "first"
            val servers = McpConnections({ configs }, { credential })
            assertTrue(servers.resolve(true).isEmpty())
            configs.forEach { (id, config) -> servers.approve(id, config, true) }
            assertEquals(listOf("local"), servers.resolve(false).map { it.name })
            val agent = RestoringAgentTransport(http = true)
            val vm = viewModel(agent, servers)
            vm.dispatch(AgentIntent.EnsureConnected)
            runCurrent()
            credential = "second"
            configs = configs + ("local" to local.copy(command = "changed"))
            vm.dispatch(AgentIntent.RestoreSession(record.id))
            runCurrent()

            fun entries(method: String) =
                agent.requests
                    .single { it["method"]?.jsonPrimitive?.content == method }
                    .getValue("params")
                    .jsonObject
                    .getValue("mcpServers")
                    .jsonArray
                    .map { it.jsonObject }
            val created = entries("session/new")
            assertEquals(
                listOf("jetaprog", "local", "remote"),
                created.map { it.getValue("name").jsonPrimitive.content },
            )
            assertEquals(local.args, created[1].getValue("args").jsonArray.map { it.jsonPrimitive.content })
            assertTrue(created.last().toString().contains("Bearer first"))
            val restored = entries("session/load")
            assertEquals(listOf("jetaprog", "remote"), restored.map { it.getValue("name").jsonPrimitive.content })
            assertTrue(restored.last().toString().contains("Bearer second"))
            servers.approve("remote", remote, false)
            assertTrue(servers.resolve(true).isEmpty())
        }

    private fun viewModel(
        agent: RestoringAgentTransport,
        servers: McpConnections? = null,
    ): AgentSessionViewModel =
        AgentSessionViewModel(
            "/project",
            fileSystem,
            transportFactory = { agent },
            mcpConnections = servers,
            ideMcpEndpoint = { IdeMcpEndpoint("http://127.0.0.1:1234/mcp", "session") },
            editorContext = { EditorSnippet("Main.kt", "/project/Main.kt", "val savedSelection = 1") },
        ).also { viewModels += it }

    private fun savedRecord(): AgentSessionRecord =
        AgentSessionRecord(
            id = "old-record",
            projectPath = "/project",
            agentSessionId = "old-session",
            messages =
                listOf(
                    AgentHistoryMessage(AgentHistoryRole.USER, "Old question"),
                    AgentHistoryMessage(AgentHistoryRole.AGENT, "Old answer"),
                ),
        )

    private fun transcript(viewModel: AgentSessionViewModel): List<String> =
        viewModel.state.value.turns.flatMap { turn ->
            when (turn) {
                is Turn.User -> listOf(turn.text)
                is Turn.Agent -> turn.blocks.filterIsInstance<Block.Text>().map { it.text }
            }
        }
}
