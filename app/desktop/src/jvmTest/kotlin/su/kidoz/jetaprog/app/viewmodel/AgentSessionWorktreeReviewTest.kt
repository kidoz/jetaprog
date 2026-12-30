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
import su.kidoz.jetaprog.app.agent.AgentCheckoutState
import su.kidoz.jetaprog.app.agent.AgentHistoryStore
import su.kidoz.jetaprog.app.agent.AgentLaunch
import su.kidoz.jetaprog.app.agent.AgentWorkspaceReviewSource
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.AgentWorktreeLauncher
import su.kidoz.jetaprog.app.agent.WorkspaceChange
import su.kidoz.jetaprog.app.agent.WorktreePlan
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
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    suspend fun diff(
        path: String = "/proj/src/Reader.kt",
        id: String = "edit",
    ) {
        inbound.send(
            """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":""" +
                """{"sessionUpdate":"tool_call","toolCallId":"$id","title":"Edit","kind":"edit",""" +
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

    private val alternatives =
        listOf("/first", "/second", "/third").map {
            WorktreePlan("/proj", AgentWorktree(it, "jetaprog$it"), mapOf("HEAD" to "base"), emptyList())
        }

    @Test
    fun parallelPromptsOverlapWithoutSelectingTabsAndStoppingOneLeavesItsSiblingRunning() =
        runTest {
            val peers = alternatives.associate { it.tree.path to ReviewTransport(holdFrom = 1) }
            val host =
                AgentSessionHost(model()) { tree ->
                    model(peers.getValue(tree.path), AgentCheckout.WORKTREE, projectPath = tree.path)
                }
            host.restore()
            val manager =
                ParallelAgents(this, host, { true }, { Result.success(alternatives) }) { plan, _, name ->
                    Result.success(plan.tree.copy(taskName = name))
                }
            val preview = manager.preview().getOrThrow()
            val options = listOf("minimal", "simplify").map { Alternative(preview.agents.single(), it) }
            assertTrue(host.worktrees.value.isEmpty())
            assertNull(manager.start(preview, "HEAD", "/review", options))
            assertTrue(manager.start(preview, "HEAD", "/review", options) != null)
            runCurrent()
            assertEquals(host.main, host.active.value)
            assertTrue(
                host.main.state.value.turns
                    .isEmpty(),
            )
            assertEquals(listOf("/review\n\nApproach: minimal"), peers.getValue("/first").prompts)
            assertEquals(listOf("/review\n\nApproach: simplify"), peers.getValue("/second").prompts)
            assertTrue(host.worktrees.value.all { it.session.state.value.isStreaming })
            manager.stop("/first")
            runCurrent()
            peers.getValue("/first").allow()
            runCurrent()
            val running = checkNotNull(manager.batch.value)
            assertEquals(listOf(RunPhase.STOPPED, RunPhase.ACTIVE), running.slots.map { it.phase })
            manager.reset()
            assertTrue(manager.batch.value?.busy == true)
            peers.getValue("/second").allow()
            runCurrent()
            manager.prefer("/second")
            assertEquals("/second", manager.batch.value?.preferred)
            manager.prefer("/second")
            assertNull(manager.batch.value?.preferred)
            host.sessionAt("/second")?.dispatch(AgentIntent.Send("follow up"))
            runCurrent()
            manager.prefer("/second")
            assertNull(manager.batch.value?.preferred)
            manager.stopAll()
            assertTrue(
                host
                    .sessionAt("/second")
                    ?.state
                    ?.value
                    ?.isStreaming == true,
            )
            peers.getValue("/second").allow()
            runCurrent()
            manager.reset()
            assertNull(manager.batch.value)
            assertEquals(2, host.worktrees.value.size)
            host.dispose()
        }

    @Test
    fun perAttemptLimitsMatchTheReportedUnitAndOnlyStopTheirOwnTurn() =
        runTest {
            val peers = alternatives.associate { it.tree.path to ReviewTransport(holdFrom = 1) }
            val host =
                AgentSessionHost(model()) { tree ->
                    model(peers.getValue(tree.path), AgentCheckout.WORKTREE, projectPath = tree.path)
                }
            host.restore()
            val manager =
                ParallelAgents(this, host, { true }, { Result.success(alternatives) }) { plan, _, _ ->
                    Result.success(plan.tree)
                }
            val preview = manager.preview().getOrThrow()
            val options = listOf("small", "fast").map { Alternative(preview.agents.single(), it) }
            val limits = ParallelLimits(1, 0.5)
            assertFalse(ParallelLimits(amount = Double.NaN).valid)
            assertTrue(manager.start(preview, "HEAD", "fix", options, limits.copy(minutes = 0)) != null)
            assertNull(manager.start(preview, "HEAD", "fix", options, limits))
            runCurrent()
            for ((path, unit) in listOf("/first" to "usd", "/second" to "credits")) {
                peers.getValue(path).inbound.send(
                    """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":""" +
                        """{"sessionUpdate":"usage_update","size":10000,"used":100,""" +
                        """"cost":{"amount":0.5,"currency":"$unit"}}}}""",
                )
            }
            runCurrent()
            peers.getValue("/first").allow()
            runCurrent()
            val slots = checkNotNull(manager.batch.value).slots
            assertEquals(listOf(RunPhase.STOPPED, RunPhase.ACTIVE), slots.map { it.phase })
            assertTrue(
                slots
                    .first()
                    .problem
                    .orEmpty()
                    .startsWith("Spending limit"),
            )
            advanceTimeBy(60_000)
            runCurrent()
            peers.getValue("/second").allow()
            runCurrent()
            val finished = checkNotNull(manager.batch.value).slots
            assertEquals(slots.first(), finished.first())
            assertEquals(RunPhase.STOPPED, finished.last().phase)
            assertEquals("Time limit reached · 1 min", finished.last().problem)
            host.dispose()
        }

    @Test
    fun parallelFailureIsLocalAndTrustAndQueuedCancellationAreCheckedBeforeDispatch() =
        runTest {
            var trusted = false
            val peer = ReviewTransport()
            val host =
                AgentSessionHost(model()) { tree ->
                    model(peer, AgentCheckout.WORKTREE, projectPath = tree.path)
                }
            host.restore()
            val manager =
                ParallelAgents(this, host, { trusted }, { Result.success(alternatives) }) { plan, _, _ ->
                    if (plan.tree.path == "/first") {
                        Result.failure(IllegalStateException("Base moved"))
                    } else {
                        Result.success(plan.tree)
                    }
                }
            assertTrue(manager.preview().isFailure)
            trusted = true
            val preview = manager.preview().getOrThrow()
            val options = listOf("a", "b", "c").map { Alternative(preview.agents.single(), it) }
            assertTrue(manager.start(preview, "HEAD", "task", options.take(1)) != null)
            trusted = false
            assertTrue(manager.start(preview, "HEAD", "task", options) != null)
            trusted = true
            assertNull(manager.start(preview, "HEAD", "task", options))
            manager.stop("/third")
            runCurrent()
            assertEquals(listOf("task\n\nApproach: b"), peer.prompts)
            assertEquals(
                listOf(RunPhase.FAILED, RunPhase.DONE, RunPhase.STOPPED),
                manager.batch.value
                    ?.slots
                    ?.map { it.phase },
            )
            assertEquals(
                "Base moved",
                manager.batch.value
                    ?.slots
                    ?.first()
                    ?.problem,
            )
            host.dispose()
        }

    @Test
    fun parallelSelectionUsesTheRequestedProviderAndRechecksCancellationAfterHandshake() =
        runTest {
            val handshake = CompletableDeferred<Unit>()
            val launches = mutableMapOf<String, List<String>>()
            val peers = alternatives.associate { it.tree.path to ReviewTransport(sessionReady = handshake) }
            val installed =
                listOf(AgentLaunch("claude", "Claude", listOf("one")), AgentLaunch("codex", "Codex", listOf("two")))

            fun session(
                path: String,
                checkout: AgentCheckout,
            ): AgentSessionViewModel =
                AgentSessionViewModel(
                    projectPath = path,
                    checkout = checkout,
                    fileSystem = fileSystem,
                    discoverAgents = { installed },
                    transportFactory = { config ->
                        assertEquals(path, config.workingDirectory)
                        launches[path] = config.command
                        peers.getValue(path)
                    },
                ).also { viewModels += it }

            val host =
                AgentSessionHost(session("/proj", AgentCheckout.MAIN)) { session(it.path, AgentCheckout.WORKTREE) }
            host.restore()
            val manager =
                ParallelAgents(this, host, { true }, { Result.success(alternatives) }) { plan, _, _ ->
                    Result.success(plan.tree)
                }
            val preview = manager.preview().getOrThrow()
            val one = Alternative(preview.agents.single { it.id == "claude" }, "first")
            val two = Alternative(preview.agents.single { it.id == "codex" }, "second")
            assertTrue(launches.isEmpty())
            assertNull(manager.start(preview, "HEAD", "task", listOf(two, one, two)))
            runCurrent()
            val expected = mapOf("/first" to listOf("two"), "/second" to listOf("one"), "/third" to listOf("two"))
            assertEquals(expected, launches)
            manager.stop("/first")
            handshake.complete(Unit)
            runCurrent()
            assertTrue(peers.getValue("/first").prompts.isEmpty())
            assertEquals(1, peers.getValue("/second").prompts.size)
            assertEquals(1, peers.getValue("/third").prompts.size)
            assertEquals(
                "claude",
                host.main.state.value.agent
                    ?.id,
            )
            assertFalse(checkNotNull(manager.batch.value).busy)
            host.dispose()
        }

    @Test
    fun parallelGroupRebindsOnlyOriginalSessionsAndNeverReplaysTheTask() =
        runTest {
            val store = ParallelWorkspaceStore(fileSystem, "/proj")
            val original =
                AgentSessionHost(model()) { tree ->
                    model(checkout = AgentCheckout.WORKTREE, projectPath = tree.path)
                }
            original.restore()
            val manager =
                ParallelAgents(this, original, { true }, { Result.success(alternatives) }, store) { plan, _, name ->
                    Result.success(plan.tree.copy(taskName = name))
                }
            val preview = manager.preview().getOrThrow()
            val options = listOf("small", "fast").map { Alternative(preview.agents.single(), it) }
            assertNull(manager.start(preview, "HEAD", "fix", options))
            runCurrent()
            manager.prefer("/first")
            val saved = checkNotNull(manager.batch.value)
            val tabs = AgentCheckoutState(worktrees = original.worktrees.value.map { it.tree })
            manager.shutdown()
            original.shutdown()
            val onDisk = checkNotNull(store.load())
            assertEquals("/first", onDisk.preferred)
            assertTrue(onDisk.slots.all { it.identity == null && it.generation == null })
            val peer = ReviewTransport()
            val reopened =
                AgentSessionHost(model(), loadCheckouts = { Result.success(tabs) }) { tree ->
                    model(peer, AgentCheckout.WORKTREE, projectPath = tree.path)
                }
            reopened.restore()
            val restored =
                ParallelAgents(this, reopened, { true }, { error("No discovery") }, store) { _, _, _ ->
                    error("No creation")
                }
            restored.restore()
            runCurrent()
            val group = checkNotNull(restored.batch.value)
            assertEquals(saved.preferred, group.preferred)
            assertTrue(group.slots.first().matches(checkNotNull(reopened.sessionAt("/first"))))
            assertTrue(peer.prompts.isEmpty())
            assertEquals(reopened.main, reopened.active.value)
            val interrupted = onDisk.copy(slots = onDisk.slots.map { it.copy(phase = RunPhase.ACTIVE) })
            assertTrue(interrupted.reconnect(reopened).slots.all { it.phase == RunPhase.STOPPED })
            val replaced = onDisk.copy(slots = onDisk.slots.map { it.copy(userId = "other") })
            assertNull(replaced.reconnect(reopened).preferred)
            restored.reset()
            runCurrent()
            val entry = restored.history.value.single()
            assertTrue(entry.matchesQuery("FIX fast HEAD"))
            assertFalse(entry.matchesQuery("unrelated"))
            assertEquals(entry, store.read()?.history?.single())
            assertFalse(restored.reopen(entry.copy()))
            assertTrue(restored.reopen(entry))
            assertTrue(restored.history.value.isEmpty())
            assertEquals(saved.preferred, restored.batch.value?.preferred)
            assertTrue(peer.prompts.isEmpty())
            restored.reset()
            restored.forget(restored.history.value.single())
            assertTrue(restored.history.value.isEmpty())
            assertEquals(2, reopened.worktrees.value.size)
            restored.shutdown()
            assertTrue(store.read()?.history?.isEmpty() == true)
            assertNull(store.load())
            reopened.dispose()
        }

    @Test
    fun retryReplacesOneSlotAndNeverReusesAWorktreeOrDriftedCommit() =
        runTest {
            val peers = alternatives.associate { it.tree.path to ReviewTransport() }
            val host =
                AgentSessionHost(model()) { tree ->
                    model(peers.getValue(tree.path), AgentCheckout.WORKTREE, projectPath = tree.path)
                }
            host.restore()
            val manager =
                ParallelAgents(this, host, { true }, { Result.success(alternatives) }) { plan, _, name ->
                    Result.success(plan.tree.copy(taskName = name))
                }
            val preview = manager.preview().getOrThrow()
            val option = Alternative(preview.agents.single(), "original")
            assertNull(manager.start(preview, "HEAD", "task", listOf(option, option)))
            runCurrent()
            manager.prefer("/second")
            val fresh = preview.copy(plans = listOf(alternatives.last()))
            val moved = fresh.copy(plans = listOf(alternatives.last().copy(bases = mapOf("HEAD" to "moved"))))
            assertTrue(manager.retry("/first", preview, option) != null)
            assertTrue(manager.retry("/first", moved, option) != null)
            assertNull(manager.retry("/first", fresh, option.copy(approach = "try again")))
            assertTrue(manager.retry("/first", fresh, option) != null)
            runCurrent()
            val result = checkNotNull(manager.batch.value)
            assertEquals("/second", result.preferred)
            assertEquals(
                "/first",
                result.previous
                    .single()
                    .tree.path,
            )
            assertTrue(result.matchesQuery("/first try"))
            assertEquals(listOf(2, 1), result.slots.map { it.attempt })
            assertEquals(listOf("/third", "/second"), result.slots.map { it.tree.path })
            assertEquals(listOf("task\n\nApproach: try again"), peers.getValue("/third").prompts)
            assertTrue(peers.values.all { it.prompts.size == 1 })
            assertEquals(3, host.worktrees.value.size)
            host.dispose()
        }

    @Test
    fun preferredCopyRequiresFreshEvidenceAndCanBeRevertedInMain() =
        runTest {
            val relative = "src/Reader.kt"
            val source = "/first/$relative"
            val target = "/proj/$relative"
            files[source] = "new"
            files[target] = "old"
            var dirty = false
            var racing = false
            coEvery { fileSystem.writeReviewedText(any(), any(), any(), any()) } answers {
                val path = firstArg<String>()
                if (racing) files[path] = "editor"
                val valid = arg<() -> Boolean>(3)
                val allowed = files[path] == arg<String?>(2) && valid()
                if (allowed) files[path] = secondArg()
                Result.success(allowed)
            }
            val main = model(editorDirty = { dirty })
            val host =
                AgentSessionHost(main) { tree ->
                    val peer =
                        ReviewTransport {
                            it.diff("${tree.path}/$relative")
                            it.diff("${tree.path}/other.kt", "second")
                        }
                    model(peer, AgentCheckout.WORKTREE, projectPath = tree.path)
                }
            host.restore()
            val manager =
                ParallelAgents(this, host, { true }, { Result.success(alternatives) }) { plan, _, _ ->
                    Result.success(plan.tree)
                }
            val preview = manager.preview().getOrThrow()
            val option = Alternative(preview.agents.single(), "fix")
            assertNull(manager.start(preview, "HEAD", "task", listOf(option, option)))
            runCurrent()
            assertFailsWith<IllegalStateException> { manager.previewCopy("/first", relative) }
            manager.prefer("/first")
            val plan = manager.previewCopy("/first", relative)
            assertEquals("old", plan.before)
            assertEquals("new", plan.after)
            assertFailsWith<IllegalStateException> { manager.previewCopy("/first", "../other") }
            dirty = true
            assertFailsWith<IllegalStateException> { manager.integrate(plan) }
            dirty = false
            files[source] = "later"
            assertFailsWith<IllegalStateException> { manager.integrate(plan) }
            files.remove(source)
            assertFailsWith<IllegalStateException> { manager.integrate(plan) }
            files[source] = "new"
            manager.prefer("/second")
            assertFailsWith<IllegalStateException> { manager.integrate(plan) }
            assertEquals("old", files[target])
            manager.prefer("/first")
            racing = true
            assertFailsWith<IllegalStateException> { manager.integrate(plan) }
            assertEquals("editor", files[target])
            racing = false
            assertFailsWith<IllegalStateException> { manager.integrate(plan) }
            files["/first/other.kt"] = "new"
            files["/proj/other.kt"] = "old"
            val other = manager.previewCopy("/first", "other.kt")
            val merged = CopyDecision(manager.previewCopy("/first", relative), "merged")
            val decisions = listOf(merged, CopyDecision(other))
            files["/proj/other.kt"] = "changed"
            assertFailsWith<IllegalStateException> { manager.integrateAll(decisions) }
            assertEquals("editor", files[target])
            files["/proj/other.kt"] = "old"
            manager.integrateAll(decisions)
            runCurrent()
            assertEquals("new", files["/proj/other.kt"])
            assertEquals("merged", files[target])
            assertTrue(main.state.value.reviewVisible)
            assertFailsWith<IllegalStateException> { manager.previewCopy("/first", relative) }
            main.dispatch(AgentIntent.DismissReviewFile(target))
            runCurrent()
            assertEquals("editor", files[target])
            assertEquals("new", files[source])
            host.dispose()
        }

    @Test
    fun guidedCopyOnDiskCreatesExclusivelyAndRefusesChangedTextOrRevokedAccess() =
        runTest {
            val root = createTempDirectory("parallel-copy").toFile().canonicalFile
            val disk = JvmFileSystem()
            val main = AgentSessionViewModel(root.path, disk).also { viewModels += it }
            try {
                main.awaitInitialization()
                val output = root.resolve("src/Reader.kt")
                val plan = MainCopy("/test", "src/Reader.kt", null, "created", 0, null)
                assertFailsWith<IllegalStateException> { main.applyReviewedCopy(plan) { false } }
                assertFalse(output.exists())
                output.parentFile.mkdirs()
                output.writeText("intervening edit")
                assertFailsWith<IllegalStateException> { main.applyReviewedCopy(plan) { true } }
                assertEquals("intervening edit", output.readText())
                output.delete()
                main.applyReviewedCopy(plan) { true }
                assertEquals("created", output.readText())
                assertTrue(main.state.value.reviewVisible)
                val other = root.resolve("existing.kt").apply { writeText("original") }
                val replace = plan.copy(relative = "existing.kt", before = "original", after = "replacement")
                assertFailsWith<IllegalStateException> { main.applyReviewedCopy(replace) { false } }
                assertEquals("original", other.readText())
                main.applyReviewedCopy(replace) { true }
                assertEquals("replacement", other.readText())
                assertFailsWith<IllegalStateException> { main.copyText(".git/config") }
                assertFailsWith<IllegalStateException> { main.copyText(".jetaprog/agent-parallel.json") }
                main.shutdown()
            } finally {
                root.deleteRecursively()
            }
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
