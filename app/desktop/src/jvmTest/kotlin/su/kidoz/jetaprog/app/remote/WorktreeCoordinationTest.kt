package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal suspend fun ExplorerFixture.saveDashboardCopy() {
    val sync = RemoteCopies(SshTransport(TestHost(testConfig())), storage)
    sync.download(sync.compare(target)) { false }
}

class WorktreeCoordinationTest {
    private suspend fun DashboardModel.step(intent: CoordinationIntent): CoordinationState {
        dispatch(intent)
        return assertNotNull(state.first { it.coordination?.busy != true }.coordination)
    }

    @Test
    fun onlyExplicitAgentLaunchesInRunningRemoteTabsCount() {
        val target = SshEndpoint("studio", "/code")
        val run = RemoteAgent.CLAUDE.command(target, "claude")
        assertEquals(RemoteAgent.CLAUDE, run.agent)
        assertNull(RemoteCommand("Claude Code", "/code", listOf("make")).agent)
        val agent = TerminalTab(1, "renamed", "/", remote = true, isRunning = true, sshAgent = run.agent?.label)
        val tabs =
            listOf(
                agent,
                agent.copy(id = 2, isRunning = false),
                agent.copy(id = 3, remote = false),
                agent.copy(id = 4, sshAgent = null, name = "SSH · studio · Claude Code"),
            )
        assertEquals(listOf(AgentTerminal(1, agent.navigationId, "Claude Code")), TerminalState(tabs).agentTerminals())
    }

    @Test
    fun groupsSavedFolderAliasesByHostPortAndResolvedPathWithoutCountingOfflineChats() {
        val source = SavedWorkspace(SshEndpoint("dev@studio", "/shop"), "a", true)
        val alias = SavedWorkspace(source.target.copy(folder = "/alias"), "b", true, resolved = "/shop")
        val other =
            listOf(
                source.copy(target = source.target.copy(port = "2222"), path = "c"),
                source.copy(target = source.target.copy(host = "lab"), path = "d"),
                source.copy(resolved = "/shop-two", path = "e"),
            )
        val members = (other + source + alias).groupBy { it.checkout() }.getValue(source.target)
        assertEquals(listOf(source, alias), members)
        val chats =
            mapOf("a" to RemoteChatState(status = ChatStatus.BUSY), "b" to RemoteChatState(status = ChatStatus.OFFLINE))
        val sessions = DashboardSessions(chats, mapOf("b" to listOf(AgentTerminal(3, "id", "Codex"))))
        assertEquals(2, sessions.agentCount(members))
        assertEquals(1, sessions.copy(terminals = emptyMap()).agentCount(members))
        assertEquals(
            2,
            DashboardSessions(chats + ("b" to RemoteChatState(status = ChatStatus.RECONNECTING))).agentCount(members),
        )
    }

    @Test
    fun readsLinkedStagedAndWorkingDiffsWithoutChangingEitherCheckout() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            saveDashboardCopy()
            val model = DashboardModel(copies, scope) { error("Unexpected open") }
            model.load(local.path)
            val before = host.requests.size
            model.step(CoordinationIntent.Open(target))
            assertEquals(before, host.requests.size)
            linked.resolve("Cart.kt").writeText("index")
            fixtureGit("-C", linked.path, "add", "Cart.kt")
            linked.resolve("Cart.kt").writeText("working")
            val list = assertNotNull(model.step(CoordinationIntent.Refresh).list)
            assertEquals(1, list.entries.single { !it.main }.changes)
            val files = model.step(CoordinationIntent.Changes(linked.path))
            assertEquals(listOf(GitEntry("Cart.kt", "MM")), files.status?.entries)
            val index = assertNotNull(model.step(CoordinationIntent.Diff("Cart.kt", true)).status?.diff)
            assertEquals("base", index.left)
            assertEquals("index", index.right)
            assertNull(model.step(CoordinationIntent.Back).status?.diff)
            val working = assertNotNull(model.step(CoordinationIntent.Diff("Cart.kt", false)).status?.diff)
            assertEquals("index", working.left)
            assertEquals("working", working.right)
            assertEquals("index", fixtureGit("-C", linked.path, "show", ":Cart.kt"))
            assertEquals("working", linked.resolve("Cart.kt").readText())
            assertEquals("base", remote.resolve("Cart.kt").readText())
            assertFalse(copies.directory(target.copy(folder = linked.path)).exists())
            assertEquals(0, host.uploads)
        }

    @Test
    fun rejectsReassignedWorktreeAndUnknownRowsThenAllowsRefresh() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            saveDashboardCopy()
            val model = DashboardModel(copies, scope) { error("Unexpected open") }
            model.load(null)
            model.step(CoordinationIntent.Open(target))
            val initial = model.step(CoordinationIntent.Refresh)
            val count = host.requests.size
            assertEquals(initial, model.step(CoordinationIntent.Changes(root.path)))
            assertEquals(count, host.requests.size)
            fixtureGit("-C", linked.path, "switch", "-c", "replacement")
            val refusal = model.step(CoordinationIntent.Changes(linked.path))
            assertTrue(refusal.error.orEmpty().contains("Worktree changed"))
            assertNull(refusal.status)
            model.step(CoordinationIntent.Back)
            model.step(CoordinationIntent.Refresh)
            assertEquals("replacement", model.step(CoordinationIntent.Changes(linked.path)).status?.branch)
            model.step(CoordinationIntent.Back)
            model.dispatch(CoordinationIntent.Back)
            assertNull(model.state.value.coordination)
        }

    @Test
    fun leavingBeforeReadStartsInvalidatesPendingResult() =
        withExplorer { scope ->
            worktreeFixture()
            saveDashboardCopy()
            val model = DashboardModel(copies, scope) { error("Unexpected open") }
            model.load(null)
            val count = host.requests.size
            model.step(CoordinationIntent.Open(target))
            model.dispatch(CoordinationIntent.Refresh)
            model.dispatch(CoordinationIntent.Refresh)
            model.dispatch(CoordinationIntent.Back)
            yield()
            assertNull(model.state.value.coordination)
            assertEquals(count, host.requests.size)
        }
}
