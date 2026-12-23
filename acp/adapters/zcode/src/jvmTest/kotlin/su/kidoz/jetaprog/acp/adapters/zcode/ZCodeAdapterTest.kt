package su.kidoz.jetaprog.acp.adapters.zcode

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.client.AcpClient
import su.kidoz.jetaprog.acp.client.AcpClientHandler
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.ClientCapabilities
import su.kidoz.jetaprog.acp.protocol.ClientSessionCapabilities
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.CreateElicitationRequest
import su.kidoz.jetaprog.acp.protocol.CreateElicitationResponse
import su.kidoz.jetaprog.acp.protocol.ElicitationCapabilities
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionResponse
import su.kidoz.jetaprog.acp.protocol.SessionFeatureCapability
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ZCodeAdapterTest {
    @Test
    fun streamsOrderedTextAndUsesSingleUseApprovals() =
        exercise { client, root, handler ->
            val id = client.newSession(root.path, listOf(McpServer.Http("ide", "http://localhost/mcp"))).sessionId
            assertEquals("s", id)
            assertEquals(StopReason.END_TURN, client.promptText(id, "deny").stopReason)
            assertEquals(listOf("first", "deny"), handler.text())
            handler.choice = "allow"
            assertEquals(StopReason.END_TURN, client.promptText(id, "allow").stopReason)
            assertEquals(listOf("first", "deny", "first", "allow"), handler.text())
            assertEquals(2, handler.requests.size)
            assertTrue(handler.requests.all { it.options.map { option -> option.optionId } == listOf("allow", "deny") })
        }

    @Test
    fun asksForStructuredInputAndRejectsForeignApprovals() =
        exercise { client, root, handler ->
            val id = client.newSession(root.path).sessionId
            handler.choice = "allow"
            assertEquals(StopReason.END_TURN, client.promptText(id, "question").stopReason)
            assertEquals(listOf("first", "Red", "deny"), handler.text())
            assertTrue(handler.requests.isEmpty())
        }

    @Test
    fun preservesModelCatalogAcrossChangesAndChecksImagesBeforeSending() =
        exercise { client, root, handler ->
            File(root, "models").createNewFile()
            val created = client.newSession(root.path)
            val id = created.sessionId
            assertEquals("team/text", created.models?.currentModelId)
            val image = ContentBlock.Image("aW1hZ2U=", "image/png", "file:///ignored.png")
            assertFailsWith<AcpRequestException> { client.prompt(id, listOf(image)) }
            assertFailsWith<AcpRequestException> { client.setConfigOption(id, "effort", "other") }
            assertFalse(File(root, "sent").exists())
            client.setModel(id, "team/vision")
            val options = client.setConfigOption(id, "effort", "low").configOptions
            assertEquals(JsonPrimitive("low"), options.single { it.id == "effort" }.currentValue)
            assertFailsWith<AcpRequestException> { client.prompt(id, listOf(image.copy(data = "!!"))) }
            client.prompt(id, listOf(ContentBlock.Text("picture"), image))
            assertTrue(handler.updates.contains(SessionUpdate.UsageUpdate(1000, 27)))
            assertTrue(handler.updates.any { it is SessionUpdate.SessionInfoUpdate })
            client.setModel(id, "team/text")
        }

    @Test
    fun keepsUnselectedModelsAvailableAndWaitsForExplicitSelection() =
        exercise { client, root, handler ->
            File(root, "models").createNewFile()
            File(root, "unselected").createNewFile()
            val created = client.newSession(root.path)
            val id = created.sessionId
            assertEquals("", created.models?.currentModelId)
            assertEquals(listOf("team/text", "team/vision"), created.models?.availableModels?.map { it.modelId })
            assertEquals(listOf("mode", "model"), created.configOptions?.map { it.id })
            val error = assertFailsWith<AcpRequestException> { client.promptText(id, "never send") }
            assertTrue(error.message.contains("Select a ZCode model"))
            assertTrue(handler.updates.any { it is SessionUpdate.Notice })
            assertFalse(File(root, "sent").exists())
            assertFailsWith<AcpRequestException> { client.setModel(id, "") }
            val options = client.setConfigOption(id, "model", "team/vision").configOptions
            assertEquals(JsonPrimitive("team/vision"), options.single { it.id == "model" }.currentValue)
            assertEquals(StopReason.END_TURN, client.promptText(id, "deny").stopReason)
        }

    @Test
    fun reportsEmptyRegistryBeforeSendingAndRefreshesProvidersWhenResuming() =
        exercise { client, root, handler ->
            File(root, "empty").createNewFile()
            val id = client.newSession(root.path).sessionId
            val error = assertFailsWith<AcpRequestException> { client.promptText(id, "never send") }
            assertTrue(error.message.contains("Model settings"))
            assertTrue(error.message.contains("send again here"))
            assertEquals(JsonPrimitive(ZCODE_MODEL_REQUIRED), error.data)
            assertEquals(
                error.message,
                handler.updates
                    .filterIsInstance<SessionUpdate.Notice>()
                    .single()
                    .description,
            )
            assertFalse(File(root, "sent").exists())
            File(root, "models").createNewFile()
            val loaded = client.loadSession(id, root.path)
            assertEquals("team/text", loaded.models?.currentModelId)
            assertEquals(StopReason.END_TURN, client.promptText(id, "deny").stopReason)
        }

    @Test
    fun retryDiscoversNewModelsWithoutReplayingHistoryOrSendingBeforeSelection() =
        exercise { client, root, handler ->
            File(root, "empty").createNewFile()
            val id = client.newSession(root.path).sessionId
            assertFailsWith<AcpRequestException> { client.promptText(id, "blocked") }
            File(root, "models").createNewFile()
            File(root, "unselected").createNewFile()
            val failure = assertFailsWith<AcpRequestException> { client.promptText(id, "retry") }
            assertEquals(JsonPrimitive(ZCODE_MODEL_REQUIRED), failure.data)
            assertTrue(failure.message.contains("Session settings"))
            val update = handler.updates.filterIsInstance<SessionUpdate.ConfigOptionUpdate>().single()
            val model = update.configOptions.single { it.id == "model" }
            assertEquals(JsonPrimitive(""), model.currentValue)
            assertTrue(handler.text().isEmpty())
            assertFalse(File(root, "sent").exists())
            client.setModel(id, "team/vision")
            assertEquals(StopReason.END_TURN, client.promptText(id, "deny").stopReason)
            assertEquals(listOf("first", "deny"), handler.text())
        }

    @Test
    fun retryUsesTheServerSelectionAndChecksBuildPermissions() =
        exercise { client, root, handler ->
            File(root, "empty").createNewFile()
            val id = client.newSession(root.path).sessionId
            File(root, "models").createNewFile()
            val drift = File(root, "drift")
            drift.createNewFile()
            assertFailsWith<AcpRequestException> { client.promptText(id, "blocked") }
            assertFalse(File(root, "sent").exists())
            drift.delete()
            assertEquals(StopReason.END_TURN, client.promptText(id, "deny").stopReason)
            val update = handler.updates.filterIsInstance<SessionUpdate.ConfigOptionUpdate>().single()
            assertEquals(JsonPrimitive("team/text"), update.configOptions.single { it.id == "model" }.currentValue)
            assertEquals(listOf("first", "deny"), handler.text())
        }

    @Test
    fun handlesOlderServersAndSeparatesAuthenticationFromConfigurationErrors() =
        exercise { client, root, _ ->
            File(root, "legacy").createNewFile()
            val id = client.newSession(root.path).sessionId
            val config = assertFailsWith<AcpRequestException> { client.promptText(id, "CONFIGURATION_ERROR") }
            assertTrue(config.message.contains("Model settings"))
            val auth = assertFailsWith<AcpRequestException> { client.promptText(id, "AUTHENTICATION_ERROR") }
            assertTrue(auth.message.contains("authentication failed"))
            assertFalse(auth.message.contains("sensitive"))
        }

    @Test
    fun routesCompactToNativeMethodAndPublishesProgress() =
        exercise { client, root, handler ->
            File(root, "models").createNewFile()
            val id = client.newSession(root.path).sessionId
            assertEquals(StopReason.END_TURN, client.promptText(id, "/compact retain notes").stopReason)
            assertFalse(File(root, "sent").exists())
            val commands = handler.updates.filterIsInstance<SessionUpdate.AvailableCommandsUpdate>().single()
            assertEquals(listOf("compact"), commands.availableCommands.map { it.name })
            val compact = handler.updates.filterIsInstance<SessionUpdate.CompactionUpdate>().single()
            assertEquals("completed", compact.status)
            assertEquals("Compacted", handler.text().single())
        }

    @Test
    fun checksWorkspaceAndReplaysOnlyVisibleHistory() =
        exercise { client, root, handler ->
            assertFailsWith<AcpRequestException> { client.newSession(root.parent) }
            assertEquals(listOf("s"), client.listSessions(root.path).sessions.map { it.sessionId })
            assertFailsWith<AcpRequestException> { client.loadSession("foreign", root.path) }
            client.loadSession("s", root.path)
            assertEquals(listOf("visible"), handler.text())
            assertEquals(1, handler.updates.size)
        }

    @Test
    fun rejectsPermissionDriftBeforeSending() =
        exercise { client, root, handler ->
            val id = client.newSession(root.path).sessionId
            File(root, "drift").createNewFile()
            val failure = assertFailsWith<AcpRequestException> { client.promptText(id, "never send") }
            assertTrue(failure.message.orEmpty().contains("Build permissions"))
            assertTrue(handler.updates.isEmpty())
            assertFalse(File(root, "sent").exists())
        }

    @Test
    fun rejectsMismatchedSubscriptionAndUnsupportedSettings() =
        exercise { client, root, _ ->
            val id = client.newSession(root.path).sessionId
            client.setMode(id, "build")
            assertFailsWith<AcpRequestException> { client.setMode(id, "guarded") }
            assertFailsWith<AcpRequestException> { client.setModel(id, "unknown") }
            File(root, "wrong-id").createNewFile()
            assertFailsWith<AcpRequestException> { client.loadSession(id, root.path) }
        }

    @Test
    fun cancellationUsesARequestAndWaitsForTerminalEvent() =
        exercise { client, root, handler ->
            val id = client.newSession(root.path).sessionId
            val prompt = async { client.promptText(id, "wait") }
            handler.started.await()
            client.cancel(id)
            assertEquals(StopReason.CANCELLED, prompt.await().stopReason)
        }

    @Test
    fun processExitReleasesPendingPrompt() =
        exercise { client, root, _ ->
            val id = client.newSession(root.path).sessionId
            assertFailsWith<AcpRequestException> { client.promptText(id, "exit") }
        }

    private fun exercise(block: suspend CoroutineScope.(AcpClient, File, Decisions) -> Unit) =
        runBlocking {
            withTimeout(20_000) {
                val root = createTempDirectory("ZCode test ").toFile().canonicalFile
                val java = File(System.getProperty("java.home"), "bin/java").path
                val classpath = checkNotNull(System.getProperty("jetaprog.acp.test.classpath"))
                val command = listOf(java, "-cp", classpath, ZCodeFixture::class.java.name)
                val transport = openZCodeAdapter(StdioAgentConfig(command, root.path))
                val handler = Decisions()
                val form = ElicitationCapabilities(form = SessionFeatureCapability)
                val session =
                    ClientSessionCapabilities(compaction = SessionFeatureCapability, notices = SessionFeatureCapability)
                val capabilities = ClientCapabilities(elicitation = form, session = session)
                val client = AcpClient(transport, this, capabilities = capabilities, handler = handler)
                try {
                    val caps = client.initialize().agentCapabilities
                    assertTrue(caps.loadSession && caps.mcpCapabilities.http)
                    assertTrue(caps.promptCapabilities.image)
                    block(client, root, handler)
                } finally {
                    client.close()
                    root.deleteRecursively()
                }
            }
        }
}

private class Decisions : AcpClientHandler {
    val updates = mutableListOf<SessionUpdate>()
    val requests = mutableListOf<RequestPermissionRequest>()
    val started = CompletableDeferred<Unit>()
    var choice = "deny"

    override suspend fun sessionUpdate(notification: SessionNotification) {
        updates.add(notification.update)
        started.complete(Unit)
    }

    override suspend fun createElicitation(request: CreateElicitationRequest): CreateElicitationResponse {
        assertEquals("s", request.sessionId)
        assertEquals("q", request.toolCallId)
        val field = request.requestedSchema?.obj("properties")?.obj("answer_0")
        assertEquals("Color?", field?.string("title"))
        return CreateElicitationResponse("accept", JsonObject(mapOf("answer_0" to JsonPrimitive("Red"))))
    }

    override suspend fun requestPermission(request: RequestPermissionRequest): RequestPermissionResponse {
        requests.add(request)
        return RequestPermissionResponse(PermissionOutcome.Selected(choice))
    }

    fun text() =
        updates.filterIsInstance<SessionUpdate.AgentMessageChunk>().map { (it.content as ContentBlock.Text).text }
}

/** Real subprocess fixture enforcing the provider envelope independently of the ACP client. */
private object ZCodeFixture {
    private val cwd = JsonPrimitive(File(".").canonicalPath)
    private val info = """{"sessionId":"s","workspace":{"workspacePath":$cwd}}"""
    private const val PROTOCOL = """{"name":"ZCode Protocol","version":1}"""
    private var refreshed = false
    private var subscribed = false
    private var model = "text"
    private var effort = "high"

    private fun settings(full: Boolean): String {
        val mode = if (File("drift").exists()) "guarded" else "build"
        val permissions = """"permission":{"mode":"$mode"},"mode":{"current":"build"}"""
        if (!File("models").exists()) {
            if (File("empty").exists()) return """{$permissions,"model":{"available":[]}}"""
            return """{$permissions}"""
        }

        fun ref(name: String) = """{"providerId":"team","modelId":"$name"}"""
        val entries =
            (if (full) listOf("text", "vision") else listOf(model)).joinToString(",") { name ->
                val formats = """{"inputFormat":{"supportsImage":${name == "vision"}}}"""
                val reasoning = """{"levels":[{"value":"high"}],"defaultLevel":"high"}"""
                """{"ref":${ref(name)},"properties":$formats,"reasoning":$reasoning}"""
            }
        val models =
            if (File("unselected").exists()) {
                val choices = if (full) entries else ""
                """"model":{"available":[$choices]}"""
            } else {
                """"model":{"current":${ref(model)},"available":[$entries]}"""
            }
        val thought = """{"available":[{"value":"high"},{"value":"low"}],"current":"$effort"}"""
        return """{$permissions,$models,"thoughtLevel":$thought}"""
    }

    private fun state(full: Boolean = false): String {
        val snapshot = """"session":$info,"protocol":$PROTOCOL,"settings":${settings(full)}"""
        val runtime = """"runtime":{"eventSeq":0,"stateRevision":7}"""
        val commands = if (File("models").exists()) """[{"name":"compact"},{"name":"goal"}]""" else "[]"
        return """$snapshot,$runtime,"slashCommands":$commands"""
    }

    @JvmStatic
    fun main(args: Array<String>) {
        check(args.toList() == listOf("app-server", "--stdio"))
        while (true) {
            val request = read() ?: break
            val id = request.getValue("id")
            val params = request.getValue("params").jsonObject

            fun reply(body: String) = println("""{"id":$id,"result":$body}""")
            when (request.string("method")) {
                "provider/refreshRegistry" -> {
                    check(params.string("reason") == "session-open")
                    refreshed = true
                    if (File("legacy").exists()) {
                        println("""{"id":$id,"error":{"code":-32601,"message":"Unknown method"}}""")
                    } else {
                        reply("""{"refreshed":true}""")
                    }
                }

                "session/list" -> {
                    check(!refreshed)
                    val other = """{"sessionId":"foreign","workspace":{"workspacePath":"/other"}}"""
                    reply("""{"sessions":[$info,$other]}""")
                }

                "session/create", "session/read", "session/resume" -> {
                    if (request.string("method") == "session/resume") {
                        check(params.string("sessionId") == "s" && params.obj("workspace")?.get("workspacePath") == cwd)
                    }
                    if (request.string("method") != "session/read") {
                        check(refreshed)
                        refreshed = false
                    }
                    if (request.string("method") == "session/create") {
                        check(params.string("mode") == "build")
                        if ("mcpServers" in params) check(params.toString().contains("http://localhost/mcp"))
                        println("""{"id":"prefs","method":"session/requestRuntimePreferences","params":{}}""")
                        check(read()?.obj("result")?.string("askUserQuestionAutoResolutionEnabled") == "false")
                    }
                    val messages =
                        listOf("hidden", "visible").joinToString(",") { visibility ->
                            val semantics = """{"transcriptVisibility":"$visibility"}"""
                            val parts = """[{"type":"text","text":"$visibility"}]"""
                            """{"info":{"role":"assistant","semantics":$semantics},"parts":$parts}"""
                        }
                    val state = state(request.string("method") != "session/read")
                    reply("""{$state,"messages":[$messages]}""")
                }

                "session/setModel", "session/setThoughtLevel" -> {
                    check(params.string("persistAsWorkspaceLastUsed") == "false")
                    check(params.string("expectedRevision") == "7")
                    val ref = params.obj("model")
                    if (ref != null) {
                        check(ref.string("providerId") == "team")
                        File("unselected").delete()
                        model = requireNotNull(ref.string("modelId"))
                        effort = requireNotNull(ref.obj("options")?.string("reasoningLevel"))
                    } else {
                        effort = requireNotNull(params.string("thoughtLevel"))
                    }
                    reply("""{${state()}}""")
                }

                "session/compact" -> {
                    check(params.string("instructions") == "retain notes")
                    event("turn.started", 1, "{}")
                    val payload = """"operationId":"one","compactReason":"user_requested","status":"completed""""
                    event("session.updated", 2, """{$payload}""")
                    event("turn.completed", 3, """{"response":"Compacted"}""")
                    reply("""{"compact":{"state":"accepted"},"snapshot":{${state()}}}""")
                }

                "session/subscribe" -> {
                    check(params.string("deliveryKind") == "desktop-continuous")
                    subscribed = true
                    val session = if (File("wrong-id").exists()) "foreign" else "s"
                    reply("""{"sessionId":"$session","eventSeq":0}""")
                }

                "session/send" -> {
                    check(subscribed)
                    File("sent").createNewFile()
                    reply("""{"sessionId":"s","accepted":true}""")
                    val text = params.string("content")
                    if (text == "exit") return
                    if (text == "CONFIGURATION_ERROR" || text == "AUTHENTICATION_ERROR") {
                        event("turn.started", 1, "{}")
                        event("turn.failed", 2, """{"error":{"code":"$text","message":"sensitive"}}""")
                        continue
                    }
                    if (text == "picture") {
                        val image = params.objects("attachments").single()
                        check(image.string("dataBase64") == "aW1hZ2U=" && "localPath" !in image)
                        check(image.string("mimeType") == "image/png" && image.string("kind") == "image")
                        check(params.string("expectedRevision") == "7")
                        event("session.titleUpdated", 1, """{"title":"Picture"}""")
                        event("turn.started", 2, "{}")
                        event("session.updated", 3, """{"contextWindow":1000,"usage":{"totalTokens":27}}""")
                        event("turn.completed", 4, """{"response":"Received"}""")
                        continue
                    }
                    event("turn.started", 0, "{}", "stale")
                    event("turn.started", 1, "{}")
                    delta(2, "first")
                    delta(2, "duplicate")
                    event("turn.completed", 3, "{}", "foreign")
                    if (text == "question") question()
                    if (text != "wait") ask(if (text == "question") "foreign" else "current")
                }

                "session/stop" -> {
                    reply("{}")
                    event("turn.completed", 5, """{"resultType":"cancelled"}""")
                }

                else -> {
                    error("Unexpected ZCode method")
                }
            }
        }
    }

    private fun question() {
        val fields = """"sessionId":"s","turnId":"current","toolCallId":"q""""
        val questions = """"questions":[{"question":"Color?","options":[{"label":"Red"}]}]"""
        val method = "interaction/requestUserInput"
        println("""{"id":"q","method":"$method","params":{$fields,$questions}}""")
        val response = requireNotNull(read()?.obj("result"))
        check(response.string("action") == "accept")
        delta(3, requireNotNull(response.obj("content")?.string("answer_0")))
    }

    private fun ask(turn: String) {
        val identity = """"sessionId":"s","turnId":"$turn","toolCallId":"c""""
        val fields = """$identity,"toolName":"Write","input":{"file_path":"sample"}"""
        val options = """"options":[{"kind":"allow_once"}]"""
        val method = "interaction/requestPermission"
        println("""{"id":"p","method":"$method","params":{$fields,$options}}""")
        val response = requireNotNull(read()?.obj("result")?.string("decision"))
        delta(4, response)
        event("turn.completed", 5, """{"response":"first$response"}""")
    }

    private fun read(): JsonObject? =
        readlnOrNull()?.let { line ->
            Json.parseToJsonElement(line).jsonObject.also { check("jsonrpc" !in it) }
        }

    private fun delta(
        seq: Int,
        text: String,
    ) = event("model.streaming", seq, """{"kind":"text_delta","delta":"$text"}""")

    private fun event(
        type: String,
        seq: Int,
        payload: String,
        turn: String = "current",
    ) {
        val fields = """"sessionId":"s","turnId":"$turn","type":"$type","seq":$seq"""
        println("""{"method":"session/event","params":{$fields,"payload":$payload}}""")
    }
}
