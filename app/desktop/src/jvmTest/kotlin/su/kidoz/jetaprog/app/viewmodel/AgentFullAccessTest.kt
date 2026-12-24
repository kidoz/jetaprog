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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.PermissionOption
import su.kidoz.jetaprog.acp.protocol.PermissionOptionKind
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall
import su.kidoz.jetaprog.acp.protocol.ReadTextFileRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.ToolKind
import su.kidoz.jetaprog.acp.protocol.WriteTextFileRequest
import su.kidoz.jetaprog.app.agent.AgentBackend
import su.kidoz.jetaprog.app.agent.AgentChoice
import su.kidoz.jetaprog.app.agent.AgentLaunch
import su.kidoz.jetaprog.app.agent.CODEX_AGENT_ID
import su.kidoz.jetaprog.app.agent.FULL_ACCESS_IDE_ONLY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FullAccessScriptedTransport(
    private val newSessionResult: String = """{"sessionId":"s1"}""",
) : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val release = CompletableDeferred<Unit>()
    val setModeCalls = mutableListOf<String>()
    val setBooleanCalls = mutableListOf<Pair<String, Boolean>>()
    override val incoming: Flow<String> = inbound.receiveAsFlow()

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                reply(request, """{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}""")
            }

            "session/new" -> {
                reply(request, newSessionResult)
            }

            "session/set_mode" -> {
                val modeId =
                    request
                        .getValue("params")
                        .jsonObject
                        .getValue("modeId")
                        .jsonPrimitive.content
                setModeCalls += modeId
                reply(request, "{}")
            }

            "session/set_config_option" -> {
                val params = request.getValue("params").jsonObject
                val configId = params.getValue("configId").jsonPrimitive.content
                val value = params.getValue("value").jsonPrimitive
                val boolVal = value.booleanOrNull
                if (boolVal != null) {
                    setBooleanCalls += configId to boolVal
                    reply(
                        request,
                        """{"configOptions":[{"id":"$configId","name":"Brave mode","type":"boolean","currentValue":$boolVal}]}""",
                    )
                } else {
                    setModeCalls += value.content
                    reply(
                        request,
                        """{"configOptions":[{"id":"$configId","name":"Mode","category":"mode","type":"select","currentValue":"${value.content}","options":[{"value":"auto","name":"Auto"},{"value":"agent-full-access","name":"Agent (full access)"}]}]}""",
                    )
                }
            }

            "session/prompt" -> {
                release.await()
                reply(request, """{"stopReason":"end_turn"}""")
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
        inbound.close()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AgentFullAccessTest {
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
    fun fullAccessAutoApprovesUnknownKindsAndDirectFileCallbacksWhileKeepingGuards() =
        runTest {
            val path = "/proj/src/Main.kt"
            files[path] = "old"
            var dirty = true
            val transport = FullAccessScriptedTransport()
            val viewModel = streamingViewModel(transport = transport, isEditorDirty = { dirty })
            viewModel.dispatch(AgentIntent.SetPermission(PermissionKind.READ, PermissionPolicy.NEVER))
            viewModel.dispatch(AgentIntent.SetPermission(PermissionKind.EDIT, PermissionPolicy.NEVER))
            viewModel.dispatch(AgentIntent.SetPermission(PermissionKind.RUN, PermissionPolicy.NEVER))
            viewModel.dispatch(AgentIntent.SetFullAccess(true))
            runCurrent()

            assertTrue(viewModel.state.value.fullAccess)
            assertTrue(viewModel.state.value.effectiveFullAccess)
            assertEquals(FULL_ACCESS_IDE_ONLY_NOTICE, viewModel.state.value.agentNotice)

            val fetchResponse =
                viewModel.requestPermission(
                    RequestPermissionRequest(
                        sessionId = "s1",
                        toolCall = PermissionToolCall("fetch-1", title = "Fetch URL", kind = ToolKind.FETCH),
                        options =
                            listOf(
                                PermissionOption("once", "Allow once", PermissionOptionKind.ALLOW_ONCE),
                                PermissionOption("reject", "Deny", PermissionOptionKind.REJECT_ONCE),
                            ),
                    ),
                )
            assertEquals(PermissionOutcome.Selected("once"), fetchResponse.outcome)

            val otherResponse =
                viewModel.requestPermission(
                    RequestPermissionRequest(
                        sessionId = "s1",
                        toolCall = PermissionToolCall("mcp-1", title = "Custom MCP tool", kind = ToolKind.OTHER),
                        options =
                            listOf(
                                PermissionOption("always", "Allow always", PermissionOptionKind.ALLOW_ALWAYS),
                                PermissionOption("reject", "Deny", PermissionOptionKind.REJECT_ONCE),
                            ),
                    ),
                )
            assertEquals(PermissionOutcome.Selected("always"), otherResponse.outcome)

            assertEquals("old", viewModel.readTextFile(ReadTextFileRequest("s1", path)).content)

            // Dirty editor protection remains active under Full Access.
            assertFailsWith<AcpRequestException> {
                viewModel.writeTextFile(WriteTextFileRequest("s1", path, "clobber"))
            }
            assertEquals("old", files[path])

            // Workspace pathGuard remains active under Full Access.
            assertFailsWith<AcpRequestException> {
                viewModel.writeTextFile(WriteTextFileRequest("s1", "/outside/secret.txt", "nope"))
            }

            // Clean workspace write proceeds without prompting even though EDIT=NEVER.
            dirty = false
            viewModel.writeTextFile(WriteTextFileRequest("s1", path, "updated"))
            assertEquals("updated", files[path])
            assertTrue(approvalIds(viewModel).isEmpty())

            // Disabling clears the IDE-only notice.
            viewModel.dispatch(AgentIntent.SetFullAccess(false))
            runCurrent()
            assertFalse(viewModel.state.value.fullAccess)
            assertNull(viewModel.state.value.agentNotice)
        }

    @Test
    fun planModePausesFullAccessAutoApproval() =
        runTest {
            val transport =
                FullAccessScriptedTransport(
                    newSessionResult =
                        """{"sessionId":"s1","modes":{"currentModeId":"plan","availableModes":[{"id":"plan","name":"Plan"},{"id":"bypassPermissions","name":"Bypass"}]}}""",
                )
            val viewModel = streamingViewModel(transport = transport)
            viewModel.dispatch(AgentIntent.SetFullAccess(true))
            runCurrent()

            assertTrue(viewModel.state.value.fullAccess)
            assertFalse(viewModel.state.value.effectiveFullAccess)
            assertTrue(transport.setModeCalls.isEmpty())

            val pending =
                async {
                    viewModel.requestPermission(
                        RequestPermissionRequest(
                            sessionId = "s1",
                            toolCall = PermissionToolCall("switch-1", title = "Exit plan mode", kind = ToolKind.OTHER),
                            options =
                                listOf(
                                    PermissionOption("allow", "Approve", PermissionOptionKind.ALLOW_ONCE),
                                    PermissionOption("reject", "Stay in plan", PermissionOptionKind.REJECT_ONCE),
                                ),
                        ),
                    )
                }
            runCurrent()
            assertEquals(listOf("switch-1"), approvalIds(viewModel))
            assertFalse(pending.isCompleted)

            viewModel.dispatch(AgentIntent.SelectApproval("switch-1", "reject"))
            runCurrent()
            assertEquals(PermissionOutcome.Selected("reject"), pending.await().outcome)
        }

    @Test
    fun codexCollaborationPlanModePausesFullAccess() =
        runTest {
            val transport =
                FullAccessScriptedTransport(
                    newSessionResult =
                        """{"sessionId":"s1","configOptions":[{"id":"mode","name":"Mode","category":"mode","type":"select","currentValue":"agent","options":[{"value":"agent","name":"Auto review"},{"value":"agent-full-access","name":"Full access"}]},{"id":"collaboration_mode","name":"Collaboration mode","category":"collaboration_mode","type":"select","currentValue":"plan","options":[{"value":"default","name":"Default"},{"value":"plan","name":"Plan"}]}]}""",
                )
            val codex = AgentLaunch(CODEX_AGENT_ID, "Codex", listOf("codex"), backend = AgentBackend.CODEX_APP_SERVER)
            val viewModel =
                AgentSessionViewModel(
                    projectPath = "/proj",
                    fileSystem = fileSystem,
                    transportFactory = { transport },
                    agentChoice = AgentChoice(codex),
                    discoverAgents = { listOf(codex) },
                ).also { viewModels += it }
            viewModel.dispatch(AgentIntent.EnsureConnected)
            runCurrent()
            viewModel.dispatch(AgentIntent.Send("Plan it"))
            runCurrent()
            viewModel.dispatch(AgentIntent.SetFullAccess(true))
            runCurrent()

            assertTrue(viewModel.state.value.fullAccess)
            assertFalse(viewModel.state.value.effectiveFullAccess)
            assertTrue(transport.setModeCalls.isEmpty())
        }

    @Test
    fun fullAccessBridgesLegacySessionModeAndRestoresOnDisable() =
        runTest {
            val transport =
                FullAccessScriptedTransport(
                    newSessionResult =
                        """{"sessionId":"s1","modes":{"currentModeId":"default","availableModes":[{"id":"default","name":"Default"},{"id":"bypassPermissions","name":"Bypass Permissions"}]}}""",
                )
            val viewModel = streamingViewModel(transport = transport)
            viewModel.dispatch(AgentIntent.SetFullAccess(true))
            runCurrent()

            assertEquals(listOf("bypassPermissions"), transport.setModeCalls)
            assertEquals(
                "bypassPermissions",
                viewModel.state.value.mode
                    ?.id,
            )
            assertNull(viewModel.state.value.agentNotice)

            viewModel.dispatch(AgentIntent.SetFullAccess(false))
            runCurrent()

            assertEquals(listOf("bypassPermissions", "default"), transport.setModeCalls)
            assertEquals(
                "default",
                viewModel.state.value.mode
                    ?.id,
            )
        }

    @Test
    fun fullAccessEnabledBeforeConnectBridgesCodexConfigOptionOnSessionNew() =
        runTest {
            val transport =
                FullAccessScriptedTransport(
                    newSessionResult =
                        """{"sessionId":"s1","configOptions":[{"id":"mode","name":"Mode","category":"mode","type":"select","currentValue":"auto","options":[{"value":"auto","name":"Auto"},{"value":"agent-full-access","name":"Agent (full access)"}]}]}""",
                )
            val codex = AgentLaunch(CODEX_AGENT_ID, "Codex", listOf("codex"), backend = AgentBackend.CODEX_APP_SERVER)
            val viewModel =
                AgentSessionViewModel(
                    projectPath = "/proj",
                    fileSystem = fileSystem,
                    transportFactory = { transport },
                    agentChoice = AgentChoice(codex),
                    discoverAgents = { listOf(codex) },
                ).also { viewModels += it }

            viewModel.dispatch(AgentIntent.SetFullAccess(true))
            runCurrent()
            viewModel.dispatch(AgentIntent.Send("Run build"))
            runCurrent()

            assertEquals(listOf("agent-full-access"), transport.setModeCalls)
            assertEquals(
                "agent-full-access",
                viewModel.state.value.mode
                    ?.id,
            )
        }

    @Test
    fun fullAccessBridgesBooleanConfigOptionAndRestoresOnDisable() =
        runTest {
            val transport =
                FullAccessScriptedTransport(
                    newSessionResult =
                        """{"sessionId":"s1","configOptions":[{"id":"brave_mode","name":"Brave mode","type":"boolean","currentValue":false}]}""",
                )
            val viewModel = streamingViewModel(transport = transport)
            viewModel.dispatch(AgentIntent.SetFullAccess(true))
            runCurrent()

            assertEquals(listOf("brave_mode" to true), transport.setBooleanCalls)
            assertNull(viewModel.state.value.agentNotice)

            viewModel.dispatch(AgentIntent.SetFullAccess(false))
            runCurrent()

            assertEquals(listOf("brave_mode" to true, "brave_mode" to false), transport.setBooleanCalls)
        }

    private fun TestScope.streamingViewModel(
        transport: FullAccessScriptedTransport = FullAccessScriptedTransport(),
        isEditorDirty: (String) -> Boolean = { false },
    ): AgentSessionViewModel {
        val viewModel =
            AgentSessionViewModel(
                projectPath = "/proj",
                fileSystem = fileSystem,
                transportFactory = { transport },
                isEditorDirty = isEditorDirty,
            ).also { viewModels += it }
        viewModel.dispatch(AgentIntent.EnsureConnected)
        runCurrent()
        viewModel.dispatch(AgentIntent.Send("Start"))
        runCurrent()
        assertTrue(viewModel.state.value.isStreaming)
        return viewModel
    }

    private fun approvalIds(viewModel: AgentSessionViewModel): List<String> =
        viewModel.state.value.turns
            .filterIsInstance<Turn.Agent>()
            .flatMap { it.blocks }
            .filterIsInstance<Block.Approval>()
            .map { it.id }
}
