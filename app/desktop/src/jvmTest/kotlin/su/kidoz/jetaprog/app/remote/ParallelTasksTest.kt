package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal suspend fun RemoteChat.until(predicate: (RemoteChatState) -> Boolean): RemoteChatState =
    withTimeout(20000) { state.first(predicate) }

internal suspend fun ExplorerFixture.taskChats(
    scope: CoroutineScope,
    rows: List<WorktreeEntry>,
): Map<SavedWorkspace, RemoteChat> {
    val config = testConfig()
    val sync = RemoteCopies(SshTransport(TestHost(config)), storage)
    val adapter = root.resolve("offline adapter")
    adapter.writeText(checkNotNull(ChatFixture::class.java.getResource("/ssh/agent.py")).readText())
    check(adapter.setExecutable(true))
    remote.resolve(".git/info/exclude").appendText("\n/events\n/history\n")
    return rows.associate { row ->
        val endpoint = target.copy(folder = row.path)
        sync.download(sync.compare(endpoint)) { false }
        val copy = sync.overview().single { it.target == endpoint }
        val chat =
            RemoteChat(
                endpoint,
                scope,
                root.resolve("private/${endpoint.id}"),
                trust = { true },
                command = {
                    val args = endpoint.agentCommand(it)
                    if (config ==
                        null
                    ) {
                        listOf("/bin/sh", "-c", args.last())
                    } else {
                        listOf("ssh", "-F", config) + args.drop(1)
                    }
                },
            )
        chat.until { it.status == ChatStatus.OFFLINE }
        chat.dispatch(ChatIntent.Adapter(adapter.path))
        chat.until { it.adapter == adapter.path }
        copy to chat
    }
}

private suspend fun DashboardModel.step(intent: CoordinationIntent): CoordinationState {
    dispatch(intent)
    return assertNotNull(state.first { it.coordination?.busy != true }.coordination)
}

class ParallelTasksTest {
    @Test
    fun concurrentChatsKeepApprovalAndCancellationSeparateAndReviewBothKindsOfChanges() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val rows = checkNotNull(copies.git(target, remote.path, GitRequest(GitAction.WORKTREES)).worktrees).entries
            val chats = taskChats(scope, rows)
            val source = chats.keys.single { it.target == target }
            val main = chats.getValue(source)
            val cart = chats.values.single { it !== main }
            try {
                val model =
                    DashboardModel(copies, scope, { current, _, tasks ->
                        launchWorktreeTasks(tasks, chats::get) { copies.verifyTask(current, it) }
                    }) { error("Unexpected open") }
                model.load(local.path)
                model.step(CoordinationIntent.Open(target))
                model.step(CoordinationIntent.Refresh)
                model.step(CoordinationIntent.Assign)
                for ((copy, chat) in chats) {
                    val row = rows.single { it.path == copy.resolved }
                    val prompt = if (row.main) "wait" else "permission"
                    val state = chat.state.value
                    val entry = state.assignment(copy, row, prompt)
                    model.step(CoordinationIntent.Edit(entry))
                }
                withContext(Dispatchers.Main) {
                    model.dispatch(CoordinationIntent.Launch)
                    model.dispatch(CoordinationIntent.Launch)
                }
                assertNull(
                    model.state.value.coordination
                        ?.drafts,
                )
                main.until { it.lines.lastOrNull()?.text == "Waiting" }
                val approval = assertNotNull(cart.until { it.approval != null }.approval)
                assertEquals(
                    TaskPhase.RUNNING,
                    main.state.value.task
                        ?.phase,
                )
                assertEquals(
                    TaskPhase.RUNNING,
                    cart.state.value.task
                        ?.phase,
                )
                main.dispatch(ChatIntent.Stop)
                main.until { it.task?.phase == TaskPhase.CANCELLED }
                assertEquals(approval, cart.state.value.approval)
                linked.resolve("Cart.kt").writeText("committed")
                fixtureGit("-C", linked.path, "commit", "-am", "Cart change")
                linked.resolve("Cart.kt").writeText("working")
                cart.dispatch(ChatIntent.Decide(approval, true))
                val task = assertNotNull(cart.until { it.task?.phase == TaskPhase.COMPLETED }.task)
                val review = model.step(CoordinationIntent.Review(linked.path, task))
                assertEquals(listOf(HistoryFile("Cart.kt", "M")), review.result?.detail?.files, review.error)
                val diff = model.step(CoordinationIntent.CommittedDiff("Cart.kt")).result?.diff
                assertEquals("base", diff?.left)
                assertEquals("committed", diff?.right)
                model.step(CoordinationIntent.Back)
                val edits = model.step(CoordinationIntent.Diff("Cart.kt", false)).status?.diff
                assertEquals("committed", edits?.left)
                assertEquals("working", edits?.right)
                assertEquals("base", remote.resolve("Cart.kt").readText())
                assertEquals(
                    listOf("prompt wait"),
                    remote.resolve("events").readLines().filter { it.startsWith("prompt") },
                )
                assertEquals(
                    listOf("prompt permission"),
                    linked.resolve("events").readLines().filter { it.startsWith("prompt") },
                )
            } finally {
                chats.values.forEach { it.shutdown() }
            }
        }

    @Test
    fun dirtyOrReassignedCheckoutsCannotReceiveTasks() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val rows = checkNotNull(copies.git(target, remote.path, GitRequest(GitAction.WORKTREES)).worktrees).entries
            val chats = taskChats(scope, rows)
            val source = chats.keys.single { it.target == target }
            val cart = chats.keys.single { it != source }
            val row = rows.single { !it.main }
            val state = chats.getValue(cart).state.value
            val task = state.assignment(cart, row, "private")
            try {
                assertTrue(copies.verifyTask(source, task))
                linked.resolve("Cart.kt").writeText("other work")
                assertFalse(copies.verifyTask(source, task))
                linked.resolve("Cart.kt").writeText("base")
                fixtureGit("-C", linked.path, "switch", "-c", "different")
                assertFalse(copies.verifyTask(source, task))
                withContext(Dispatchers.Main) {
                    assertNull(launchWorktreeTasks(listOf(task), chats::get) { copies.verifyTask(source, it) })
                }
                chats.getValue(cart).until { it.task?.phase == TaskPhase.FAILED }
                assertFalse(linked.resolve("events").exists())
            } finally {
                chats.values.forEach { it.shutdown() }
            }
        }

    private suspend fun ChatFixture.entry(
        chat: RemoteChat,
        text: String,
    ): TaskAssignment {
        chat.until { it.status == ChatStatus.OFFLINE }
        chat.dispatch(ChatIntent.Adapter(adapter.path))
        val state = chat.until { it.adapter == adapter.path }
        val copy = SavedWorkspace(host, remote.path, true)
        val row =
            WorktreeEntry(remote.path, "a".repeat(40), "refs/heads/topic", false, false, false, true, 0, false, "")
        return state.assignment(copy, row, text)
    }

    @Test
    fun fourthTaskWaitsForASlotAndQueuedCancellationNeverSends() =
        runBlocking {
            val fixtures = List(5) { ChatFixture(this) }
            val chats = fixtures.map { it.model() }
            try {
                val entries =
                    fixtures.mapIndexed { index, fixture ->
                        fixture.entry(chats[index], if (index < 3) "wait" else "next")
                    }
                val byCopy = entries.map { it.copy }.zip(chats).toMap()
                withContext(Dispatchers.Main) {
                    assertNotNull(launchWorktreeTasks(entries + entries.first(), byCopy::get) { true })
                    assertNull(launchWorktreeTasks(entries, byCopy::get) { true })
                    assertNotNull(launchWorktreeTasks(entries, byCopy::get) { true })
                }
                chats.take(3).forEach { chat -> chat.until { it.lines.lastOrNull()?.text == "Waiting" } }
                assertEquals(
                    TaskPhase.QUEUED,
                    chats[3]
                        .state.value.task
                        ?.phase,
                )
                chats[4].dispatch(ChatIntent.Stop)
                chats[4].until { it.task?.phase == TaskPhase.CANCELLED }
                chats.first().dispatch(ChatIntent.Stop)
                chats[3].until { it.task?.phase == TaskPhase.COMPLETED }
                assertEquals(1, fixtures[3].events.count { it == "prompt next" })
                assertTrue(fixtures[4].events.isEmpty())
            } finally {
                chats.forEach { it.shutdown() }
                fixtures.forEach { it.close() }
            }
        }

    @Test
    fun requiresTrustAndRejectsReplacingTheSelectedChat() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val chat = fixture.model(trusted = false)
                val replacement = fixture.model()
                try {
                    val task = fixture.entry(chat, "unsent")
                    fixture.entry(replacement, "different")
                    withContext(Dispatchers.Main) {
                        assertNotNull(launchWorktreeTasks(listOf(task), { replacement }) { true })
                        assertNull(launchWorktreeTasks(listOf(task), { chat }) { true })
                    }
                    chat.until { it.task?.phase == TaskPhase.FAILED }
                    assertTrue(fixture.events.isEmpty())
                } finally {
                    chat.shutdown()
                    replacement.shutdown()
                }
            }
        }

    @Test
    fun resumesAnExistingChatAndSendsExactlyOnce() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val chat = fixture.model()
                try {
                    val task = fixture.entry(chat, "first")
                    withContext(Dispatchers.Main) {
                        assertNull(launchWorktreeTasks(listOf(task), { chat }) { true })
                    }
                    chat.until { it.task?.phase == TaskPhase.COMPLETED }
                    chat.dispatch(ChatIntent.Disconnect)
                    val offline = chat.until { it.canResumeOffline }
                    val next = offline.assignment(task.copy, task.row, "second")
                    withContext(Dispatchers.Main) {
                        assertNull(launchWorktreeTasks(listOf(next), { chat }) { true })
                    }
                    chat.until { it.task?.phase == TaskPhase.COMPLETED }
                    assertEquals(1, fixture.events.count { it == "session/load" })
                    assertEquals(1, fixture.events.count { it == "prompt second" })
                    assertFalse(fixture.reference.readText().contains("second"))
                } finally {
                    chat.shutdown()
                }
            }
        }

    @Test
    fun interruptionFailsTaskWithoutReplayAndPreservesNewDraft() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val chat = fixture.model()
                try {
                    val task = fixture.entry(chat, "drop")
                    withContext(Dispatchers.Main) {
                        assertNull(launchWorktreeTasks(listOf(task), { chat }) { true })
                    }
                    chat.until { it.task?.phase == TaskPhase.FAILED && it.status == ChatStatus.READY }
                    assertEquals(1, fixture.events.count { it == "prompt drop" })
                    chat.dispatch(ChatIntent.Draft("keep this"))
                    chat.until { it.draft == "keep this" }
                    withContext(Dispatchers.Main) {
                        assertNotNull(
                            launchWorktreeTasks(
                                listOf(chat.state.value.assignment(task.copy, task.row, "second")),
                                { chat },
                            ) { true },
                        )
                    }
                    assertEquals("keep this", chat.state.value.draft)
                } finally {
                    chat.shutdown()
                }
            }
        }
}
