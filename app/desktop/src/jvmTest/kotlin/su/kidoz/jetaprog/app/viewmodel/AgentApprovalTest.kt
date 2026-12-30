package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.PermissionOption
import su.kidoz.jetaprog.acp.protocol.PermissionOptionKind
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.ToolCallContent
import su.kidoz.jetaprog.acp.protocol.ToolCallStatus
import su.kidoz.jetaprog.acp.protocol.ToolKind
import su.kidoz.jetaprog.acp.protocol.WriteTextFileRequest
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.ApprovalChoice
import su.kidoz.jetaprog.app.ui.agent.ApprovalChoiceRole
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.DiffDecision
import su.kidoz.jetaprog.app.ui.agent.JavaFindingPage
import su.kidoz.jetaprog.app.ui.agent.JavaFixPreview
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.PlatformApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A scripted ACP peer whose prompt stays open until [release]. */
private class ApprovalTransport : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val release = CompletableDeferred<Unit>()
    override val incoming: Flow<String> = inbound.receiveAsFlow()

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                reply(request, """{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}""")
            }

            "session/new" -> {
                reply(request, """{"sessionId":"s1"}""")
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

/** Allow once and Allow always each return the option id the agent offered. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentApprovalTest {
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
        coEvery { fileSystem.writeReviewedText(any(), any(), any(), any()) } answers {
            val path = firstArg<String>()
            val matches = files[path] == arg<String?>(2) && arg<() -> Boolean>(3)()
            if (matches) files[path] = secondArg()
            Result.success(matches)
        }
        coEvery { fileSystem.deleteReviewedText(any(), any(), any()) } answers {
            val path = firstArg<String>()
            val matches = files[path] == secondArg<String>() && arg<() -> Boolean>(2)()
            if (matches) files.remove(path)
            Result.success(matches)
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
    fun outsideReadNeedsApprovalEvenUnderAuto() =
        runTest {
            val model = streamingViewModel()
            model.dispatch(AgentIntent.SetPermission(PermissionKind.READ, PermissionPolicy.AUTO))
            runCurrent()
            val request =
                async {
                    model.requestPermission(
                        RequestPermissionRequest(
                            "s1",
                            PermissionToolCall(
                                "outside",
                                rawInput = buildJsonObject { put("path", "../other/sample.txt") },
                            ),
                            listOf(PermissionOption("reject", "Deny", PermissionOptionKind.REJECT_ONCE)),
                        ),
                    )
                }
            runCurrent()
            assertFalse(request.isCompleted)
            assertTrue(approval(model, "outside").filePath.orEmpty().contains("outside the project"))
            model.dispatch(AgentIntent.SelectApproval("outside", "reject"))
            runCurrent()
            assertEquals(PermissionOutcome.Selected("reject"), request.await().outcome)
        }

    @Test
    fun eachOfferedOptionKeepsItsOwnId() =
        runTest {
            val viewModel = streamingViewModel()

            val both =
                async {
                    viewModel.requestPermission(
                        runRequest(
                            "call-both",
                            allowOnce = true,
                            allowAlways = true,
                            rejectOnce = true,
                            rejectAlways = true,
                        ),
                    )
                }
            runCurrent()
            assertEquals(
                listOf(
                    ApprovalChoice("once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE),
                    ApprovalChoice("always", "Allow always", ApprovalChoiceRole.ALLOW_ALWAYS),
                    ApprovalChoice("reject-once", "Reject once", ApprovalChoiceRole.REJECT),
                    ApprovalChoice("reject-always", "Reject always", ApprovalChoiceRole.REJECT_ALWAYS),
                ),
                approval(viewModel, "call-both").choices,
            )
            viewModel.dispatch(AgentIntent.SelectApproval("call-both", "always"))
            runCurrent()
            assertEquals(PermissionOutcome.Selected("always"), both.await().outcome)
            assertTrue(approval(viewModel, "call-both").resolved)
            assertEquals("Allow always", approval(viewModel, "call-both").decisionLabel)
            assertEquals("gradle test", approval(viewModel, "call-both").command)
            assertEquals(PermissionKind.RUN, approval(viewModel, "call-both").kind)

            val once =
                async { viewModel.requestPermission(runRequest("call-once", allowOnce = true, rejectOnce = true)) }
            runCurrent()
            assertEquals(
                listOf(
                    ApprovalChoice("once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE),
                    ApprovalChoice("reject-once", "Reject once", ApprovalChoiceRole.REJECT),
                ),
                approval(viewModel, "call-once").choices,
            )
            viewModel.dispatch(AgentIntent.SelectApproval("call-once", "once"))
            runCurrent()
            assertEquals(PermissionOutcome.Selected("once"), once.await().outcome)

            val always =
                async {
                    viewModel.requestPermission(
                        runRequest("call-always", allowAlways = true, rejectAlways = true),
                    )
                }
            runCurrent()
            assertEquals(
                listOf(
                    ApprovalChoice("always", "Allow always", ApprovalChoiceRole.ALLOW_ALWAYS),
                    ApprovalChoice("reject-always", "Reject always", ApprovalChoiceRole.REJECT_ALWAYS),
                ),
                approval(viewModel, "call-always").choices,
            )
            viewModel.dispatch(AgentIntent.SelectApproval("call-always", "reject-always"))
            runCurrent()
            assertEquals(PermissionOutcome.Selected("reject-always"), always.await().outcome)
        }

    @Test
    fun unknownOptionAndTurnEndCancelTheRequest() =
        runTest {
            val agent = ApprovalTransport()
            val viewModel = streamingViewModel(agent)

            val unknown =
                async { viewModel.requestPermission(runRequest("call-unknown", allowOnce = true, rejectOnce = true)) }
            runCurrent()
            viewModel.dispatch(AgentIntent.SelectApproval("call-unknown", "missing"))
            runCurrent()
            assertEquals(PermissionOutcome.Cancelled, unknown.await().outcome)
            assertTrue(approval(viewModel, "call-unknown").resolved)

            val pending =
                async {
                    viewModel.requestPermission(
                        runRequest("call-end", allowOnce = true, allowAlways = true, rejectOnce = true),
                    )
                }
            runCurrent()
            assertFalse(approval(viewModel, "call-end").resolved)
            agent.release.complete(Unit)
            runCurrent()
            assertEquals(PermissionOutcome.Cancelled, pending.await().outcome)
            assertTrue(approval(viewModel, "call-end").resolved)
            assertEquals("Cancelled", approval(viewModel, "call-end").decisionLabel)
        }

    @Test
    fun stopImmediatelyCancelsApprovalsAndDeclinesLateRequests() =
        runTest {
            val agent = ApprovalTransport()
            val vm = streamingViewModel(agent)
            val response = async { vm.requestPermission(runRequest("pending", allowOnce = true)) }
            runCurrent()
            vm.dispatch(AgentIntent.Stop)
            runCurrent()
            assertTrue(response.isCompleted)
            assertEquals(PermissionOutcome.Cancelled, response.await().outcome)
            assertTrue(vm.state.value.isStreaming)
            assertEquals(
                su.kidoz.jetaprog.app.ui.agent.AgentStopState.STOPPING,
                vm.state.value.stopState,
            )
            assertEquals(
                PermissionOutcome.Cancelled,
                vm.requestPermission(runRequest("late", allowOnce = true)).outcome,
            )
            agent.release.complete(Unit)
            runCurrent()
            assertEquals(
                su.kidoz.jetaprog.app.ui.agent.AgentStopState.CONFIRMED,
                vm.state.value.stopState,
            )
        }

    @Test
    fun structuredQuestionsRequireExplicitValidAnswersAndCancelOnStop() =
        runTest {
            val vm = streamingViewModel()
            val schema =
                AcpConnection.defaultJson
                    .parseToJsonElement(
                        """{"type":"object","properties":{"strategy":{"type":"string","enum":["safe","fast"]}},"required":["strategy"]}""",
                    ).jsonObject
            val request =
                su.kidoz.jetaprog.acp.protocol
                    .CreateElicitationRequest("form", "Choose strategy", schema, "s1")
            val response = async { vm.createElicitation(request) }
            runCurrent()
            val id =
                vm.state.value.questions
                    .single()
                    .id
            vm.dispatch(AgentIntent.ResolveQuestion(id, "accept"))
            runCurrent()
            assertFalse(response.isCompleted)
            assertTrue(
                vm.state.value.questions
                    .single()
                    .error != null,
            )
            vm.dispatch(AgentIntent.AnswerQuestion(id, "strategy", listOf("safe")))
            runCurrent()
            assertFalse(response.isCompleted)
            vm.dispatch(AgentIntent.ResolveQuestion(id, "accept"))
            runCurrent()
            assertEquals(
                "safe",
                response
                    .await()
                    .content
                    ?.get("strategy")
                    ?.jsonPrimitive
                    ?.content,
            )
            val pending = async { vm.createElicitation(request) }
            runCurrent()
            vm.dispatch(AgentIntent.Stop)
            runCurrent()
            assertEquals("cancel", pending.await().action)
            assertTrue(
                vm.state.value.questions
                    .isEmpty(),
            )
        }

    @Test
    fun allowAlwaysAuthorizesTheFollowingEdit() =
        runTest {
            val viewModel = streamingViewModel()
            files["/proj/src/Reader.kt"] = "old"
            val response =
                async {
                    viewModel.requestPermission(
                        RequestPermissionRequest(
                            sessionId = "s1",
                            toolCall =
                                PermissionToolCall(
                                    toolCallId = "edit-1",
                                    title = "Edit Reader.kt",
                                    rawInput =
                                        buildJsonObject {
                                            put("file_path", "/proj/src/Reader.kt")
                                            put("content", "new")
                                        },
                                ),
                            options =
                                listOf(
                                    PermissionOption("once", "Allow once", PermissionOptionKind.ALLOW_ONCE),
                                    PermissionOption("always", "Allow always", PermissionOptionKind.ALLOW_ALWAYS),
                                    PermissionOption("reject-once", "Deny", PermissionOptionKind.REJECT_ONCE),
                                ),
                        ),
                    )
                }
            runCurrent()
            val card = approval(viewModel, "edit-1")
            assertEquals(PermissionKind.EDIT, card.kind)
            assertEquals("/proj/src/Reader.kt", card.filePath)
            assertEquals(null, card.command)
            viewModel.dispatch(AgentIntent.SelectApproval("edit-1", "always"))
            runCurrent()
            assertEquals(PermissionOutcome.Selected("always"), response.await().outcome)

            val write = launch { viewModel.writeTextFile(WriteTextFileRequest("s1", "/proj/src/Reader.kt", "new")) }
            runCurrent()
            val wrote = files["/proj/src/Reader.kt"]
            val done = write.isCompleted
            if (!done) write.cancel()
            assertEquals("new", wrote)
            assertTrue(done)
            assertEquals(listOf("edit-1"), approvalIds(viewModel))
        }

    private var javaLevel = LanguageLevel("8", false, "Gradle", ".", "main")

    @Test
    fun onlyFullFilePermissionRequestsShowJavaFindings() =
        runTest {
            val vm = streamingViewModel()
            for (field in listOf("content", "new_string")) {
                val input =
                    buildJsonObject {
                        put("file_path", "/proj/src/R.java")
                        put(field, "record R() {}")
                    }
                val request =
                    RequestPermissionRequest(
                        sessionId = "s1",
                        toolCall = PermissionToolCall(toolCallId = field, title = "Edit R.java", rawInput = input),
                        options = listOf(PermissionOption("deny", "Deny", PermissionOptionKind.REJECT_ONCE)),
                    )
                val response = async { vm.requestPermission(request) }
                vm.state.first { field in approvalIds(vm) }
                assertEquals(field == "content", approval(vm, field).javaWarning != null)
                vm.dispatch(AgentIntent.SelectApproval(field, "deny"))
                assertEquals(PermissionOutcome.Selected("deny"), response.await().outcome)
            }
            assertTrue(
                vm.state.value.javaReviewWarnings
                    .isEmpty(),
            )
        }

    @Test
    fun apiOnlyFindingAppearsInApprovalAndPendingReview() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val path = "/proj/src/Names.java"
            val source = "class Names { Object names = java.util.List.of(); }"
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", path, source)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val card = approval(vm, approvalIds(vm).single())
            assertContains(card.javaWarning.orEmpty(), "java.util.List.of unavailable in the Java 8 API")
            vm.dispatch(AgentIntent.SelectApproval(card.id, "allow"))
            write.await()
            val review = vm.state.first { path in it.javaReviewWarnings }
            assertEquals(card.javaWarning, review.javaReviewWarnings[path])
            javaLevel = javaLevel.copy(platformApi = PlatformApi(11))
            vm.refreshJavaReview()
            assertTrue(path !in vm.state.value.javaReviewWarnings)
        }

    @Test
    fun javaWriteWarnsBeforeApprovalAndRechecksPendingSnapshots() =
        runTest {
            val vm = streamingViewModel()
            val path = "/proj/src/Point.java"
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", path, "record Point(int x) {}")) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val card = approval(vm, approvalIds(vm).single())
            assertContains(card.javaWarning.orEmpty(), "Records · Java 16+")
            assertFalse(files.containsKey(path))
            vm.dispatch(AgentIntent.SelectApproval(card.id, "allow"))
            write.await()
            val warning =
                vm.state
                    .first { path in it.javaReviewWarnings }
                    .javaReviewWarnings
                    .getValue(path)
            assertEquals(card.javaWarning, warning)

            javaLevel = javaLevel.copy(version = "17")
            vm.refreshJavaReview()
            assertTrue(
                vm.state.value.javaReviewWarnings
                    .isEmpty(),
            )
            javaLevel = javaLevel.copy(version = "8")
            vm.refreshJavaReview()
            vm.state.first { path in it.javaReviewWarnings }
            vm.dispatch(AgentIntent.SetPermission(PermissionKind.EDIT, PermissionPolicy.AUTO))
            runCurrent()
            vm.writeTextFile(WriteTextFileRequest("s1", path, "class Point {}"))
            assertTrue(
                vm.state.value.javaReviewWarnings
                    .isEmpty(),
            )
        }

    @Test
    fun directFileAccessKeepsApproveAndDeny() =
        runTest {
            val viewModel = streamingViewModel()
            files["/proj/src/Reader.kt"] = "old"
            val write = launch { viewModel.writeTextFile(WriteTextFileRequest("s1", "/proj/src/Reader.kt", "newer")) }
            runCurrent()
            val card = approvalIds(viewModel).single().let { approval(viewModel, it) }
            assertEquals(
                listOf(
                    ApprovalChoice("allow", "Allow once", ApprovalChoiceRole.ALLOW_ONCE),
                    ApprovalChoice("reject", "Deny", ApprovalChoiceRole.REJECT),
                ),
                card.choices,
            )
            assertEquals(PermissionKind.EDIT, card.kind)
            assertEquals("/proj/src/Reader.kt", card.filePath)
            assertEquals(null, card.command)
            viewModel.dispatch(AgentIntent.SelectApproval(card.id, "allow"))
            runCurrent()
            val wrote = files["/proj/src/Reader.kt"]
            val done = write.isCompleted
            if (!done) write.cancel()
            assertEquals("newer", wrote)
            assertTrue(done)
            assertTrue(approval(viewModel, card.id).resolved)
        }

    @Test
    fun autoAndNeverStillPickOneOptionWithoutACard() =
        runTest {
            val viewModel = streamingViewModel()
            viewModel.dispatch(AgentIntent.SetPermission(PermissionKind.RUN, PermissionPolicy.AUTO))
            runCurrent()
            val allowed =
                viewModel.requestPermission(
                    runRequest("auto", allowOnce = true, allowAlways = true, rejectOnce = true),
                )
            assertEquals(PermissionOutcome.Selected("once"), allowed.outcome)

            viewModel.dispatch(AgentIntent.SetPermission(PermissionKind.RUN, PermissionPolicy.NEVER))
            runCurrent()
            val rejected = viewModel.requestPermission(runRequest("never", allowOnce = true, rejectAlways = true))
            assertEquals(PermissionOutcome.Selected("reject-always"), rejected.outcome)
            assertTrue(approvalIds(viewModel).isEmpty())
        }

    @Test
    fun staleSessionCallbacksAreRejectedBeforeAccess() =
        runTest {
            val viewModel = streamingViewModel()
            files["/proj/src/Reader.kt"] = "old"
            val staleWrite = WriteTextFileRequest("old-session", "/proj/src/Reader.kt", "new")
            kotlin.test.assertFailsWith<AcpRequestException> {
                viewModel.writeTextFile(staleWrite)
            }
            kotlin.test.assertFailsWith<AcpRequestException> {
                viewModel.requestPermission(runRequest("stale").copy(sessionId = "old-session"))
            }
            assertEquals("old", files["/proj/src/Reader.kt"])
            assertTrue(approvalIds(viewModel).isEmpty())
        }

    @Test
    fun writesProtectDirtyEditorsAndReloadCleanBuffers() =
        runTest {
            val path = "/proj/src/Reader.kt"
            files[path] = "old"
            val reloaded = mutableListOf<List<String>>()
            var dirty = true
            val viewModel =
                streamingViewModel(
                    isEditorDirty = { dirty },
                    onWorkspaceFilesChanged = { reloaded += it },
                )
            viewModel.dispatch(AgentIntent.SetPermission(PermissionKind.EDIT, PermissionPolicy.AUTO))
            runCurrent()
            kotlin.test.assertFailsWith<AcpRequestException> {
                viewModel.writeTextFile(WriteTextFileRequest("s1", path, "dirty overwrite"))
            }
            assertEquals("old", files[path])
            assertTrue(reloaded.isEmpty())

            dirty = false
            viewModel.writeTextFile(WriteTextFileRequest("s1", path, "agent content"))
            assertEquals("agent content", files[path])
            assertEquals(listOf(listOf(path)), reloaded)
        }

    private val javaPath = "/proj/src/Names.java"
    private val opened = mutableListOf<EditorIntent>()
    private var openBuffer: String? = null
    private val javaDraft = "class Names {\r\n    Object names = java.util.List.of(1, 2);\r\n}"

    private suspend fun AgentSessionViewModel.previewApproval(id: String): JavaFixPreview {
        val offset = approval(this, id).javaFixLocations.keys.first()
        dispatch(AgentIntent.PreviewApprovalFix(id, offset))
        state.first { approval(this, id).javaFixPreview?.diffs?.isNotEmpty() == true }
        return requireNotNull(approval(this, id).javaFixPreview)
    }

    private suspend fun AgentSessionViewModel.previewTogether(
        id: String,
        offsets: Set<Int> = approval(this, id).javaFixLocations.keys,
    ): JavaFixPreview {
        val previous = approval(this, id).javaFixPreview?.id
        dispatch(AgentIntent.PreviewApprovalFixes(id, offsets))
        state.first {
            val current = approval(this, id).javaFixPreview
            current != null && current.id != previous && !current.title.startsWith("Checking")
        }
        return requireNotNull(approval(this, id).javaFixPreview)
    }

    private val pagedDraft =
        "class Names { void f() {\r\n" + (1..7).joinToString("\r\n") { "    var n$it = $it;" } + "\r\n} }"

    @Test
    fun approvalLinksOpenOnlyVisibleFindingsInTheSameSeparateDraft() =
        runTest {
            val records = (1..5).joinToString("\r\n") { "    record R$it() {}" }
            val draft = "class Names {\r\n$records\r\n    /*😀*/ record End() {}\r\n}"
            val vm = streamingViewModel()
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val first = approval(vm, id)
            assertTrue(first.javaFixLocations.isEmpty())
            val link = requireNotNull(first.javaFindings).entries.first()
            val last = AgentIntent.OpenJavaApprovalFinding(id, draft.lastIndexOf("record"))
            vm.dispatch(last)
            vm.dispatch(AgentIntent.OpenJavaApprovalFinding(id, link.offset))
            runCurrent()
            val tab = assertIs<EditorIntent.OpenVirtualDocument>(opened.single())
            assertEquals(TextPosition(1, 4), tab.position)
            assertEquals("Proposed Names.java", tab.name)
            assertTrue(tab.uri.value.startsWith("agent-proposal://"))
            assertEquals(draft, tab.content)
            vm.dispatch(AgentIntent.ShowJavaApprovalPage(id, 2))
            vm.dispatch(AgentIntent.OpenJavaApprovalFinding(id, link.offset))
            vm.dispatch(last)
            runCurrent()
            val firstMark = requireNotNull(tab.highlight)
            assertEquals(OffsetRange(link.offset, link.offset + "record".length), firstMark.range)
            assertContains(firstMark.message, "Requires Java 16+")
            val lastMark = firstMark.copy(range = OffsetRange(last.offset, last.offset + "record".length))
            assertEquals(
                listOf<EditorIntent>(tab, tab.copy(position = TextPosition(6, 11), highlight = lastMark)),
                opened,
            )
            assertFalse(write.isCompleted)
            assertFalse(javaPath in files)
            vm.dispatch(AgentIntent.SelectApproval(id, "allow"))
            write.await()
            vm.dispatch(last)
            runCurrent()
            assertEquals(2, opened.size)
            assertEquals(null, approval(vm, id).javaFindings)
        }

    @Test
    fun approvalCanCorrectALaterPageEvenWhenTheFirstPageHasNoFixes() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val records = (1..5).joinToString("\n") { "    record R$it() {}" }
            val draft = "class Names {\n$records\n    Object names = java.util.List.of(1, 2);\n}"
            val vm = streamingViewModel()
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val first = approval(vm, id)
            assertEquals(JavaFindingPage(1, 6), first.javaFindingPage)
            assertTrue(first.javaFixLocations.isEmpty())
            assertTrue(first.canWriteJavaFix)
            vm.dispatch(AgentIntent.ShowJavaApprovalPage(id, 2))
            runCurrent()
            val second = approval(vm, id)
            assertEquals(JavaFindingPage(2, 6), second.javaFindingPage)
            assertEquals(setOf(draft.indexOf("of(")), second.javaFixLocations.keys)
            assertContains(second.javaWarning.orEmpty(), "java.util.List.of")
            assertFalse("Records" in second.javaWarning.orEmpty())
            val old = vm.previewTogether(id)
            assertEquals(1, old.fixCount, old.title)
            vm.dispatch(AgentIntent.ShowJavaApprovalPage(id, 1))
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, old.id))
            runCurrent()
            assertEquals(first, approval(vm, id))
            assertFalse(write.isCompleted)
            assertFalse(javaPath in files)
            vm.dispatch(AgentIntent.ShowJavaApprovalPage(id, 2))
            runCurrent()
            val preview = vm.previewApproval(id)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            write.await()
            assertContains(files.getValue(javaPath), "unmodifiableList")
            assertContains(files.getValue(javaPath), records)
            assertEquals(null, approval(vm, id).javaFindingPage)
        }

    @Test
    fun externalPermissionPagesRemainPreviewOnlyAndRejectHiddenOffsets() =
        runTest {
            val vm = streamingViewModel()
            val input =
                buildJsonObject {
                    put("file_path", javaPath)
                    put("content", pagedDraft)
                }
            val id = "external-pages"
            val request =
                RequestPermissionRequest(
                    "s1",
                    PermissionToolCall(id, rawInput = input),
                    listOf(PermissionOption("deny", "Deny", PermissionOptionKind.REJECT_ONCE)),
                )
            val response = async { vm.requestPermission(request) }
            vm.state.first { id in approvalIds(vm) }
            val first = approval(vm, id)
            vm.dispatch(AgentIntent.ShowJavaApprovalPage(id, Int.MAX_VALUE))
            runCurrent()
            assertEquals(first, approval(vm, id))
            vm.dispatch(AgentIntent.ShowJavaApprovalPage(id, 2))
            vm.dispatch(AgentIntent.PreviewApprovalFix(id, first.javaFixLocations.keys.first()))
            runCurrent()
            val second = approval(vm, id)
            assertEquals(JavaFindingPage(2, 7), second.javaFindingPage)
            assertFalse(second.canWriteJavaFix)
            assertEquals(null, second.javaFixPreview)
            val preview = vm.previewTogether(id)
            assertEquals(2, preview.fixCount)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            runCurrent()
            assertFalse(response.isCompleted)
            vm.dispatch(AgentIntent.SelectApproval(id, "deny"))
            assertEquals(PermissionOutcome.Selected("deny"), response.await().outcome)
            assertFalse(javaPath in files)
        }

    @Test
    fun oneWriteIncludesVerifiedSyntaxAndApiFixesOnSharedAndDistantLines() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val writes = mutableListOf<String>()
            val vm = streamingViewModel(onWorkspaceFilesChanged = { writes += files.getValue(javaPath) })
            val line = "    void f() { var n = 1; var m = 2L; }"
            val gap = "    // untouched " + "x".repeat(9000)
            val api = "    Object names = java.util.List.of(1, 2);"
            val draft = listOf("class Names {", line, gap, api, "}").joinToString("\r\n")
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val preview = vm.previewTogether(id)
            assertEquals(3, preview.fixCount, preview.title)
            assertEquals(3, preview.selectedOffsets.size)
            assertEquals(listOf(line, api), preview.diffs.map { it.before })
            assertEquals(
                2,
                preview.diffs
                    .first()
                    .labels.size,
            )
            assertEquals("    void f() { int n = 1; long m = 2L; }", preview.diffs.first().after)
            assertContains(preview.diffs.last().after, "unmodifiableList(java.util.Arrays.asList(1, 2))")
            assertEquals(null, preview.remainingWarning)
            assertTrue(writes.isEmpty())
            assertFalse(javaPath in files)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            write.await()
            val expected = preview.diffs.fold(draft) { text, diff -> text.replace(diff.before, diff.after) }
            assertEquals(listOf(expected), writes)
            assertEquals(expected, files[javaPath])
            assertEquals("Approved with 3 Java fixes", approval(vm, id).decisionLabel)
        }

    @Test
    fun changingBatchSelectionInvalidatesThePreviousApprovalAndKeepsUnsafeCalls() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val draft =
                """
                class Names {
                    Object safe = java.util.List.of(1, 2);
                    Object unsafe = java.util.Set.of(1, 1);
                    void f() { var x = 1; var y = 2L; }
                }
                """.trimIndent()
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val first = vm.previewTogether(id)
            assertEquals(4, first.selectedOffsets.size)
            assertEquals(3, first.fixCount, first.title)
            assertContains(first.remainingWarning.orEmpty(), "java.util.Set.of")
            val selected = setOf(draft.indexOf("var x"), draft.indexOf("var y"))
            val second = vm.previewTogether(id, selected)
            assertEquals(2, second.fixCount)
            assertContains(second.remainingWarning.orEmpty(), "java.util.List.of")
            assertContains(second.remainingWarning.orEmpty(), "java.util.Set.of")
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, first.id))
            runCurrent()
            assertFalse(write.isCompleted)
            assertFalse(javaPath in files)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, second.id))
            write.await()
            assertEquals(draft.replace("var x", "int x").replace("var y", "long y"), files[javaPath])
            val review = vm.state.first { javaPath in it.javaReviewWarnings }
            assertEquals(second.remainingWarning, review.javaReviewWarnings[javaPath])
        }

    @Test
    fun nestedRewritesLeaveTheOuterCallForAnotherReview() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val draft = """class Names { Object a = java.util.List.of((String) "x".repeat(2)); }"""
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val preview = vm.previewTogether(id)
            assertEquals(2, preview.selectedOffsets.size)
            assertEquals(1, preview.fixCount)
            assertContains(preview.remainingWarning.orEmpty(), "java.util.List.of")
            val after = preview.diffs.single().after
            assertContains(after, "java.util.List.of((String) java.lang.String.join")
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            write.await()
            assertEquals(after, files[javaPath])
        }

    @Test
    fun oversizedCombinedPreviewRequiresANarrowerSelection() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val padding = " ".repeat(4200)
            val draft = "class Names { void f() {\n${padding}var n = 1;\n${padding}var m = 2L;\n} }"
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val preview = vm.previewTogether(id)
            assertEquals(0, preview.fixCount)
            assertContains(preview.title, "too large")
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            runCurrent()
            assertFalse(write.isCompleted)
            val smaller = vm.previewTogether(id, setOf(draft.indexOf("var m")))
            assertEquals(1, smaller.fixCount)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, smaller.id))
            write.await()
            assertEquals(draft.replace("var m", "long m"), files[javaPath])
        }

    @Test
    fun batchWithNoSafeChangesCannotBeWritten() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val draft = "class Names { Object a = java.util.Set.of(1, 1); Object b = java.util.Set.of(2, 2); }"
            val write =
                async {
                    kotlin.test.assertFailsWith<AcpRequestException> {
                        vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft))
                    }
                }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            vm.dispatch(AgentIntent.PreviewApprovalFixes(id, setOf(-1)))
            runCurrent()
            assertEquals(null, approval(vm, id).javaFixPreview)
            val preview = vm.previewTogether(id)
            assertEquals(0, preview.fixCount)
            assertContains(preview.title, "No verified fix")
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            runCurrent()
            assertFalse(write.isCompleted)
            vm.dispatch(AgentIntent.SelectApproval(id, "reject"))
            write.await()
            assertFalse(javaPath in files)
        }

    @Test
    fun approvedCorrectionIsTheOnlyWriteAndTheCheckpointRecognizesIt() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val peer = ApprovalTransport()
            val writes = mutableListOf<String>()
            val vm = streamingViewModel(peer, onWorkspaceFilesChanged = { writes += files.getValue(javaPath) })
            val old = "class Names {}"
            files[javaPath] = old
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, javaDraft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            assertTrue(approval(vm, id).canWriteJavaFix)
            val preview = vm.previewApproval(id)
            val diff = preview.diffs.single()
            assertContains(diff.after, "unmodifiableList")
            assertEquals(null, preview.remainingWarning)
            assertEquals(old, files[javaPath])
            assertTrue(writes.isEmpty())
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            write.await()
            val corrected = javaDraft.replace(diff.before, diff.after)
            assertEquals(listOf(corrected), writes)
            assertEquals(corrected, files[javaPath])
            assertEquals("Approved with Java fix", approval(vm, id).decisionLabel)
            assertEquals(null, approval(vm, id).javaFixPreview)
            assertTrue(approval(vm, id).javaFixLocations.isEmpty())
            assertTrue(
                vm.state.value.reviewFileHunks
                    .getValue(javaPath)
                    .single()
                    .newLines
                    .contains(diff.after),
            )
            peer.release.complete(Unit)
            vm.state.first { !it.isStreaming }
            val user =
                vm.state.value.turns
                    .filterIsInstance<Turn.User>()
                    .single()
            vm.dispatch(AgentIntent.RestoreCheckpoint(user.id))
            runCurrent()
            vm.applyPreview()
            runCurrent()
            assertEquals(old, files[javaPath])
        }

    private suspend fun AgentSessionViewModel.reportJavaDiff(
        id: String,
        proposed: String,
        original: String? = null,
    ) {
        val diff = ToolCallContent(type = "diff", path = javaPath, oldText = original, newText = proposed)
        sessionUpdate(
            SessionNotification(
                sessionId = "s1",
                update =
                    SessionUpdate.ToolCallStart(
                        toolCallId = id,
                        title = "Write Names.java",
                        kind = ToolKind.EDIT,
                        status = ToolCallStatus.IN_PROGRESS,
                        content = listOf(diff),
                    ),
            ),
        )
    }

    @Test
    fun matchingDiffCardsShowTheSavedCorrectionRegardlessOfNotificationOrder() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()

            vm.reportJavaDiff("early", javaDraft)
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, javaDraft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val preview = vm.previewApproval(id)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            write.await()
            vm.reportJavaDiff("late", javaDraft)
            vm.reportJavaDiff("another", "class Other {}")
            val diffs =
                vm.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .flatMap { it.blocks }
                    .filterIsInstance<Block.Diff>()
            assertEquals(3, diffs.size)
            for (diff in diffs.take(2)) {
                assertEquals(javaDraft, diff.newText)
                assertTrue(diff.lines.any { "unmodifiableList" in it.text })
            }
            assertEquals(
                "class Other {}",
                diffs
                    .last()
                    .lines
                    .single()
                    .text,
            )
        }

    @Test
    fun correctedDraftShowsRemainingFindingsAndRechecksThemAfterWriting() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val draft = "class Names { void f() { var n = 1; } Object names = java.util.List.of(); }"
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val preview = vm.previewApproval(id)
            assertContains(preview.remainingWarning.orEmpty(), "java.util.List.of")
            assertFalse(javaPath in files)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            write.await()
            assertEquals(draft.replace("var", "int"), files[javaPath])
            val review = vm.state.first { javaPath in it.javaReviewWarnings }
            assertEquals(preview.remainingWarning, review.javaReviewWarnings[javaPath])
        }

    @Test
    fun cancelledPreviewAndOldClicksCannotChangeAnOriginalApproval() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val write = async { vm.writeTextFile(WriteTextFileRequest("s1", javaPath, javaDraft)) }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val first = vm.previewApproval(id)
            vm.dispatch(AgentIntent.CancelApprovalFix(id, first.id))
            runCurrent()
            assertEquals(null, approval(vm, id).javaFixPreview)
            val second = vm.previewApproval(id)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, first.id))
            runCurrent()
            assertEquals(second, approval(vm, id).javaFixPreview)
            assertFalse(write.isCompleted)
            assertFalse(javaPath in files)
            vm.dispatch(AgentIntent.SelectApproval(id, "allow"))
            write.await()
            assertEquals(javaDraft, files[javaPath])
        }

    @Test
    fun externalPermissionCanPreviewButOnlyAnOfferedOptionCanResolveIt() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val input =
                buildJsonObject {
                    put("file_path", javaPath)
                    put("content", javaDraft)
                }
            val request =
                RequestPermissionRequest(
                    "s1",
                    PermissionToolCall("external", rawInput = input),
                    listOf(PermissionOption("reject-one", "Deny", PermissionOptionKind.REJECT_ONCE)),
                )
            val response = async { vm.requestPermission(request) }
            vm.state.first { "external" in approvalIds(vm) }
            val preview = vm.previewApproval("external")
            assertFalse(approval(vm, "external").canWriteJavaFix)
            vm.dispatch(AgentIntent.WriteWithJavaFix("external", preview.id))
            runCurrent()
            assertFalse(response.isCompleted)
            vm.dispatch(AgentIntent.SelectApproval("external", "reject-one"))
            assertEquals(PermissionOutcome.Selected("reject-one"), response.await().outcome)
            assertFalse(javaPath in files)
        }

    @Test
    fun staleFileLevelOrUnsavedChangesRejectCorrectedWrites() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            var dirty = false
            val vm = streamingViewModel(isEditorDirty = { dirty })
            val request = WriteTextFileRequest("s1", javaPath, javaDraft)
            for (reason in listOf("disk", "level", "dirty")) {
                dirty = false
                javaLevel = javaLevel.copy(version = "8")
                files.remove(javaPath)
                val previous = approvalIds(vm)
                val write =
                    async {
                        kotlin.test.assertFailsWith<AcpRequestException> { vm.writeTextFile(request) }
                    }
                vm.state.first { approvalIds(vm).size > previous.size }
                val id = (approvalIds(vm) - previous.toSet()).single()
                val preview = vm.previewApproval(id)
                when (reason) {
                    "disk" -> files[javaPath] = "class Manual {}"
                    "level" -> javaLevel = javaLevel.copy(version = "17")
                    "dirty" -> dirty = true
                }
                vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
                write.await()
                assertEquals(if (reason == "disk") "class Manual {}" else null, files[javaPath])
            }
        }

    @Test
    fun stopDiscardsAnApprovalPreviewAndDeniesLateConfirmation() =
        runTest {
            javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
            val vm = streamingViewModel()
            val write =
                async {
                    kotlin.test.assertFailsWith<AcpRequestException> {
                        vm.writeTextFile(WriteTextFileRequest("s1", javaPath, javaDraft))
                    }
                }
            vm.state.first { approvalIds(vm).isNotEmpty() }
            val id = approvalIds(vm).single()
            val preview = vm.previewApproval(id)
            vm.dispatch(AgentIntent.Stop)
            vm.dispatch(AgentIntent.WriteWithJavaFix(id, preview.id))
            write.await()
            assertEquals("Cancelled", approval(vm, id).decisionLabel)
            assertEquals(null, approval(vm, id).javaFixPreview)
            assertFalse(javaPath in files)
        }

    private suspend fun TestScope.pendingJavaReview(
        draft: String = javaDraft,
        reportDiff: Boolean = false,
        dirty: (String) -> Boolean = { false },
        reload: (List<String>) -> Unit = {},
    ): AgentSessionViewModel {
        javaLevel = javaLevel.copy(platformApi = PlatformApi(8))
        val peer = ApprovalTransport()
        val vm = streamingViewModel(peer, dirty, reload)
        vm.dispatch(AgentIntent.SetPermission(PermissionKind.EDIT, PermissionPolicy.AUTO))
        runCurrent()
        if (reportDiff) vm.reportJavaDiff("edit", draft, files[javaPath])
        vm.writeTextFile(WriteTextFileRequest("s1", javaPath, draft))
        vm.state.first { javaPath in it.javaReviewWarnings }
        vm.dispatch(AgentIntent.ShowReview)
        runCurrent()
        val offset =
            vm.state.value.javaFixLocations
                .getValue(javaPath)
                .keys
                .first()
        vm.dispatch(AgentIntent.ShowJavaReviewPage(javaPath, 2))
        vm.dispatch(AgentIntent.PreviewJavaFix(javaPath, offset))
        vm.dispatch(
            AgentIntent.PreviewJavaFixes(
                javaPath,
                vm.state.value.javaFixLocations
                    .getValue(javaPath)
                    .keys,
            ),
        )
        runCurrent()
        assertEquals(null, vm.state.value.javaFixPreview)
        peer.release.complete(Unit)
        vm.state.first { !it.isStreaming }
        return vm
    }

    private suspend fun AgentSessionViewModel.previewFix(): JavaFixPreview {
        val offset =
            state.value.javaFixLocations
                .getValue(javaPath)
                .keys
                .first()
        dispatch(AgentIntent.PreviewJavaFix(javaPath, offset))
        return requireNotNull(state.first { it.javaFixPreview?.diffs?.isNotEmpty() == true }.javaFixPreview)
    }

    private val reviewDraft =
        """
        class Names {
            void f() { var x = 1; var y = 2L; }
            Object values = java.util.List.of(1, 2);
        }
        """.trimIndent().replace("\n", "\r\n")

    private suspend fun AgentSessionViewModel.previewReviewBatch(
        offsets: Set<Int> =
            state.value.javaFixLocations
                .getValue(javaPath)
                .keys,
    ): JavaFixPreview {
        val previous = state.value.javaFixPreview?.id
        dispatch(AgentIntent.PreviewJavaFixes(javaPath, offsets))
        val checked =
            state.first {
                val preview = it.javaFixPreview
                preview != null && preview.id != previous && preview.diffs.isNotEmpty()
            }
        return requireNotNull(checked.javaFixPreview)
    }

    @Test
    fun reviewLinksCheckTheCurrentPageDiskAndOpenBuffer() =
        runTest {
            val vm = pendingJavaReview(pagedDraft)
            val offset = pagedDraft.lastIndexOf("var")
            val jump = AgentIntent.OpenJavaReviewFinding(javaPath, offset)
            vm.dispatch(jump)
            vm.dispatch(AgentIntent.ShowJavaReviewPage(javaPath, 2))
            vm.dispatch(jump.copy(path = "/outside/Names.java"))
            vm.dispatch(jump.copy(offset = offset + 1))
            vm.dispatch(jump)
            runCurrent()
            val intent = assertIs<EditorIntent.NavigateTo>(opened.single())
            assertEquals(javaPath, intent.path)
            assertEquals(TextPosition(7, 4), intent.position)
            val mark = requireNotNull(intent.highlight)
            assertEquals(OffsetRange(offset, offset + 3), mark.range)
            assertContains(mark.message, "Requires Java 10+")
            assertContains(mark.message, "Build level Java 8")
            openBuffer = "unsaved"
            vm.dispatch(jump)
            runCurrent()
            openBuffer = null
            files[javaPath] = "external edit"
            vm.dispatch(jump)
            runCurrent()
            assertEquals(1, opened.size)
            assertContains(
                vm.state.value.reviewNotice
                    .orEmpty(),
                "file changed",
            )
            assertEquals("external edit", files[javaPath])
        }

    @Test
    fun reviewPagesDiscardOldPreviewsAndRestartAfterApplyingLaterFixes() =
        runTest {
            val original = "class Names {}"
            files[javaPath] = original
            val vm = pendingJavaReview(pagedDraft, reportDiff = true)
            val first = vm.state.value
            assertEquals(JavaFindingPage(1, 7), first.javaReviewPages[javaPath])
            val old = vm.previewFix()
            vm.dispatch(AgentIntent.ShowJavaReviewPage(javaPath, 0))
            vm.dispatch(AgentIntent.ShowJavaReviewPage(javaPath, 3))
            runCurrent()
            assertEquals(old, vm.state.value.javaFixPreview)
            vm.dispatch(AgentIntent.ShowJavaReviewPage(javaPath, 2))
            vm.dispatch(AgentIntent.ApplyJavaFix(old.id))
            vm.dispatch(AgentIntent.PreviewJavaFixes(javaPath, first.javaFixLocations.getValue(javaPath).keys))
            runCurrent()
            assertEquals(pagedDraft, files[javaPath])
            val second = vm.state.value
            assertEquals(null, second.javaFixPreview)
            assertEquals(JavaFindingPage(2, 7), second.javaReviewPages[javaPath])
            assertEquals(
                listOf("7:5", "8:5"),
                second.javaFixLocations
                    .getValue(javaPath)
                    .values
                    .toList(),
            )
            assertContains(second.javaReviewWarnings.getValue(javaPath), "7:5")
            val preview = vm.previewReviewBatch()
            assertEquals(2, preview.fixCount, preview.title)
            vm.dispatch(AgentIntent.ApplyJavaFix(preview.id))
            val refreshed = vm.state.first { it.javaFixLocations[javaPath]?.size == 5 }
            assertTrue(javaPath !in refreshed.javaReviewPages)
            assertEquals(first.javaFixLocations, refreshed.javaFixLocations)
            assertEquals(pagedDraft.replace("var n6", "int n6").replace("var n7", "int n7"), files[javaPath])
            vm.dispatch(AgentIntent.DismissReviewFile(javaPath))
            runCurrent()
            assertEquals(original, files[javaPath])
        }

    @Test
    fun reviewBatchWritesOnlyTheLatestSelectionAndPreservesTheCheckpoint() =
        runTest {
            val original = "class Names {}"
            files[javaPath] = original
            val reloads = mutableListOf<String>()
            val vm = pendingJavaReview(reviewDraft, reload = { reloads.addAll(it) })
            reloads.clear()
            val all = vm.previewReviewBatch()
            assertEquals(3, all.fixCount)
            assertEquals(2, all.diffs.size)
            assertEquals(null, all.remainingWarning)
            val chosen = setOf(reviewDraft.indexOf("var x"), reviewDraft.indexOf("var y"))
            val selected = vm.previewReviewBatch(chosen)
            assertEquals(2, selected.fixCount)
            assertEquals(chosen, selected.selectedOffsets)
            assertContains(selected.remainingWarning.orEmpty(), "java.util.List.of")
            vm.dispatch(AgentIntent.ApplyJavaFix(all.id))
            runCurrent()
            assertEquals(reviewDraft, files[javaPath])
            assertTrue(reloads.isEmpty())
            vm.dispatch(AgentIntent.ApplyJavaFix(selected.id))
            vm.dispatch(AgentIntent.ApplyJavaFix(selected.id))
            runCurrent()
            val corrected = reviewDraft.replace("var x", "int x").replace("var y", "long y")
            assertEquals(corrected, files[javaPath])
            assertEquals(listOf(javaPath), reloads)
            val review = vm.state.first { javaPath in it.javaReviewWarnings }
            assertEquals(null, review.javaFixPreview)
            assertEquals(selected.remainingWarning, review.javaReviewWarnings[javaPath])
            assertEquals("Applied 2 Java fixes to Names.java.", review.reviewNotice)
            assertEquals(
                listOf(original),
                review.reviewFileHunks
                    .getValue(javaPath)
                    .single()
                    .oldLines,
            )
            val turn = review.turns.filterIsInstance<Turn.User>().single()
            vm.dispatch(AgentIntent.RestoreCheckpoint(turn.id))
            runCurrent()
            vm.applyPreview()
            runCurrent()
            assertEquals(original, files[javaPath])
        }

    @Test
    fun keepAfterBatchRetainsTheCorrections() = reviewBatchDecision(keep = true)

    @Test
    fun revertAfterBatchRestoresThePreAgentFile() = reviewBatchDecision(keep = false)

    private fun reviewBatchDecision(keep: Boolean) =
        runTest {
            val original = "class Names {}"
            files[javaPath] = original
            val vm = pendingJavaReview(reviewDraft, reportDiff = true)

            fun card() =
                vm.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .flatMap { it.blocks }
                    .filterIsInstance<Block.Diff>()
                    .single()
            val preview = vm.previewReviewBatch()
            vm.dispatch(AgentIntent.ApplyJavaFix(preview.id))
            runCurrent()
            val corrected = files.getValue(javaPath)
            assertContains(corrected, "long y")
            assertContains(corrected, "unmodifiableList")
            assertEquals(DiffDecision.PROPOSED, card().decision)
            assertTrue(card().lines.any { "unmodifiableList" in it.text })
            vm.dispatch(if (keep) AgentIntent.AcceptReviewFile(javaPath) else AgentIntent.DismissReviewFile(javaPath))
            runCurrent()
            assertEquals(if (keep) corrected else original, files[javaPath])
            assertEquals(if (keep) DiffDecision.ACCEPTED else DiffDecision.REJECTED, card().decision)
            assertTrue(javaPath !in vm.state.value.reviewFileHunks)
        }

    @Test
    fun reviewBatchRejectsUnknownOffsetsCancelledPreviewsAndChangedFiles() =
        runTest {
            val vm = pendingJavaReview(reviewDraft)
            val offsets =
                vm.state.value.javaFixLocations
                    .getValue(javaPath)
                    .keys
            vm.dispatch(AgentIntent.PreviewJavaFixes(javaPath, offsets + -1))
            runCurrent()
            assertEquals(null, vm.state.value.javaFixPreview)
            val first = vm.previewReviewBatch()
            vm.dispatch(AgentIntent.CancelJavaFix(first.id))
            vm.dispatch(AgentIntent.ApplyJavaFix(first.id))
            runCurrent()
            assertEquals(null, vm.state.value.javaFixPreview)
            assertEquals(reviewDraft, files[javaPath])
            val second = vm.previewReviewBatch()
            files[javaPath] = "class Manual {}"
            vm.dispatch(AgentIntent.ApplyJavaFix(second.id))
            runCurrent()
            assertEquals("class Manual {}", files[javaPath])
            assertContains(
                vm.state.value.reviewNotice
                    .orEmpty(),
                "changed",
            )
        }

    @Test
    fun reviewFixPreservesThePendingBaselineAndCheckpoint() =
        runTest {
            val original = "class Names {}"
            files[javaPath] = original
            val reloaded = mutableListOf<String>()
            val vm = pendingJavaReview(reload = { reloaded.addAll(it) })
            val preview = vm.previewFix()
            val diff = preview.diffs.single()
            assertEquals("    Object names = java.util.List.of(1, 2);", diff.before)
            assertContains(diff.after, "unmodifiableList(java.util.Arrays.asList(1, 2))")
            assertEquals(javaDraft, files[javaPath])
            reloaded.clear()
            vm.dispatch(AgentIntent.ApplyJavaFix(preview.id))
            vm.dispatch(AgentIntent.ApplyJavaFix(preview.id))
            runCurrent()
            assertEquals(javaDraft.replace(diff.before, diff.after), files[javaPath])
            assertEquals(listOf(javaPath), reloaded)
            assertEquals(null, vm.state.value.javaFixPreview)
            assertTrue(javaPath !in vm.state.value.javaReviewWarnings)
            val hunk =
                vm.state.value.reviewFileHunks
                    .getValue(javaPath)
                    .single()
            assertEquals(listOf(original), hunk.oldLines)
            assertTrue(diff.after in hunk.newLines)
            val user =
                vm.state.value.turns
                    .filterIsInstance<Turn.User>()
                    .single()
            vm.dispatch(AgentIntent.RestoreCheckpoint(user.id))
            runCurrent()
            vm.applyPreview()
            runCurrent()
            assertEquals(original, files[javaPath])
        }

    @Test
    fun cancellationAndStaleClicksCannotApproveAnotherFix() =
        runTest {
            val draft = "class Names { void f() { var n = 1; } Object names = java.util.List.of(); }"
            val vm = pendingJavaReview(draft)
            val first = vm.previewFix()
            vm.dispatch(AgentIntent.CancelJavaFix(first.id))
            runCurrent()
            assertEquals(null, vm.state.value.javaFixPreview)
            val second = vm.previewFix()
            vm.dispatch(AgentIntent.ApplyJavaFix(first.id))
            runCurrent()
            assertEquals(draft, files[javaPath])
            assertEquals(second, vm.state.value.javaFixPreview)
            vm.dispatch(AgentIntent.ApplyJavaFix(second.id))
            runCurrent()
            assertEquals(draft.replace("var", "int"), files[javaPath])
            val updated = vm.state.first { javaPath in it.javaReviewWarnings }
            assertEquals(
                listOf(files.getValue(javaPath).indexOf("of(")),
                updated.javaFixLocations
                    .getValue(javaPath)
                    .keys
                    .toList(),
            )
            val last = vm.previewFix()
            vm.dispatch(AgentIntent.HideReview)
            vm.dispatch(AgentIntent.ApplyJavaFix(last.id))
            runCurrent()
            assertEquals(null, vm.state.value.javaFixPreview)
            assertEquals(draft.replace("var", "int"), files[javaPath])
        }

    @Test
    fun changedLevelDirtyEditorAndDivergentDiskBlockWrites() =
        runTest {
            var dirty = false
            val vm = pendingJavaReview(dirty = { dirty })
            val first = vm.previewFix()
            dirty = true
            vm.dispatch(AgentIntent.ApplyJavaFix(first.id))
            runCurrent()
            assertContains(
                vm.state.value.reviewNotice
                    .orEmpty(),
                "unsaved",
            )
            assertEquals(javaDraft, files[javaPath])
            dirty = false
            val second = vm.previewFix()
            files[javaPath] = "class Manual {}"
            vm.dispatch(AgentIntent.ApplyJavaFix(second.id))
            runCurrent()
            assertContains(
                vm.state.value.reviewNotice
                    .orEmpty(),
                "changed",
            )
            assertEquals("class Manual {}", files[javaPath])
            files[javaPath] = javaDraft
            val third = vm.previewFix()
            javaLevel = javaLevel.copy(version = "17", platformApi = PlatformApi(17))
            vm.dispatch(AgentIntent.ApplyJavaFix(third.id))
            runCurrent()
            assertContains(
                vm.state.value.reviewNotice
                    .orEmpty(),
                "build level",
            )
            assertEquals(javaDraft, files[javaPath])
            vm.refreshJavaReview()
            assertEquals(null, vm.state.value.javaFixPreview)
            assertTrue(
                vm.state.value.javaFixLocations
                    .isEmpty(),
            )
        }

    @Test
    fun failedWriteLeavesPendingReviewUnchanged() =
        runTest {
            val vm = pendingJavaReview()
            val preview = vm.previewFix()
            coEvery { fileSystem.writeText(javaPath, any(), any()) } returns
                Result.failure(IllegalStateException("read only"))
            vm.dispatch(AgentIntent.ApplyJavaFix(preview.id))
            runCurrent()
            assertContains(
                vm.state.value.reviewNotice
                    .orEmpty(),
                "read only",
            )
            assertEquals(javaDraft, files[javaPath])
            assertTrue(javaPath in vm.state.value.javaReviewWarnings)
        }

    @Test
    fun multilineMapPreviewShowsTheCompleteRewriteAndPreservesLineEndings() =
        runTest {
            val draft = "class Names {\r\n    Object m = java.util.Map.of(1, 2,\r\n        3, 4);\r\n}"
            val vm = pendingJavaReview(draft)
            val preview = vm.previewFix()
            val diff = preview.diffs.single()
            assertEquals("    Object m = java.util.Map.of(1, 2,\r\n        3, 4);", diff.before)
            assertContains(diff.after, "unmodifiableMap")
            assertContains(diff.after, "Collectors.toMap")
            vm.dispatch(AgentIntent.ApplyJavaFix(preview.id))
            runCurrent()
            assertEquals(draft.replace(diff.before, diff.after), files[javaPath])
            assertFalse(files.getValue(javaPath).replace("\r\n", "").contains('\n'))
        }

    @Test
    fun unsafeReplacementHasNoApplyAction() =
        runTest {
            val draft = "class Names { Object names = java.util.Set.of(1, 1); }"
            val vm = pendingJavaReview(draft)
            vm.dispatch(AgentIntent.PreviewJavaFix(javaPath, draft.indexOf("of(")))
            val state = vm.state.first { it.javaFixPreview?.title?.contains("No verified fix") == true }
            val preview = requireNotNull(state.javaFixPreview)
            assertTrue(preview.diffs.isEmpty())
            vm.dispatch(AgentIntent.ApplyJavaFix(preview.id))
            runCurrent()
            assertEquals(draft, files[javaPath])
        }

    private fun TestScope.streamingViewModel(
        agent: ApprovalTransport = ApprovalTransport(),
        isEditorDirty: (String) -> Boolean = { false },
        onWorkspaceFilesChanged: (List<String>) -> Unit = {},
    ): AgentSessionViewModel {
        val viewModel = viewModel(agent, isEditorDirty, onWorkspaceFilesChanged)
        viewModel.dispatch(AgentIntent.EnsureConnected)
        runCurrent()
        viewModel.dispatch(AgentIntent.Send("Build it"))
        runCurrent()
        assertTrue(viewModel.state.value.isStreaming)
        return viewModel
    }

    private fun viewModel(
        agent: ApprovalTransport,
        isEditorDirty: (String) -> Boolean = { false },
        onWorkspaceFilesChanged: (List<String>) -> Unit = {},
    ): AgentSessionViewModel =
        AgentSessionViewModel(
            projectPath = "/proj",
            fileSystem = fileSystem,
            transportFactory = { agent },
            javaBuildLevel = { javaLevel },
            openJavaFinding = { opened += it },
            openDocumentContent = { openBuffer },
            isEditorDirty = isEditorDirty,
            onWorkspaceFilesChanged = onWorkspaceFilesChanged,
        ).also { viewModels += it }

    private fun approval(
        viewModel: AgentSessionViewModel,
        id: String,
    ): Block.Approval =
        viewModel.state.value.turns
            .filterIsInstance<Turn.Agent>()
            .flatMap { it.blocks }
            .filterIsInstance<Block.Approval>()
            .single { it.id == id }

    private fun approvalIds(viewModel: AgentSessionViewModel): List<String> =
        viewModel.state.value.turns
            .filterIsInstance<Turn.Agent>()
            .flatMap { it.blocks }
            .filterIsInstance<Block.Approval>()
            .map { it.id }

    private fun runRequest(
        callId: String,
        allowOnce: Boolean = false,
        allowAlways: Boolean = false,
        rejectOnce: Boolean = false,
        rejectAlways: Boolean = false,
    ): RequestPermissionRequest {
        val options = mutableListOf<PermissionOption>()
        if (allowOnce) options += PermissionOption("once", "Allow once", PermissionOptionKind.ALLOW_ONCE)
        if (allowAlways) options += PermissionOption("always", "Allow always", PermissionOptionKind.ALLOW_ALWAYS)
        if (rejectOnce) options += PermissionOption("reject-once", "Reject once", PermissionOptionKind.REJECT_ONCE)
        if (rejectAlways) {
            options +=
                PermissionOption("reject-always", "Reject always", PermissionOptionKind.REJECT_ALWAYS)
        }
        return RequestPermissionRequest(
            sessionId = "s1",
            toolCall =
                PermissionToolCall(
                    toolCallId = callId,
                    title = "Run command",
                    rawInput = buildJsonObject { put("command", "gradle test") },
                ),
            options = options,
        )
    }

    private fun AgentSessionViewModel.applyPreview() {
        val preview = state.value.checkpointPreview ?: return
        val paths =
            preview.plan.restore
                .map { it.first }
                .toSet()
        dispatch(AgentIntent.ApplyCheckpoint(preview, paths))
    }
}
