package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.ToolCallContent
import su.kidoz.jetaprog.acp.protocol.ToolCallStatus
import su.kidoz.jetaprog.acp.protocol.ToolKind
import su.kidoz.jetaprog.acp.protocol.WriteTextFileRequest
import su.kidoz.jetaprog.app.WorkflowBinding
import su.kidoz.jetaprog.app.WorkflowTemplate
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.DiffDecision
import su.kidoz.jetaprog.app.ui.agent.DiffLine
import su.kidoz.jetaprog.app.ui.agent.DiffLineKind
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.changedAfterFeedback
import su.kidoz.jetaprog.app.ui.agent.comparisons
import su.kidoz.jetaprog.app.ui.agent.latestDiffs
import su.kidoz.jetaprog.app.ui.agent.reviewRows
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How long teardown waits for the IDE's off-thread client shutdown before it gives up on waiting. */
private const val SHUTDOWN_TIMEOUT_SECONDS = 10L

/**
 * A scripted peer whose `session/prompt` stays open until [finishTurn].
 *
 * Holding the prompt open keeps the turn streaming, the only state in which the IDE accepts an
 * agent's `fs/write_text_file`, so the pending baseline is recorded exactly as a real edit records it.
 */
private class HunkReviewTransport : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    private val promptGate = Channel<Unit>(Channel.UNLIMITED)
    override val incoming: Flow<String> = inbound.receiveAsFlow()

    // `dispose` closes each connection on an IO thread, and that close reads the Main dispatcher.
    // Teardown calls `awaitClosed` to wait for it before swapping that dispatcher out.
    private val opened = AtomicInteger()
    private val closures = Semaphore(0)

    var stopReason = "end_turn"

    fun finishTurn() {
        promptGate.trySend(Unit)
    }

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        val id = request["id"] ?: return
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                opened.incrementAndGet()
                inbound.send(
                    """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}}""",
                )
            }

            "session/new" -> {
                inbound.send("""{"jsonrpc":"2.0","id":$id,"result":{"sessionId":"s1"}}""")
            }

            "session/prompt" -> {
                promptGate.receive()
                inbound.send("""{"jsonrpc":"2.0","id":$id,"result":{"stopReason":"$stopReason"}}""")
            }
        }
    }

    /**
     * Blocks until the IDE has closed every connection it opened here, for at most
     * [SHUTDOWN_TIMEOUT_SECONDS]. Returns at once when no connection was opened.
     */
    fun awaitClosed() {
        // The outcome is dropped on purpose: a timeout only keeps teardown from hanging.
        closures.tryAcquire(opened.get(), SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    override suspend fun close() {
        promptGate.close()
        inbound.close()
        closures.release()
    }
}

/**
 * Per-hunk Keep / Revert, exercising the real `fs/write_text_file` handler.
 *
 * Project files live in a real temp directory so every assertion reads genuine bytes from disk.
 * Session bookkeeping (preferences and history) uses an in-memory file system, because those loads
 * run off the main dispatcher and must not block the virtual clock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentHunkReviewTest {
    private val projectDir = Files.createTempDirectory("agent-hunk-review").toFile()

    // The IDE resolves agent paths canonically (on macOS `/var` is a symlink to `/private/var`),
    // so the file under test must use the canonical path to match the review map's keys.
    private val projectPath = projectDir.canonicalPath
    private val target = File(projectPath, "src/Reader.kt")
    private val fileSystem = mockk<FileSystem>()
    private val viewModels = mutableListOf<AgentSessionViewModel>()
    private val transport = HunkReviewTransport()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        target.parentFile.mkdirs()
        // Preferences and history are answered from memory; project writes reach the real disk.
        coEvery { fileSystem.exists(any()) } answers {
            val path = firstArg<String>()
            path.endsWith("agent-history") || File(path).exists()
        }
        coEvery { fileSystem.createDirectory(any()) } answers {
            File(firstArg<String>()).mkdirs()
            Result.success(Unit)
        }
        coEvery { fileSystem.readText(any(), any()) } answers {
            val file = File(firstArg<String>())
            if (file.exists()) Result.success(file.readText()) else Result.failure(IllegalStateException("missing"))
        }
        coEvery { fileSystem.writeText(any(), any(), any()) } answers {
            val file = File(firstArg<String>())
            file.parentFile?.mkdirs()
            file.writeText(secondArg())
            Result.success(Unit)
        }
        coEvery { fileSystem.delete(any()) } answers {
            File(firstArg<String>()).delete()
            Result.success(Unit)
        }
        coEvery { fileSystem.listDirectory(any()) } answers {
            val directory = File(firstArg<String>())
            Result.success(
                directory.listFiles().orEmpty().map { child ->
                    FileEntry(child.name, child.path, child.isDirectory, child.isFile, false, 0, 0, false)
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        viewModels.forEach { it.dispose() }
        // `dispose` hands the client's close to an IO thread and returns at once. That close reads the
        // Main dispatcher, so wait for it before the next line swaps the dispatcher out.
        transport.awaitClosed()
        Dispatchers.resetMain()
        projectDir.deleteRecursively()
    }

    @Test
    fun checksFollowOnlyCompletedLiveTurnsAndStopAtANewChat() =
        runTest {
            val vm = connectedViewModel()
            var calls = 0
            val template = WorkflowTemplate("Check", checks = "echo test", automatic = true)
            vm.workflow.value = WorkflowBinding(template) { calls++ }
            startTurn(vm) { assertEquals(0, calls) }
            assertEquals(1, calls)
            vm.showWorkflowReview(vm.workflowGeneration, "Check · Passed")
            runCurrent()
            assertTrue(vm.state.value.reviewVisible)
            assertEquals("Check · Passed", vm.state.value.reviewNotice)
            transport.stopReason = "cancelled"
            startTurn(vm) {}
            assertTrue(vm.state.value.interrupted)
            assertEquals(1, calls)
            transport.stopReason = "end_turn"
            startTurn(vm) { vm.workflow.value = null }
            assertEquals(1, calls)
            vm.workflow.value = WorkflowBinding(template) { calls++ }
            vm.dispatch(AgentIntent.NewChat)
            runCurrent()
            assertNull(vm.workflow.value)
            assertEquals(1, calls)
        }

    @Test
    fun revertingOneHunkRestoresOnlyItsLinesAndKeepsSiblingsPending() =
        runTest {
            val vm = connectedViewModel()
            val before = "header\nkeep-a\ndrop-me\nkeep-b\ntweak-me\nfooter\n"
            val after = "header\nkeep-a\nDROPPED\nkeep-b\nTWEAKED\nfooter\n"
            editAsAgent(vm, before, after)

            val hunks =
                vm.state.value.reviewFileHunks
                    .getValue(target.path)
            assertEquals(2, hunks.size)
            assertEquals("@@ -3 +3 @@", hunks[0].header)
            assertEquals("@@ -5 +5 @@", hunks[1].header)

            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 0))
            runCurrent()

            // Only the first hunk is restored; the second edit survives on disk.
            assertEquals("header\nkeep-a\ndrop-me\nkeep-b\nTWEAKED\nfooter\n", target.readText())
            assertNull(vm.state.value.reviewConflicts[target.path])

            // Hunks are recomputed against the new contents: one remains, now at index 0.
            val remaining =
                vm.state.value.reviewFileHunks
                    .getValue(target.path)
            assertEquals(1, remaining.size)
            assertEquals(listOf("TWEAKED"), remaining.single().newLines)
            assertEquals(listOf("tweak-me"), remaining.single().oldLines)
        }

    @Test
    fun transcriptDiffCardTracksAPartialRevert() =
        runTest {
            val vm = connectedViewModel()
            val before = "header\ndrop-me\nmiddle\ntweak-me\nfooter\n"
            val after = "header\nDROPPED\nmiddle\nTWEAKED\nfooter\n"
            editAsAgent(vm, before, after) { vm ->
                // A real agent edit reports the change as a tool-call diff, which draws the card.
                reportToolDiff(vm, oldText = before, newText = after)
            }

            fun diffCard(): Block.Diff? =
                vm.state.value.turns
                    .filterIsInstance<Turn.Agent>()
                    .flatMap { it.blocks }
                    .filterIsInstance<Block.Diff>()
                    .firstOrNull { it.absolutePath == target.path }

            // Before any decision the card shows both changes.
            val original = diffCard()
            assertNotNull(original)
            assertTrue(original.lines.any { it.text == "DROPPED" })
            assertTrue(original.lines.any { it.text == "TWEAKED" })

            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 0))
            runCurrent()

            // The reverted change leaves the card; the change still on disk stays on it.
            val partial = assertNotNull(diffCard())
            assertTrue(partial.lines.none { it.text == "DROPPED" }, "reverted line should leave the preview")
            assertTrue(partial.lines.any { it.text == "TWEAKED" }, "surviving change should stay in the preview")
            // The card is still pending, so it keeps offering a decision.
            assertEquals(DiffDecision.PROPOSED, partial.decision)
        }

    @Test
    fun refreshedDiffCardKeepsEachHunkSeparateAndCarriesTrueLineNumbers() =
        runTest {
            val vm = connectedViewModel()
            // Two independent one-line replacements separated by unchanged lines. Hunk two's new
            // line equals hunk one's old line, so re-diffing the concatenated text would pair them.
            val before = "header\nshared\nmiddle\ntwo\nfooter\n"
            val after = "header\nuno\nmiddle\nshared\nfooter\n"
            editAsAgent(vm, before, after) { vm -> reportToolDiff(vm, oldText = before, newText = after) }

            // Decide the first hunk so the card is rebuilt from the one hunk that remains.
            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 0))
            runCurrent()

            val card =
                assertNotNull(
                    vm.state.value.turns
                        .filterIsInstance<Turn.Agent>()
                        .flatMap { it.blocks }
                        .filterIsInstance<Block.Diff>()
                        .firstOrNull { it.absolutePath == target.path },
                )
            // The surviving hunk renders removed-then-added, each line numbered by its real position.
            // The reverted hunk's lines are gone, and "shared" is not mistaken for an unchanged line.
            assertEquals(
                listOf(
                    DiffLine(4, '-', "two", DiffLineKind.REMOVED),
                    DiffLine(4, '+', "shared", DiffLineKind.ADDED),
                ),
                card.lines,
            )
            assertEquals(1, card.added)
            assertEquals(1, card.removed)
            // The card is still pending while one hunk is undecided.
            assertEquals(DiffDecision.PROPOSED, card.decision)
        }

    @Test
    fun refreshedDiffCardKeepsTheSamePreviewCapAsAFreshCard() =
        runTest {
            val vm = connectedViewModel()
            // A one-line change, then a block of twelve replacements: two hunks, and the larger one
            // runs past the ten-line preview cap.
            val before = "a\nx\n" + (1..12).joinToString("\n") { "r$it" } + "\n"
            val after = "b\nx\n" + (1..12).joinToString("\n") { "s$it" } + "\n"
            editAsAgent(vm, before, after) { vm -> reportToolDiff(vm, oldText = before, newText = after) }

            // Decide the first hunk so the card is rebuilt from the oversized one.
            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 0))
            runCurrent()

            val card =
                assertNotNull(
                    vm.state.value.turns
                        .filterIsInstance<Turn.Agent>()
                        .flatMap { it.blocks }
                        .filterIsInstance<Block.Diff>()
                        .firstOrNull { it.absolutePath == target.path },
                )
            // Ten lines of each kind are shown, as on a fresh card, while the counts cover all twelve.
            assertEquals(
                (1..10).map { DiffLine(it + 2, '-', "r$it", DiffLineKind.REMOVED) } +
                    (1..10).map { DiffLine(it + 2, '+', "s$it", DiffLineKind.ADDED) },
                card.lines,
            )
            assertEquals(12, card.added)
            assertEquals(12, card.removed)
        }

    @Test
    fun keepingEachHunkCompletesTheFileAsKeptWithoutWritingToDisk() =
        runTest {
            val vm = connectedViewModel()
            val before = "a\nold1\nb\nold2\nc\n"
            val after = "a\nnew1\nb\nnew2\nc\n"
            editAsAgent(vm, before, after)
            assertEquals(
                2,
                vm.state.value.reviewFileHunks
                    .getValue(target.path)
                    .size,
            )

            vm.dispatch(AgentIntent.KeepReviewHunk(target.path, hunkIndex = 0))
            runCurrent()
            assertEquals(before, vm.state.value.reviewOriginals[target.path])
            assertEquals("a\nnew1\nb\nold2\nc\n", vm.state.value.reviewPending[target.path])
            // Keep never writes: the edited contents stay exactly as the agent left them.
            assertEquals(after, target.readText())
            assertEquals(
                1,
                vm.state.value.reviewFileHunks
                    .getValue(target.path)
                    .size,
            )

            vm.dispatch(AgentIntent.KeepReviewHunk(target.path, hunkIndex = 0))
            runCurrent()
            assertNull(vm.state.value.reviewPending[target.path])
            // The last hunk completes the file, so it no longer offers per-hunk controls.
            assertTrue(
                vm.state.value.reviewFileHunks[target.path]
                    .isNullOrEmpty(),
            )
            assertEquals(after, target.readText())
        }

    @Test
    fun revertingEveryHunkCompletesTheFileAsReverted() =
        runTest {
            val vm = connectedViewModel()
            val before = "one\ntwo\nthree\n"
            val after = "ONE\ntwo\nTHREE\n"
            editAsAgent(vm, before, after)

            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 1))
            runCurrent()
            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 0))
            runCurrent()

            assertEquals(before, target.readText())
            assertTrue(
                vm.state.value.reviewFileHunks[target.path]
                    .isNullOrEmpty(),
            )
        }

    @Test
    fun aStaleIndexIsRefusedWithoutTouchingTheFile() =
        runTest {
            val vm = connectedViewModel()
            val after = "a\nNEW\nb\n"
            editAsAgent(vm, "a\nold\nb\n", after)

            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 7))
            runCurrent()
            assertEquals(after, target.readText())
            assertTrue(
                vm.state.value.reviewConflicts[target.path]
                    .orEmpty()
                    .contains("no longer pending"),
            )
        }

    @Test
    fun anOutsideEditBlocksHunkRevertsAndLeavesTheFileAlone() =
        runTest {
            val vm = connectedViewModel()
            editAsAgent(vm, "a\nold\nb\n", "a\nNEW\nb\n")

            val diverged = "a\nNEW\nb\nedited-by-user\n"
            target.writeText(diverged)
            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 0))
            runCurrent()

            assertEquals(diverged, target.readText())
            assertTrue(
                vm.state.value.reviewConflicts[target.path]
                    .orEmpty()
                    .contains("changed outside"),
            )
        }

    @Test
    fun aFileTheAgentCreatedNeverOffersHunks() =
        runTest {
            val vm = connectedViewModel()
            val created = File(projectDir, "Generated.kt")
            // The file does not exist beforehand, so there are no pre-edit lines to restore.
            startTurn(vm) { vm.writeTextFile(WriteTextFileRequest("s1", created.path, "brand new\n")) }

            assertTrue(
                vm.state.value.reviewFileHunks[created.path]
                    .isNullOrEmpty(),
            )
        }

    @Test
    fun trailingNewlineConventionIsPreservedAcrossHunkReverts() =
        runTest {
            val vm = connectedViewModel()
            // Neither version ends with a newline.
            editAsAgent(vm, "x\nold", "x\nnew")
            vm.dispatch(AgentIntent.RevertReviewHunk(target.path, hunkIndex = 0))
            runCurrent()
            assertEquals("x\nold", target.readText())
        }

    @Test
    fun feedbackAndReviewPointsFollowConfirmedWritesAndSurviveReopening() =
        runTest {
            val vm = connectedViewModel()
            val path = target.path
            editAsAgent(vm, "original", "accepted") { reportToolDiff(it, "original", "accepted") }
            vm.dispatch(AgentIntent.AcceptReviewFile(path))
            runCurrent()
            assertEquals(
                "Kept",
                vm.state.value
                    .reviewRows()
                    .single()
                    .statusLabel,
            )
            editAsAgent(vm, "accepted", "draft") { reportToolDiff(it, "accepted", "draft") }
            vm.dispatch(AgentIntent.ShowReview)
            runCurrent()
            vm.dispatch(AgentIntent.AddReviewComment(path, "", "Improve the fallback"))
            runCurrent()
            vm.dispatch(AgentIntent.ComposeReviewFeedback)
            runCurrent()
            assertNull(
                vm.state.value.reviewRevisions
                    .getValue(path)
                    .feedback,
            )
            val prompt = vm.state.value.composerInput
            assertTrue(prompt.contains("Improve the fallback"))
            startTurn(vm, prompt) {
                vm.writeTextFile(WriteTextFileRequest("s1", path, "revised"))
                reportToolDiff(vm, "draft", "revised")
            }

            fun verifyRevision(owner: AgentSessionViewModel) {
                val state = owner.state.value
                assertNull(state.reviewRows().single().statusLabel)
                val pairs = state.comparisons(path, state.latestDiffs()[path])
                assertTrue(pairs.changedAfterFeedback())
                assertEquals("draft", pairs.single { it.label == "Before feedback" }.before.text)
                assertEquals("accepted", pairs.single { it.label == "Last review" }.before.text)
                assertTrue(pairs.all { it.after.text == "revised" })
            }
            verifyRevision(vm)
            val id = assertNotNull(vm.state.value.activeRecordId)
            vm.dispatch(AgentIntent.ShowReview)
            runCurrent()
            vm.dispatch(AgentIntent.SelectReviewFile("wrong owner", path))
            vm.dispatch(AgentIntent.SelectReviewFile(id, "/outside.kt"))
            runCurrent()
            assertNull(vm.state.value.reviewTarget)
            vm.dispatch(AgentIntent.SelectReviewFile(id, path))
            runCurrent()
            assertEquals(
                path,
                vm.state.value.taskNavigation.tasks[id]
                    ?.reviewPath,
            )
            vm.shutdown()
            viewModels.remove(vm)
            val reopened = connectedViewModel()
            reopened.dispatch(AgentIntent.RestoreSession(id))
            runCurrent()
            verifyRevision(reopened)
            reopened.dispatch(AgentIntent.ShowReview)
            runCurrent()
            assertEquals(path, reopened.state.value.reviewTarget)
            reopened.dispatch(AgentIntent.DismissReviewFile(path))
            runCurrent()
            assertTrue(path in reopened.state.value.reviewConflicts)
            assertEquals("revised", target.readText())
            reopened.dispatch(AgentIntent.AcceptReviewFile(path))
            runCurrent()
            reopened.dispatch(AgentIntent.RestoreSession(id))
            runCurrent()
            assertEquals(
                "Kept",
                reopened.state.value
                    .reviewRows()
                    .single()
                    .statusLabel,
            )
            assertEquals(
                "revised",
                reopened.state.value.reviewRevisions
                    .getValue(path)
                    .reviewed
                    ?.text,
            )
            assertNull(
                reopened.state.value.reviewRevisions
                    .getValue(path)
                    .feedback,
            )
        }

    private fun connectedViewModel(): AgentSessionViewModel =
        AgentSessionViewModel(
            projectPath = projectPath,
            fileSystem = fileSystem,
            transportFactory = { transport },
        ).also { viewModels += it }

    /** Places [before] on disk, then lets the agent overwrite it with [after] through the real handler. */
    private suspend fun kotlinx.coroutines.test.TestScope.editAsAgent(
        vm: AgentSessionViewModel,
        before: String?,
        after: String,
        duringTurn: suspend (AgentSessionViewModel) -> Unit = {},
    ) {
        if (before != null) target.writeText(before)
        startTurn(vm) {
            vm.writeTextFile(WriteTextFileRequest("s1", target.path, after))
            duringTurn(vm)
        }
    }

    /** Reports the edit as a tool-call diff, the update that draws a diff card in the transcript. */
    private suspend fun reportToolDiff(
        vm: AgentSessionViewModel,
        oldText: String,
        newText: String,
    ) {
        vm.sessionUpdate(
            SessionNotification(
                sessionId = "s1",
                update =
                    SessionUpdate.ToolCallStart(
                        toolCallId = "call-edit",
                        title = "Edit Reader.kt",
                        kind = ToolKind.EDIT,
                        status = ToolCallStatus.IN_PROGRESS,
                        content =
                            listOf(
                                ToolCallContent(
                                    type = "diff",
                                    path = target.path,
                                    oldText = oldText,
                                    newText = newText,
                                ),
                            ),
                    ),
            ),
        )
    }

    /** Opens a streaming turn, the only state in which an agent file write is accepted, then ends it. */
    private suspend fun kotlinx.coroutines.test.TestScope.startTurn(
        vm: AgentSessionViewModel,
        prompt: String = "Edit the file",
        edit: suspend () -> Unit,
    ) {
        vm.dispatch(AgentIntent.EnsureConnected)
        runCurrent()
        vm.dispatch(AgentIntent.SetPermission(PermissionKind.EDIT, PermissionPolicy.AUTO))
        runCurrent()
        vm.dispatch(AgentIntent.Send(prompt))
        runCurrent()
        edit()
        runCurrent()
        // Review decisions are refused while the agent is running, so finish the turn first.
        transport.finishTurn()
        runCurrent()
    }
}
