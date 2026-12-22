package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.app.viewmodel.GradleViewModel
import su.kidoz.jetaprog.build.gradle.state.BuildResult
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.McpDispatcher
import su.kidoz.jetaprog.mcp.server.protocol.ServerInfo
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class McpAgentTest {
    private val session = mockk<ProjectSession>(relaxed = true)
    private var disabled = emptySet<String>()
    private var compact = false
    private var approved = true
    private var reviews = 0
    private var waitForReview: CompletableDeferred<Unit>? = null
    private val server = newProjectMcpServer(0) { it !in disabled }
    private val dispatcher = McpDispatcher(ServerInfo("test", "1"), server.tools, server.resources)
    private var id = 0
    private val history = McpBuildHistory()
    private var state = GradleState()
    private val panel = mockk<GradleViewModel>()

    init {
        every { session.currentBuild() } answers { state }
        every { session.gradle.history } returns history
        every { session.gradleViewModel } returns panel
        coEvery { panel.startReviewedTask(":test") } coAnswers {
            state = GradleState(runId = "first", runningTask = ":test", isRunning = true)
            "first"
        }
        registerIdeTools(server, JvmFileSystem(), { session }, compact = { compact }, approve = { _, _ ->
            reviews++
            waitForReview?.await()
            approved
        })
    }

    private suspend fun call(
        method: String,
        fields: String = "{}",
        extensions: Boolean = true,
    ): JsonObject {
        val request =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", ++id)
                put("method", method)
                putJsonObject("params") {
                    Json.parseToJsonElement(fields).jsonObject.forEach { (key, value) -> put(key, value) }
                    if (method != "initialize") {
                        putJsonObject("_meta") {
                            put("io.modelcontextprotocol/protocolVersion", MCP_REQUEST_VERSION)
                            putJsonObject("io.modelcontextprotocol/clientCapabilities") {
                                if (extensions) {
                                    putJsonObject("extensions") {
                                        putJsonObject("io.modelcontextprotocol/tasks") {}
                                        putJsonObject("io.modelcontextprotocol/skills") {}
                                    }
                                    putJsonObject("elicitation") { putJsonObject("form") {} }
                                }
                            }
                        }
                    }
                }
            }
        val response = requireNotNull(dispatcher.handle(request))
        return (response["result"] ?: response.getValue("error")).jsonObject
    }

    @Test
    fun instructionsAndSkillRespectLivePolicy() =
        runTest {
            assertContains(call("initialize").getValue("instructions").toString(), "expectedSha256")
            val skill =
                call("skills/list")
                    .getValue("skills")
                    .jsonArray
                    .single()
                    .jsonObject
            val args = """{"uri":"$JAVA_SKILL_URI"}"""
            assertEquals(skill, call("skills/get", args)["skill"])
            val file =
                call("resources/read", args)
                    .getValue("contents")
                    .jsonArray
                    .single()
                    .jsonObject
            val text = file.getValue("text").jsonPrimitive.content
            val manifest =
                skill
                    .getValue("resources")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(JsonPrimitive("sha256:" + sourceSha256(text)), manifest["digest"])
            assertEquals(JsonPrimitive(text.encodeToByteArray().size), manifest["size"])
            assertTrue(text.startsWith("---\nname: jetaprog-java-validation"))
            compact = true
            disabled = setOf("write_file", JAVA_SKILL_URI)
            val discovery = call("server/discover")
            assertContains(discovery.toString(), "inspect")
            assertFalse("expectedSha256" in discovery.toString())
            assertFalse("io.modelcontextprotocol/skills" in discovery.toString())
            assertTrue(call("skills/list").getValue("skills").jsonArray.isEmpty())
            assertEquals(JsonPrimitive(-32602), call("skills/get", args)["code"])
            assertEquals(JsonPrimitive(-32602), call("resources/read", args)["code"])
        }

    @Test
    fun invalidLineIdentifiesFieldWithoutEchoingSource() =
        runTest {
            val invalid = """{"name":"read_file","arguments":{"path":"private.txt","startLine":0}}"""
            val result = call("tools/call", invalid)
            assertEquals(JsonPrimitive(true), result["isError"])
            assertContains(result.toString(), "arguments.startLine must be at least 1")
            assertFalse("private.txt" in result.toString())
            assertEquals(0, reviews)
        }

    @Test
    fun choiceDoesNotReplaceApprovalOrAcceptStaleIds() =
        runTest {
            val config =
                ConfigurationState(
                    configurations =
                        listOf("foo", "bar").map {
                            RunConfiguration(
                                id = ConfigurationId(it),
                                name = it,
                                type = ConfigurationType.APPLICATION,
                                settings = ConfigurationSettings.Application(it),
                            )
                        },
                )
            val model = session.configurationViewModel
            every { model.state } returns MutableStateFlow(config)
            coEvery { model.perform(any()) } returns config
            val args = """"name":"run_configurations","arguments":{"action":"select"}"""
            val first = call("tools/call", "{$args}")
            assertEquals(JsonPrimitive("input_required"), first["resultType"])
            assertContains(first.toString(), "elicitation/create")
            assertContains(call("tools/call", "{$args}", false).toString(), "foo")

            suspend fun retry(choice: String) =
                call(
                    "tools/call",
                    """{$args,"inputResponses":{"choice":{"action":"accept","content":{"id":"$choice"}}}}""",
                )
            assertEquals(JsonPrimitive(true), retry("removed")["isError"])
            assertEquals(0, reviews)
            approved = false
            assertEquals(JsonPrimitive(true), retry("foo")["isError"])
            approved = true
            assertEquals(JsonPrimitive(false), retry("bar")["isError"])
            assertEquals(2, reviews)
            coVerify(exactly = 1) { model.perform(any()) }
        }

    @Test
    fun gradleTaskKeepsFailedBuildResultAndExpiresWithProject() =
        runTest {
            val result = call("tools/call", start)
            assertEquals(JsonPrimitive("task"), result["resultType"])
            assertEquals(JsonPrimitive("working"), call("tasks/get", handle)["status"])
            assertEquals(JsonPrimitive(-32601), call("tasks/get", handle, false)["code"])
            assertEquals(JsonPrimitive(-32602), call("tasks/update", handle)["code"])
            history.remember(GradleState(runId = "first", lastBuildResult = BuildResult(false, 1, ":test", 300)))
            state = GradleState(runId = "second", isRunning = true, runningTask = ":build")
            val query = """{"name":"build_status","arguments":{"runId":"first"}}"""
            assertContains(call("tools/call", query).toString(), "failed")
            repeat(17) { history.remember(GradleState(runId = "other$it", cancelledTask = ":test")) }
            assertContains(call("tools/call", query).toString(), "expired")
            val completed = call("tasks/get", handle)
            assertEquals(JsonPrimitive("completed"), completed["status"])
            assertContains(completed.getValue("result").toString(), "failed")
            disabled = setOf("build_status")
            assertEquals(JsonPrimitive(-32601), call("tasks/get", handle)["code"])
            disabled = emptySet()
            history.clear()
            assertEquals(JsonPrimitive(-32602), call("tasks/get", handle)["code"])
            coVerify(exactly = 1) { panel.startReviewedTask(":test") }
        }

    @Test
    fun cancellationChecksPolicyAndTargetsOnlyTheApprovedRun() =
        runTest {
            every {
                session.gradle.tools.current.value
                    ?.panel
            } returns panel
            coEvery { panel.cancelReviewedTask("first") } returns true
            call("tools/call", start)
            approved = false
            assertEquals(JsonPrimitive(-32602), call("tasks/cancel", handle)["code"])
            approved = true
            assertEquals(JsonPrimitive("complete"), call("tasks/cancel", handle)["resultType"])
            coVerify(exactly = 1) { panel.cancelReviewedTask("first") }
        }

    @Test
    fun ordinaryStartDoesNotCreateATask() =
        runTest {
            val result = call("tools/call", start, false)
            assertEquals(JsonPrimitive("complete"), result["resultType"])
            assertEquals(JsonPrimitive("first"), result.getValue("structuredContent").jsonObject["runId"])
            assertEquals(JsonPrimitive(-32602), call("tasks/get", handle)["code"])
            assertIs<ToolResult.Error>(history.lookup(state, "unrelated"))
        }

    @Test
    fun recoverLostReplyAfterDispatchAndRouteStatusThroughTheActiveCatalog() =
        runTest {
            val dispatched = CompletableDeferred<Unit>()
            coEvery { panel.startReviewedTask(":test", any()) } coAnswers {
                state = GradleState(runId = "first", runningTask = ":test", isRunning = true)
                secondArg<(String) -> Unit>()("first")
                dispatched.complete(Unit)
                awaitCancellation()
            }
            val pending = async { call("tools/call", keyed, false) }
            dispatched.await()
            pending.cancelAndJoin()
            assertContains(call("tools/call", recover).toString(), "running")
            history.remember(GradleState(runId = "first", lastBuildResult = BuildResult(false, 1, ":test", 300)))
            state = GradleState(runId = "second", isRunning = true)
            for (grouped in listOf(false, true)) {
                compact = grouped
                val result = call("tools/call", keyed, false).getValue("structuredContent").jsonObject
                assertEquals(JsonPrimitive("first"), result["runId"])
                val next = result.getValue("nextCall").jsonObject
                assertEquals(JsonPrimitive(if (grouped) "inspect" else "build_status"), next["name"])
                assertContains(call("tools/call", next.toString()).toString(), "failed")
                assertContains(call("tools/call", recover).toString(), "failed")
            }
            disabled = setOf("build_status")
            assertFalse("nextCall" in call("tools/call", keyed).toString())
            assertFalse("failed" in call("tools/call", recover).toString())
            disabled = emptySet()
            history.clear()
            assertContains(call("tools/call", recover).toString(), "expired")
            assertEquals(1, reviews)
            coVerify(exactly = 1) { panel.startReviewedTask(any(), any()) }
        }

    @Test
    fun successfulOperationCanBePolledWithTasksOrTheOriginalKey() =
        runTest {
            coEvery { panel.startReviewedTask(":test", any()) } coAnswers {
                state = GradleState(runId = "first", runningTask = ":test", isRunning = true)
                secondArg<(String) -> Unit>()("first")
                "first"
            }
            val result = call("tools/call", keyed)
            assertEquals(JsonPrimitive("task"), result["resultType"])
            assertEquals(JsonPrimitive("working"), call("tasks/get", handle)["status"])
            val receipt = call("tools/call", keyed, false).getValue("structuredContent").jsonObject
            assertEquals(JsonPrimitive("op-1"), receipt["operationId"])
            assertEquals(JsonPrimitive("first"), receipt["runId"])
            assertContains(call("tools/call", recover).toString(), "running")
            assertEquals(1, reviews)
            coVerify(exactly = 1) { panel.startReviewedTask(any(), any()) }
        }

    @Test
    fun revokingPermissionDuringReviewPreventsTheReservedStart() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            waitForReview = gate
            val pending = async { call("tools/call", keyed) }
            kotlinx.coroutines.yield()
            disabled = setOf("run_gradle_task")
            gate.complete(Unit)
            assertEquals(JsonPrimitive(true), pending.await()["isError"])
            disabled = emptySet()
            assertEquals(JsonPrimitive(true), call("tools/call", keyed)["isError"])
            assertEquals(1, reviews)
            coVerify(exactly = 0) { panel.startReviewedTask(any(), any()) }
        }

    @Test
    fun duplicateOperationsCannotStartDuringReviewOrAfterDenial() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            waitForReview = gate
            val pending = async { call("tools/call", keyed) }
            kotlinx.coroutines.yield()
            assertContains(call("tools/call", keyed).toString(), "pending")
            assertContains(call("tools/call", recover).toString(), "pending")
            assertContains(call("tools/call", keyed.replace(":test", ":build")).toString(), "different")
            approved = false
            gate.complete(Unit)
            assertContains(pending.await().toString(), "denied")
            approved = true
            assertContains(call("tools/call", keyed).toString(), "denied")
            assertEquals(1, reviews)
            coVerify(exactly = 0) { panel.startReviewedTask(any(), any()) }
        }

    @Test
    fun interruptedApprovalAndInvalidKeysNeverDispatch() =
        runTest {
            waitForReview = CompletableDeferred()
            val pending = async { call("tools/call", keyed) }
            kotlinx.coroutines.yield()
            pending.cancelAndJoin()
            waitForReview = null
            assertContains(call("tools/call", keyed).toString(), "interrupted")
            for (key in listOf("", "a".repeat(129), "two words")) {
                assertEquals(JsonPrimitive(true), call("tools/call", keyed.replace("op-1", key))["isError"])
            }
            val ambiguous = """{"name":"build_status","arguments":{"runId":"run","operationId":"op-1"}}"""
            assertEquals(JsonPrimitive(true), call("tools/call", ambiguous)["isError"])
            assertEquals(1, reviews)
            coVerify(exactly = 0) { panel.startReviewedTask(any(), any()) }
        }

    @Test
    fun operationCapacityPreservesLiveReceiptsUntilExpiry() =
        runTest {
            var now = Instant.EPOCH
            val operations = McpBuildOperations { now }
            val denied = ToolResult.Error("denied")

            suspend fun reserve(id: String) = operations.start(id, ":test", { error("unexpected replay") }) { denied }
            repeat(128) { assertEquals(denied, reserve("key$it")) }
            assertContains(reserve("overflow").toString(), "full")
            assertEquals(denied, operations.lookup("key0") { error("no build") })
            now = now.plusMillis(TASK_LIFETIME)
            assertContains(operations.lookup("key0") { error("no build") }.toString(), "expired")
            assertEquals(denied, reserve("overflow"))
        }

    @Test
    fun discoveryOffersOnlyEnabledFollowUps() =
        runTest {
            compact = true
            for (method in listOf("initialize", "server/discover")) {
                disabled = emptySet()
                val full = call(method).getValue("instructions").jsonPrimitive.content
                assertContains(full, "inspect with tool build_status")
                assertContains(full, "callers")
                disabled = setOf("read_file", "build_status", "find_references", "call_hierarchy", "get_diagnostics")
                val partial = call(method).getValue("instructions").jsonPrimitive.content
                for (term in listOf("edit_files", "build_status", "references", "callers", "diagnostics")) {
                    assertFalse(term in partial)
                }
                assertContains(partial, "rename_symbol")
            }
        }

    private val keyed = """{"name":"run_gradle_task","arguments":{"task":":test","operationId":"op-1"}}"""
    private val recover = """{"name":"build_status","arguments":{"operationId":"op-1"}}"""
    private val start = """{"name":"run_gradle_task","arguments":{"task":":test"}}"""
    private val handle = """{"taskId":"first"}"""
}
