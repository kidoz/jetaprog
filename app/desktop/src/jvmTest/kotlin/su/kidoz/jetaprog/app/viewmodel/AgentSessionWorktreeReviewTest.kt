package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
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
import su.kidoz.jetaprog.app.agent.AgentBringOutcome
import su.kidoz.jetaprog.app.agent.AgentBroughtChange
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentHistoryStore
import su.kidoz.jetaprog.app.agent.AgentWorkspaceReviewSource
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.AgentWorktreeLauncher
import su.kidoz.jetaprog.app.agent.WorkspaceChange
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.BRING_BUSY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_DIRTY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_EMPTY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_FROM_WORKTREE_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_PENDING_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_UNAVAILABLE_NOTICE
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.DiffDecision
import su.kidoz.jetaprog.app.ui.agent.REVIEW_BUSY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.ReviewScope
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.WORKTREE_ALREADY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.WORKTREE_UNAVAILABLE_NOTICE
import su.kidoz.jetaprog.app.ui.agent.reviewFiles
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A scripted ACP peer. The prompt at [holdFrom] waits until [allow]. */
private class ReviewTransport(
    private val holdFrom: Int = Int.MAX_VALUE,
    private val sessionReady: CompletableDeferred<Unit>? = null,
    private val onPrompt: suspend (ReviewTransport) -> Unit = {},
) : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val prompts = mutableListOf<String>()
    private val gates = Channel<Unit>(Channel.UNLIMITED)
    private var promptCount = 0
    override val incoming: Flow<String> = inbound.receiveAsFlow()

    fun allow() {
        gates.trySend(Unit)
    }

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                reply(request, """{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}""")
            }

            "session/new" -> {
                sessionReady?.await()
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
                promptCount++
                onPrompt(this)
                if (promptCount >= holdFrom) gates.receive()
                reply(request, """{"stopReason":"end_turn"}""")
            }
        }
    }

    suspend fun diff(path: String = "/proj/src/Reader.kt") {
        inbound.send(
            """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":""" +
                """{"sessionUpdate":"tool_call","toolCallId":"edit","title":"Edit","kind":"edit",""" +
                """"status":"completed","content":[{"type":"diff","path":"$path",""" +
                """"oldText":"old","newText":"new"}]}}}""",
        )
    }

    suspend fun text(chunk: String) {
        val encoded = AcpConnection.defaultJson.encodeToString(chunk)
        inbound.send(
            """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":""" +
                """{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":$encoded}}}}""",
        )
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

/** `/worktree` opens one linked session, and `/review` decides the session diff locally. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentSessionWorktreeReviewTest {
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
    fun reviewWithoutChangesStaysLocal() =
        runTest {
            val viewModel = model()
            viewModel.dispatch(AgentIntent.Send("/review"))
            runCurrent()

            assertNull(viewModel.state.value.reviewNotice)
            assertTrue(viewModel.state.value.reviewVisible)
            assertEquals(ReviewScope.WORKSPACE, viewModel.state.value.reviewScope)
            assertEquals(
                "Workspace review is unavailable for this checkout.",
                viewModel.state.value.workspaceReview.error,
            )
        }

    @Test
    fun reviewAcceptsACitedFileWithoutAnotherPrompt() =
        runTest {
            val agent = ReviewTransport { it.diff() }
            val viewModel = model(agent)
            connect(viewModel)
            viewModel.dispatch(AgentIntent.Send("Edit the reader"))
            runCurrent()
            viewModel.dispatch(AgentIntent.Send("/review"))
            runCurrent()

            assertEquals(listOf("Edit the reader"), agent.prompts)
            assertTrue(viewModel.state.value.reviewVisible)
            assertNull(viewModel.state.value.reviewNotice)
            viewModel.dispatch(AgentIntent.AcceptReviewFile("/proj/src/Reader.kt"))
            runCurrent()

            val decision =
                viewModel.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .flatMap { it.blocks }
                    .filterIsInstance<Block.Diff>()
                    .single()
                    .decision
            assertEquals(DiffDecision.ACCEPTED, decision)
            assertEquals(1, agent.prompts.size)
        }

    @Test
    fun anArgumentStillGoesToTheAgent() =
        runTest {
            val agent = ReviewTransport()
            val viewModel = model(agent)
            connect(viewModel)
            viewModel.dispatch(AgentIntent.Send("/review the diff"))
            runCurrent()

            assertEquals(listOf("/review the diff"), agent.prompts)
            assertFalse(viewModel.state.value.reviewVisible)
        }

    @Test
    fun worktreeCommandCanCreateMultipleWorktrees() =
        runTest {
            val launcher = FakeLauncher(Result.success(AgentWorktree("/repo.worktrees/abc12345", "jetaprog/abc12345")))
            val opened = mutableListOf<String>()
            val viewModel =
                model(
                    launcher = launcher,
                    onReady = { opened += it.path },
                )
            viewModel.dispatch(AgentIntent.Send("/worktree"))
            runCurrent()
            viewModel.dispatch(AgentIntent.Send("/worktree"))
            runCurrent()

            assertEquals(2, launcher.calls)
            assertEquals(listOf("/repo.worktrees/abc12345", "/repo.worktrees/abc12345"), opened)
            assertNull(viewModel.state.value.worktreeNotice)
            assertTrue(agentPrompts(viewModel).isEmpty())
        }

    @Test
    fun aRunningTurnKeepsGoingWhileAWorktreeSessionOpens() =
        runTest {
            val launcher = FakeLauncher(Result.success(AgentWorktree("/repo.worktrees/abc12345", "jetaprog/abc12345")))
            val opened = mutableListOf<String>()
            val running = model(ReviewTransport(holdFrom = 1), launcher = launcher, onReady = { opened += it.path })
            connect(running)
            running.dispatch(AgentIntent.Send("Build it"))
            runCurrent()
            running.dispatch(AgentIntent.Send("/worktree"))
            runCurrent()

            assertEquals(listOf("/repo.worktrees/abc12345"), opened)
            assertEquals(1, launcher.calls)
            assertNull(running.state.value.worktreeNotice)
            assertTrue(running.state.value.isStreaming)
            assertEquals(listOf("Build it"), agentPrompts(running))
        }

    @Test
    fun aWorktreeChatAndAProjectWithoutALauncherRefuseAnotherCheckout() =
        runTest {
            val linked = model(checkout = AgentCheckout.WORKTREE)
            linked.dispatch(AgentIntent.Send("/worktree"))
            runCurrent()
            assertEquals(WORKTREE_ALREADY_NOTICE, linked.state.value.worktreeNotice)

            val plain = model()
            plain.dispatch(AgentIntent.Send("/worktree"))
            runCurrent()
            assertEquals(WORKTREE_UNAVAILABLE_NOTICE, plain.state.value.worktreeNotice)
        }

    @Test
    fun theHostKeepsASingleWorktreeSession() =
        runTest {
            var created = 0
            val main = model()
            val host =
                AgentSessionHost(main) {
                    created++
                    model(checkout = AgentCheckout.WORKTREE)
                }
            val tree = AgentWorktree("/repo.worktrees/abc12345", "jetaprog/abc12345")
            host.attach(tree)
            host.attach(tree)
            host.showWorktree()

            assertEquals(1, created)
            assertEquals(tree, host.linkedWorktree.value)
            assertTrue(host.active.value !== main)
            host.showMain()
            assertTrue(host.active.value === main)
        }

    @Test
    fun worktreeAndBringIntentsKeepTheComposerDraftIntact() =
        runTest {
            files["/wt/src/Reader.kt"] = "new"
            files["/proj/src/Reader.kt"] = "old"
            val tree = AgentWorktree("/wt", "jetaprog/wt")
            val launcher = FakeLauncher(Result.success(tree))
            val agent = ReviewTransport { it.diff("/wt/src/Reader.kt") }
            lateinit var host: AgentSessionHost
            val main =
                model(
                    launcher = launcher,
                    onReady = { createdTree -> host.attach(createdTree) },
                )
            val worktree =
                model(
                    agent = agent,
                    checkout = AgentCheckout.WORKTREE,
                    projectPath = "/wt",
                    onBringBack = { changes ->
                        val outcome = main.importBroughtChanges(changes)
                        if (outcome.imported > 0) host.showMain()
                        outcome
                    },
                )
            host = AgentSessionHost(main) { worktree }

            main.dispatch(AgentIntent.SetComposerInput("keep main draft"))
            main.dispatch(AgentIntent.OpenWorktree)
            runCurrent()

            assertEquals("keep main draft", main.state.value.composerInput)
            assertEquals(tree, host.linkedWorktree.value)
            assertTrue(host.active.value === worktree)

            connect(worktree)
            worktree.dispatch(AgentIntent.Send("Edit the reader"))
            runCurrent()
            worktree.dispatch(AgentIntent.SetComposerInput("keep worktree draft"))
            worktree.dispatch(AgentIntent.BringWorktreeChanges)
            runCurrent()

            assertEquals("keep worktree draft", worktree.state.value.composerInput)
            assertTrue(host.active.value === main)
            assertTrue(main.state.value.reviewVisible)
            assertEquals("new", files["/proj/src/Reader.kt"])
        }

    @Test
    fun acceptingDuringATurnIsRefused() =
        runTest {
            val viewModel = model(ReviewTransport(holdFrom = 1) { it.diff() })
            connect(viewModel)
            viewModel.dispatch(AgentIntent.Send("Edit the reader"))
            runCurrent()
            viewModel.dispatch(AgentIntent.AcceptReviewFile("/proj/src/Reader.kt"))
            runCurrent()

            assertEquals(REVIEW_BUSY_NOTICE, viewModel.state.value.reviewNotice)
        }

    @Test
    fun bringCopiesTheWorktreeFileIntoTheMainReview() =
        runTest {
            files["/wt/src/Reader.kt"] = "new"
            files["/proj/src/Reader.kt"] = "old"
            val agent = ReviewTransport { it.diff("/wt/src/Reader.kt") }
            val main = model()
            lateinit var host: AgentSessionHost
            val worktree =
                model(
                    agent = agent,
                    checkout = AgentCheckout.WORKTREE,
                    projectPath = "/wt",
                    onBringBack = { changes ->
                        val outcome = main.importBroughtChanges(changes)
                        if (outcome.imported > 0) host.showMain()
                        outcome
                    },
                )
            host = AgentSessionHost(main) { worktree }
            host.attach(AgentWorktree("/wt", "jetaprog/wt"))
            host.showWorktree()
            connect(worktree)
            worktree.dispatch(AgentIntent.Send("Edit the reader"))
            runCurrent()
            worktree.dispatch(AgentIntent.Send("/bring"))
            runCurrent()

            assertEquals(listOf("Edit the reader"), agent.prompts)
            assertTrue(host.active.value === main)
            assertTrue(main.state.value.reviewVisible)
            assertEquals("new", files["/proj/src/Reader.kt"])
            assertNull(worktree.state.value.worktreeNotice)
            main.dispatch(AgentIntent.DismissReviewFile("/proj/src/Reader.kt"))
            runCurrent()

            assertEquals("old", files["/proj/src/Reader.kt"])
            val decision =
                main.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .flatMap { it.blocks }
                    .filterIsInstance<Block.Diff>()
                    .single()
                    .decision
            assertEquals(DiffDecision.REJECTED, decision)
        }

    @Test
    fun bringOnTheMainChatAndAnArgumentStayOutOfTheCopy() =
        runTest {
            val main = model()
            main.dispatch(AgentIntent.Send("/bring"))
            runCurrent()
            assertEquals(BRING_FROM_WORKTREE_NOTICE, main.state.value.worktreeNotice)

            val worktree = model(checkout = AgentCheckout.WORKTREE, projectPath = "/wt")
            worktree.dispatch(AgentIntent.Send("/bring"))
            runCurrent()
            assertEquals(BRING_EMPTY_NOTICE, worktree.state.value.worktreeNotice)

            files["/wt/src/Reader.kt"] = "new"
            val unlinked = ReviewTransport { it.diff("/wt/src/Reader.kt") }
            val linked = model(unlinked, checkout = AgentCheckout.WORKTREE, projectPath = "/wt")
            connect(linked)
            linked.dispatch(AgentIntent.Send("Edit the reader"))
            runCurrent()
            linked.dispatch(AgentIntent.Send("/bring"))
            runCurrent()
            assertEquals(BRING_UNAVAILABLE_NOTICE, linked.state.value.worktreeNotice)
            assertFalse(files.containsKey("/proj/src/Reader.kt"))
            assertEquals("new", files["/wt/src/Reader.kt"])

            val agent = ReviewTransport()
            val chatting = model(agent, checkout = AgentCheckout.WORKTREE, projectPath = "/wt")
            connect(chatting)
            chatting.dispatch(AgentIntent.Send("/bring the changes"))
            runCurrent()
            assertEquals(listOf("/bring the changes"), agent.prompts)
            assertNull(chatting.state.value.worktreeNotice)
        }

    @Test
    fun aRunningTurnRefusesToBringChangesBack() =
        runTest {
            val agent = ReviewTransport(holdFrom = 1) { it.diff("/wt/src/Reader.kt") }
            files["/wt/src/Reader.kt"] = "new"
            val worktree =
                model(
                    agent = agent,
                    checkout = AgentCheckout.WORKTREE,
                    projectPath = "/wt",
                    onBringBack = { AgentBringOutcome(imported = 1) },
                )
            connect(worktree)
            worktree.dispatch(AgentIntent.Send("Edit the reader"))
            runCurrent()
            worktree.dispatch(AgentIntent.Send("/bring"))
            runCurrent()

            assertEquals(BRING_BUSY_NOTICE, worktree.state.value.worktreeNotice)
            assertEquals(listOf("Edit the reader"), agent.prompts)
        }

    @Test
    fun dirtyAndPendingMainFilesStayInPlace() =
        runTest {
            files["/wt/src/Reader.kt"] = "from-worktree"
            files["/proj/src/Reader.kt"] = "old"
            val dirtyMain = model(editorDirty = { path -> path.endsWith("Reader.kt") })
            val dirtyAgent = ReviewTransport { it.diff("/wt/src/Reader.kt") }
            val dirtyWorktree =
                model(
                    agent = dirtyAgent,
                    checkout = AgentCheckout.WORKTREE,
                    projectPath = "/wt",
                    onBringBack = { changes -> dirtyMain.importBroughtChanges(changes) },
                )
            connect(dirtyWorktree)
            dirtyWorktree.dispatch(AgentIntent.Send("Edit the reader"))
            runCurrent()
            dirtyWorktree.dispatch(AgentIntent.Send("/bring"))
            runCurrent()

            assertEquals(BRING_DIRTY_NOTICE, dirtyWorktree.state.value.worktreeNotice)
            assertEquals("old", files["/proj/src/Reader.kt"])
            assertFalse(dirtyMain.state.value.reviewVisible)

            files["/proj/src/Writer.kt"] = "kept"
            val main = model(ReviewTransport { it.diff("/proj/src/Writer.kt") })
            connect(main)
            main.dispatch(AgentIntent.Send("Edit the writer"))
            runCurrent()
            val pending =
                main.importBroughtChanges(
                    listOf(
                        AgentBroughtChange("src/Reader.kt", exists = true, content = "from-worktree"),
                        AgentBroughtChange("src/Writer.kt", exists = true, content = "fresh"),
                    ),
                )

            assertEquals(1, pending.imported)
            assertEquals(1, pending.skippedPending)
            assertEquals("from-worktree", files["/proj/src/Reader.kt"])
            assertEquals("kept", files["/proj/src/Writer.kt"])
            assertEquals(BRING_PENDING_NOTICE, main.state.value.reviewNotice)
            assertTrue(main.state.value.reviewVisible)
        }

    @Test
    fun batchRevertRejectsStalePreviewAndReportsExternalEdits() =
        runTest {
            val reader = "/proj/src/Reader.kt"
            val writer = "/proj/src/Writer.kt"
            files[reader] = "original"
            files[writer] = "old"
            val main = model()
            main.importBroughtChanges(
                listOf(
                    AgentBroughtChange("src/Reader.kt", true, "one"),
                    AgentBroughtChange("src/Writer.kt", true, "two"),
                ),
            )
            main.dispatch(AgentIntent.ReviewPath(writer))
            runCurrent()
            assertEquals(writer, main.state.value.reviewTarget)
            val pending = reviewFiles(main.state.value.turns).associate { it.key to it.pendingBlockIds }
            main.dispatch(AgentIntent.DecideReviewedFiles(pending - writer, keep = false))
            runCurrent()
            assertEquals("one", files[reader])
            assertEquals("two", files[writer])
            files[writer] = "human"
            main.dispatch(AgentIntent.DecideReviewedFiles(pending, keep = false))
            runCurrent()
            assertEquals("original", files[reader])
            assertEquals("human", files[writer])
            assertEquals("Reverted 1 of 2 files · 1 pending", main.state.value.reviewNotice)
            assertTrue(writer in main.state.value.reviewConflicts)
        }

    @Test
    fun revertPreservesLaterHumanEditsAndUnsavedBuffers() =
        runTest {
            val path = "/proj/src/Reader.kt"
            files[path] = "original"
            var dirty = false
            val main = model(editorDirty = { dirty })
            main.importBroughtChanges(listOf(AgentBroughtChange("src/Reader.kt", true, "agent")))
            files[path] = "human"
            main.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertEquals("human", files[path])
            assertTrue(
                main.state.value.reviewConflicts
                    .getValue(path)
                    .contains("outside"),
            )

            files[path] = "agent"
            dirty = true
            main.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertEquals("agent", files[path])
            assertTrue(
                main.state.value.reviewConflicts
                    .getValue(path)
                    .contains("unsaved"),
            )

            dirty = false
            main.dispatch(AgentIntent.RecheckRevert(path))
            runCurrent()
            assertEquals("agent", files[path])
            assertTrue(
                main.state.value.reviewConflicts
                    .isEmpty(),
            )
            main.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertEquals("original", files[path])
            assertTrue(
                main.state.value.reviewConflicts
                    .isEmpty(),
            )
        }

    @Test
    fun keepDoesNotWriteAndTheNextRevertRetainsKeptEdits() =
        runTest {
            val path = "/proj/src/Reader.kt"
            files[path] = "original"
            val main = model()
            main.importBroughtChanges(listOf(AgentBroughtChange("src/Reader.kt", true, "kept")))
            main.dispatch(AgentIntent.AcceptReviewFile(path))
            runCurrent()
            assertEquals("kept", files[path])
            coVerify(exactly = 1) { fileSystem.writeText(path, any(), any()) }
            main.importBroughtChanges(listOf(AgentBroughtChange("src/Reader.kt", true, "next")))
            main.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertEquals("kept", files[path])
            val diffs =
                main.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .flatMap { it.blocks }
                    .filterIsInstance<Block.Diff>()
            assertEquals(listOf(DiffDecision.ACCEPTED, DiffDecision.REJECTED), diffs.map { it.decision })
        }

    @Test
    fun failedRevertRetainsItsBaselineForRetry() =
        runTest {
            val path = "/proj/src/Reader.kt"
            files[path] = "original"
            val main = model()
            main.importBroughtChanges(listOf(AgentBroughtChange("src/Reader.kt", true, "agent")))
            coEvery { fileSystem.writeText(path, "original", any()) } returns
                Result.failure(IllegalStateException("read only"))
            main.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertEquals("agent", files[path])
            assertTrue(
                main.state.value.reviewConflicts
                    .getValue(path)
                    .contains("read only"),
            )
            coEvery { fileSystem.writeText(path, "original", any()) } answers {
                files[path] = "original"
                Result.success(Unit)
            }
            main.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertEquals("original", files[path])
            assertTrue(
                main.state.value.reviewConflicts
                    .isEmpty(),
            )
        }

    @Test
    fun recreatedDeletedFileIsPreservedAndCreatedFileCanBeSafelyRemoved() =
        runTest {
            val path = "/proj/src/Reader.kt"
            files[path] = "original"
            val main = model()
            main.importBroughtChanges(listOf(AgentBroughtChange("src/Reader.kt", false, null)))
            files[path] = "recreated by human"
            main.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertEquals("recreated by human", files[path])
            assertTrue(path in main.state.value.reviewConflicts)

            main.importBroughtChanges(listOf(AgentBroughtChange("src/New.kt", true, "created")))
            main.dispatch(AgentIntent.DismissReviewFile("/proj/src/New.kt"))
            runCurrent()
            assertFalse(files.containsKey("/proj/src/New.kt"))
        }

    @Test
    fun workspaceBaselinePrecedesPromptAndSurvivesSubsequentPrompts() =
        runTest {
            val workspace = FakeWorkspace()
            workspace.files = listOf(WorkspaceChange("manual.kt", ' ', 'M'))
            val agent = ReviewTransport { workspace.files = workspace.files + WorkspaceChange("script.kt", '?', '?') }
            val viewModel = model(agent, workspace = workspace)
            connect(viewModel)
            viewModel.dispatch(AgentIntent.Send("Run the script"))
            runCurrent()
            assertEquals(setOf("manual.kt"), viewModel.state.value.workspaceReview.preExistingPaths)
            viewModel.dispatch(AgentIntent.Send("Continue"))
            runCurrent()
            assertEquals(setOf("manual.kt"), viewModel.state.value.workspaceReview.preExistingPaths)
            viewModel.dispatch(AgentIntent.ShowReview)
            runCurrent()
            assertEquals(workspace.files, viewModel.state.value.workspaceReview.files)
            assertEquals(ReviewScope.WORKSPACE, viewModel.state.value.reviewScope)
            viewModel.dispatch(AgentIntent.PreviewWorkspaceChange("script.kt"))
            runCurrent()
            assertEquals("preview: script.kt", viewModel.state.value.workspaceReview.preview)
            viewModel.dispatch(AgentIntent.NewChat)
            runCurrent()
            assertNull(viewModel.state.value.workspaceReview.preExistingPaths)
            assertTrue(
                viewModel.state.value.workspaceReview.files
                    .isEmpty(),
            )
        }

    @Test
    fun delayedWorkspaceScanCannotPopulateANewConversation() =
        runTest {
            val workspace = FakeWorkspace()
            val gate = CompletableDeferred<Unit>()
            workspace.beforeScan = { gate.await() }
            workspace.files = listOf(WorkspaceChange("old.kt", '?', '?'))
            val viewModel = model(workspace = workspace)
            viewModel.dispatch(AgentIntent.ShowReview)
            runCurrent()
            assertTrue(viewModel.state.value.workspaceReview.loading)
            viewModel.dispatch(AgentIntent.NewChat)
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertTrue(
                viewModel.state.value.workspaceReview.files
                    .isEmpty(),
            )
            assertNull(viewModel.state.value.workspaceReview.revision)
            assertFalse(viewModel.state.value.workspaceReview.loading)
        }

    @Test
    fun newerRefreshWinsAndAnExceptionIsNotACleanWorkspace() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val workspace = FakeWorkspace()
            var calls = 0
            workspace.beforeScan = { if (++calls == 1) gate.await() }
            val viewModel = model(workspace = workspace)
            viewModel.dispatch(AgentIntent.RefreshWorkspaceReview)
            runCurrent()
            workspace.files = listOf(WorkspaceChange("new.kt", '?', '?'))
            viewModel.dispatch(AgentIntent.RefreshWorkspaceReview)
            runCurrent()
            workspace.files = emptyList()
            gate.complete(Unit)
            runCurrent()
            assertEquals(
                "new.kt",
                viewModel.state.value.workspaceReview.files
                    .single()
                    .path,
            )
            workspace.beforeScan = { throw IllegalStateException() }
            viewModel.dispatch(AgentIntent.RefreshWorkspaceReview)
            runCurrent()
            assertEquals("Workspace inspection failed.", viewModel.state.value.workspaceReview.error)
            assertFalse(viewModel.state.value.workspaceReview.loading)
        }

    private class FakeWorkspace : AgentWorkspaceReviewSource {
        var files: List<WorkspaceChange> = emptyList()
        var beforeScan: suspend () -> Unit = {}

        override suspend fun changes(): Result<List<WorkspaceChange>> {
            beforeScan()
            return Result.success(files)
        }

        override suspend fun preview(change: WorkspaceChange): Result<String> =
            Result.success("preview: ${change.path}")
    }

    @Test
    fun promptSubmittedDuringSessionCreationWaitsUntilReady() =
        runTest {
            val ready = CompletableDeferred<Unit>()
            val agent = ReviewTransport(holdFrom = 1, sessionReady = ready)
            val original = model(agent)
            connect(original)
            original.dispatch(AgentIntent.Send("Start as soon as ready"))
            runCurrent()
            assertFalse(original.state.value.queuePaused)
            ready.complete(Unit)
            runCurrent()
            assertTrue(original.state.value.isStreaming)
            assertEquals(listOf("Start as soon as ready"), agent.prompts)
        }

    @Test
    fun stoppingDuringSessionCreationDoesNotSendQueuedPrompt() =
        runTest {
            val ready = CompletableDeferred<Unit>()
            val agent = ReviewTransport(holdFrom = 1, sessionReady = ready)
            val original = model(agent)
            connect(original)
            original.dispatch(AgentIntent.Send("Wait for setup"))
            runCurrent()
            original.dispatch(AgentIntent.Stop)
            runCurrent()
            ready.complete(Unit)
            runCurrent()
            assertFalse(original.state.value.isStreaming)
            assertTrue(original.state.value.queuePaused)
            assertTrue(agent.prompts.isEmpty())
        }

    @Test
    fun continuousUpdatesDoNotPostponeRecoveryAndCompletionWins() =
        runTest {
            val agent = ReviewTransport(holdFrom = 1)
            val original = model(agent)
            connect(original)
            original.dispatch(AgentIntent.Send("Stream a response"))
            runCurrent()
            val store = AgentHistoryStore(fileSystem, "/proj")
            assertTrue(store.list().single().interrupted)
            repeat(4) {
                agent.text("part $it ")
                runCurrent()
                advanceTimeBy(250)
            }
            runCurrent()
            assertEquals(
                "part 0 part 1 part 2 part 3 ",
                store
                    .list()
                    .single()
                    .messages
                    .last()
                    .text,
            )
            agent.text("finished")
            runCurrent()
            agent.allow()
            advanceUntilIdle()
            assertFalse(store.list().single().interrupted)
            assertEquals(
                "part 0 part 1 part 2 part 3 finished",
                store
                    .list()
                    .single()
                    .messages
                    .last()
                    .text,
            )
        }

    @Test
    fun firstTurnRecoveryDoesNotDependOnGracefulShutdown() =
        runTest {
            val original = model(ReviewTransport(holdFrom = 1, onPrompt = { it.diff() }))
            connect(original)
            original.dispatch(AgentIntent.Send("Edit before a crash"))
            advanceUntilIdle()
            assertTrue(original.state.value.isStreaming)
            // Emergency disposal performs no final history save.
            original.dispose()
            runCurrent()
            val saved = AgentHistoryStore(fileSystem, "/proj").list().single()
            assertTrue(saved.interrupted)
            assertEquals("Edit before a crash", saved.messages.first().text)
            assertEquals("/proj/src/Reader.kt", saved.pendingReviews.single().path)
        }

    @Test
    fun closingDuringTheFirstTurnPreservesInterruptedHistoryAndPendingReview() =
        runTest {
            val agent = ReviewTransport(holdFrom = 1, onPrompt = { it.diff() })
            val original = model(agent)
            connect(original)
            original.dispatch(AgentIntent.Send("Edit and verify the reader"))
            runCurrent()
            assertTrue(original.state.value.isStreaming)
            original.shutdown()
            runCurrent()
            val record = AgentHistoryStore(fileSystem, "/proj").list().single()
            assertTrue(record.interrupted)
            assertEquals("Edit and verify the reader", record.messages.first().text)
            assertEquals("/proj/src/Reader.kt", record.pendingReviews.single().path)
        }

    @Test
    fun shutdownSavesBothCheckoutsAndRestoredReviewPreservesManualEdits() =
        runTest {
            val main = model(ReviewTransport(holdFrom = 1, onPrompt = { it.diff() }))
            val tree =
                model(
                    ReviewTransport(holdFrom = 1, onPrompt = { it.diff("/tree/src/Reader.kt") }),
                    checkout = AgentCheckout.WORKTREE,
                    projectPath = "/tree",
                )
            val host = AgentSessionHost(main) { tree }
            host.attach(AgentWorktree("/tree", "recovery"))
            connect(main)
            connect(tree)
            main.dispatch(AgentIntent.Send("Edit main"))
            tree.dispatch(AgentIntent.Send("Edit worktree"))
            runCurrent()
            host.shutdown()
            runCurrent()
            val mainRecord = AgentHistoryStore(fileSystem, "/proj").list().single()
            val treeRecord = AgentHistoryStore(fileSystem, "/tree").list().single()
            assertEquals("/proj", mainRecord.projectPath)
            assertEquals("/tree", treeRecord.projectPath)
            assertTrue(mainRecord.interrupted && treeRecord.interrupted)
            files["/proj/src/Reader.kt"] = "manual edit after shutdown"
            val restarted = model()
            restarted.dispatch(AgentIntent.RestoreSession(mainRecord.id))
            runCurrent()
            assertTrue(restarted.state.value.interrupted)
            assertNull(restarted.state.value.workspaceReview.preExistingPaths)
            restarted.dispatch(AgentIntent.DismissReviewFile("/proj/src/Reader.kt"))
            runCurrent()
            assertEquals("manual edit after shutdown", files["/proj/src/Reader.kt"])
            assertTrue(
                restarted.state.value.reviewConflicts
                    .isNotEmpty(),
            )
        }

    @Test
    fun shutdownAwaitsTheFinalHistoryWrite() =
        runTest {
            val writing = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            coEvery { fileSystem.writeText(match { it.contains("agent-history") }, any(), any()) } coAnswers {
                writing.complete(Unit)
                release.await()
                files[firstArg()] = secondArg()
                Result.success(Unit)
            }
            val original = model(ReviewTransport(holdFrom = 1))
            connect(original)
            original.dispatch(AgentIntent.Send("Long task"))
            runCurrent()
            val closing = launch { original.shutdown() }
            runCurrent()
            assertTrue(writing.isCompleted)
            assertTrue(closing.isActive)
            release.complete(Unit)
            closing.join()
            assertTrue(AgentHistoryStore(fileSystem, "/proj").list().single().interrupted)
        }

    private fun model(
        agent: ReviewTransport = ReviewTransport(),
        checkout: AgentCheckout = AgentCheckout.MAIN,
        launcher: AgentWorktreeLauncher? = null,
        onReady: (AgentWorktree) -> Unit = {},
        projectPath: String = "/proj",
        onBringBack: (suspend (List<AgentBroughtChange>) -> AgentBringOutcome)? = null,
        editorDirty: (String) -> Boolean = { false },
        workspace: AgentWorkspaceReviewSource? = null,
    ): AgentSessionViewModel =
        AgentSessionViewModel(
            projectPath = projectPath,
            fileSystem = fileSystem,
            transportFactory = { agent },
            isEditorDirty = editorDirty,
            checkout = checkout,
            worktreeLauncher = launcher,
            onWorktreeReady = onReady,
            onBringBack = onBringBack,
            workspaceReviewSource = workspace,
        ).also { viewModels += it }

    private fun kotlinx.coroutines.test.TestScope.connect(viewModel: AgentSessionViewModel) {
        viewModel.dispatch(AgentIntent.EnsureConnected)
        runCurrent()
    }

    private fun agentPrompts(viewModel: AgentSessionViewModel): List<String> =
        viewModel.state.value.turns
            .filterIsInstance<Turn.User>()
            .map { it.text }

    private class FakeLauncher(
        private val result: Result<AgentWorktree>,
    ) : AgentWorktreeLauncher {
        var calls: Int = 0

        override suspend fun create(projectPath: String): Result<AgentWorktree> {
            calls++
            return result
        }
    }
}
