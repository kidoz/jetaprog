package su.kidoz.jetaprog.app.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import su.kidoz.jetaprog.app.agent.GitHubPull
import su.kidoz.jetaprog.app.agent.GitHubReview
import su.kidoz.jetaprog.app.agent.PullAuthor
import su.kidoz.jetaprog.app.agent.PullCheck
import su.kidoz.jetaprog.app.agent.PullCheckout
import su.kidoz.jetaprog.app.agent.PullReport
import su.kidoz.jetaprog.app.remote.AgentTerminal
import su.kidoz.jetaprog.app.remote.BlamePage
import su.kidoz.jetaprog.app.remote.BlameRow
import su.kidoz.jetaprog.app.remote.BranchComparison
import su.kidoz.jetaprog.app.remote.BranchList
import su.kidoz.jetaprog.app.remote.BranchRef
import su.kidoz.jetaprog.app.remote.BranchState
import su.kidoz.jetaprog.app.remote.ChatLine
import su.kidoz.jetaprog.app.remote.ChatStatus
import su.kidoz.jetaprog.app.remote.CheckAttempt
import su.kidoz.jetaprog.app.remote.CheckResult
import su.kidoz.jetaprog.app.remote.CommitReview
import su.kidoz.jetaprog.app.remote.ComparisonIntent
import su.kidoz.jetaprog.app.remote.ConflictSnapshot
import su.kidoz.jetaprog.app.remote.ConflictState
import su.kidoz.jetaprog.app.remote.ConnectionCheck
import su.kidoz.jetaprog.app.remote.CoordinationIntent
import su.kidoz.jetaprog.app.remote.CoordinationState
import su.kidoz.jetaprog.app.remote.DashboardActions
import su.kidoz.jetaprog.app.remote.DashboardIntent
import su.kidoz.jetaprog.app.remote.DashboardState
import su.kidoz.jetaprog.app.remote.EnvironmentActions
import su.kidoz.jetaprog.app.remote.EnvironmentPanel
import su.kidoz.jetaprog.app.remote.EnvironmentState
import su.kidoz.jetaprog.app.remote.ExplorerState
import su.kidoz.jetaprog.app.remote.FileOperation
import su.kidoz.jetaprog.app.remote.FileReview
import su.kidoz.jetaprog.app.remote.FileStatus
import su.kidoz.jetaprog.app.remote.FolderChange
import su.kidoz.jetaprog.app.remote.FolderEntry
import su.kidoz.jetaprog.app.remote.FolderPage
import su.kidoz.jetaprog.app.remote.GitAction
import su.kidoz.jetaprog.app.remote.GitCommitState
import su.kidoz.jetaprog.app.remote.GitEntry
import su.kidoz.jetaprog.app.remote.GitStatus
import su.kidoz.jetaprog.app.remote.GitSyncState
import su.kidoz.jetaprog.app.remote.GuideIntent
import su.kidoz.jetaprog.app.remote.GuidedMerge
import su.kidoz.jetaprog.app.remote.HistoryCommit
import su.kidoz.jetaprog.app.remote.HistoryDetail
import su.kidoz.jetaprog.app.remote.HistoryFile
import su.kidoz.jetaprog.app.remote.HistoryQuery
import su.kidoz.jetaprog.app.remote.HistoryState
import su.kidoz.jetaprog.app.remote.HostResources
import su.kidoz.jetaprog.app.remote.IntegrationLink
import su.kidoz.jetaprog.app.remote.IntegrationPull
import su.kidoz.jetaprog.app.remote.IntegrationSnapshot
import su.kidoz.jetaprog.app.remote.IntegrationState
import su.kidoz.jetaprog.app.remote.IntegrationTarget
import su.kidoz.jetaprog.app.remote.JournalIntent
import su.kidoz.jetaprog.app.remote.ManagementState
import su.kidoz.jetaprog.app.remote.MergeCheckout
import su.kidoz.jetaprog.app.remote.MergeDraft
import su.kidoz.jetaprog.app.remote.MergeForecast
import su.kidoz.jetaprog.app.remote.MergeKind
import su.kidoz.jetaprog.app.remote.MergeReceipt
import su.kidoz.jetaprog.app.remote.MonitorState
import su.kidoz.jetaprog.app.remote.PendingSync
import su.kidoz.jetaprog.app.remote.PendingSyncPanel
import su.kidoz.jetaprog.app.remote.PortForward
import su.kidoz.jetaprog.app.remote.PullWatch
import su.kidoz.jetaprog.app.remote.QueueEntry
import su.kidoz.jetaprog.app.remote.QueuePhase
import su.kidoz.jetaprog.app.remote.QueueState
import su.kidoz.jetaprog.app.remote.RemoteChange
import su.kidoz.jetaprog.app.remote.RemoteChatPanel
import su.kidoz.jetaprog.app.remote.RemoteChatState
import su.kidoz.jetaprog.app.remote.RemoteDashboardPanel
import su.kidoz.jetaprog.app.remote.RemoteEdit
import su.kidoz.jetaprog.app.remote.RemoteExplorerPanel
import su.kidoz.jetaprog.app.remote.RemoteFileReview
import su.kidoz.jetaprog.app.remote.RemoteGitState
import su.kidoz.jetaprog.app.remote.RemoteMergePanel
import su.kidoz.jetaprog.app.remote.RemotePanel
import su.kidoz.jetaprog.app.remote.RemotePlan
import su.kidoz.jetaprog.app.remote.RemoteQueuePanel
import su.kidoz.jetaprog.app.remote.RemoteRunDialog
import su.kidoz.jetaprog.app.remote.RemoteSearchState
import su.kidoz.jetaprog.app.remote.RemoteService
import su.kidoz.jetaprog.app.remote.RemoteSnapshot
import su.kidoz.jetaprog.app.remote.RemoteState
import su.kidoz.jetaprog.app.remote.RemoteText
import su.kidoz.jetaprog.app.remote.ReplaceState
import su.kidoz.jetaprog.app.remote.ReplayPlan
import su.kidoz.jetaprog.app.remote.SavedWorkspace
import su.kidoz.jetaprog.app.remote.SearchHit
import su.kidoz.jetaprog.app.remote.SearchQuery
import su.kidoz.jetaprog.app.remote.SearchResults
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.remote.StashEntry
import su.kidoz.jetaprog.app.remote.StashSnapshot
import su.kidoz.jetaprog.app.remote.StashState
import su.kidoz.jetaprog.app.remote.SyncDirection
import su.kidoz.jetaprog.app.remote.SyncPreview
import su.kidoz.jetaprog.app.remote.SyncSummary
import su.kidoz.jetaprog.app.remote.TaskArchive
import su.kidoz.jetaprog.app.remote.TaskComparison
import su.kidoz.jetaprog.app.remote.TaskFilters
import su.kidoz.jetaprog.app.remote.TaskPhase
import su.kidoz.jetaprog.app.remote.TaskRecord
import su.kidoz.jetaprog.app.remote.TaskResult
import su.kidoz.jetaprog.app.remote.TransferStatus
import su.kidoz.jetaprog.app.remote.Verification
import su.kidoz.jetaprog.app.remote.VerificationIntent
import su.kidoz.jetaprog.app.remote.WorktreeEntry
import su.kidoz.jetaprog.app.remote.WorktreeList
import su.kidoz.jetaprog.app.remote.WorktreeState
import su.kidoz.jetaprog.app.remote.WorktreeTask
import su.kidoz.jetaprog.app.remote.assignment
import su.kidoz.jetaprog.app.remote.checkPresets
import su.kidoz.jetaprog.app.remote.snapshot
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.configuration.ConfigurationState
import java.io.File

@Composable
internal fun RemoteWorkspaceSpecimen() {
    var visible by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    val host = SshEndpoint("dev@studio", "/srv/shop")
    val snapshot = RemoteSnapshot(host.folder, listOf(RemoteText("README.md", ""), RemoteText("src/Main.kt", "")))
    val changes =
        listOf(
            RemoteChange("README.md", null, "new", SyncDirection.PULL),
            RemoteChange("src/Main.kt", "here", "there", SyncDirection.CONFLICT),
            RemoteChange("tests/ShopTest.kt", "new", null, SyncDirection.PUSH),
        )
    if (running) {
        RemoteRunDialog(
            host,
            ConfigurationState(),
            { error("No configurations in this specimen") },
            { running = false },
            { running = false },
            { running = false },
        )
    } else if (visible) {
        val plan = RemotePlan(host, File("SSH-shop"), snapshot, changes)
        RemotePanel(RemoteState(host, listOf(host), plan), {}, { visible = false }, {}, { running = true })
    } else {
        IntelliJButton("Remote Workspaces", { visible = true })
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteWorkspacePreview() {
    JetaProgTheme { RemoteWorkspaceSpecimen() }
}

@Composable
internal fun RemoteChatSpecimen() {
    val state =
        RemoteChatState(
            status = ChatStatus.READY,
            lines =
                listOf(
                    ChatLine("You", "Which tests cover postal codes?"),
                    ChatLine("Tool", "Search tests · completed"),
                    ChatLine("Agent", "See `PostalCodeTest.kt` in the shipping module."),
                ),
        )
    RemoteChatPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteChatPreview() {
    JetaProgTheme { RemoteChatSpecimen() }
}

@Composable
internal fun RemoteDashboardSpecimen() {
    val studio = SshEndpoint("dev@studio", "/srv/shop")
    val lab = SshEndpoint("lab", "/srv/analytics")
    val time = remember { System.currentTimeMillis() }
    var state by remember {
        mutableStateOf(
            DashboardState(
                workspaces =
                    listOf(
                        SavedWorkspace(studio, "shop", true, SyncSummary(time, 2, 1, 0, 0, 3), pending = 2),
                        SavedWorkspace(lab, "analytics", true, SyncSummary(time, 0, 0, 1, 0, 0)),
                    ),
                loading = false,
                selected = studio,
                checks =
                    mapOf(
                        studio to ConnectionCheck(time, 84),
                        lab to ConnectionCheck(time, failure = "Check your SSH key or agent."),
                    ),
            ),
        )
    }
    var visible by remember { mutableStateOf(true) }
    if (visible) {
        val actions =
            DashboardActions(
                dispatch = {
                    when (it) {
                        is DashboardIntent.Search -> state = state.copy(query = it.query)
                        is DashboardIntent.Select -> state = state.copy(selected = it.target)
                        else -> Unit
                    }
                },
                dismiss = { visible = false },
                workspaces = {},
                agent = { _, _ -> },
            )
        RemoteDashboardPanel(state, "shop", mapOf("shop" to RemoteChatState(status = ChatStatus.BUSY)), actions)
    } else {
        IntelliJButton("Remote Dashboard", { visible = true })
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteDashboardPreview() {
    JetaProgTheme { RemoteDashboardSpecimen() }
}

@Composable
internal fun RemoteEnvironmentSpecimen() {
    val gib = 1024L * 1024 * 1024
    val resources = HostResources(8, 1.28, 240 * gib, 82 * gib, 16 * gib, 6 * gib, false)
    EnvironmentPanel(
        SshEndpoint("dev@studio", "/srv/shop"),
        EnvironmentState(resources, remember { System.currentTimeMillis() }, monitoring = true),
        listOf(PortForward(8080, 3000, listening = true, clients = 2)),
        listOf(RemoteService(1, "api", "SSH · studio · Shop API", true, null)),
        EnvironmentActions({}, {}, {}, {}, {}, {}),
    )
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteEnvironmentPreview() {
    JetaProgTheme { RemoteEnvironmentSpecimen() }
}

@Composable
internal fun RemoteReviewSpecimen() {
    val review =
        FileReview(
            RemoteChange("src/Shop.kt", "local", "remote", SyncDirection.CONFLICT),
            "fun total(items: List<Item>): Int {\n    val tax = 5\n    return items.sumOf { it.cost } + tax\n}",
            "fun total(items: List<Item>): Int {\n    val tax = 10\n    return items.sumOf { it.cost } + tax\n}",
        )
    RemoteFileReview(RemoteState(SshEndpoint("dev@studio", "/srv/shop"), review = review), {}, {})
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteReviewPreview() {
    JetaProgTheme { RemoteReviewSpecimen() }
}

@Composable
internal fun RemoteMergeSpecimen() {
    val review =
        FileReview(
            RemoteChange("src/Shop.kt", "local", "remote", SyncDirection.CONFLICT),
            "val tax = 7\nval price = 100\nval city = \"Paris\"\n",
            "val tax = 8\nval price = 120\nval city = \"Rome\"\n",
            "val tax = 5\nval price = 100\nval city = \"Rome\"\n",
        )
    RemoteMergePanel(RemoteState(SshEndpoint("dev@studio", "/srv/shop"), review = review), {}) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteMergePreview() {
    JetaProgTheme { RemoteMergeSpecimen() }
}

@Composable
internal fun PendingSyncSpecimen() {
    val target = SshEndpoint("dev@studio", "/srv/shop")
    val upload = PendingSync("src/Shop.kt", target.folder, "local", "remote", "base", "upload")
    val draft = MergeDraft(listOf(null), 0, null, true)
    val entries = listOf(upload, upload.copy(path = "src/Cart.kt", revision = "merge", draft = draft))
    PendingSyncPanel(RemoteState(target, pending = entries)) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun PendingSyncPreview() {
    JetaProgTheme { PendingSyncSpecimen() }
}

@Composable
internal fun RemoteQueueSpecimen() {
    val upload = RemoteChange("src/Shop.kt", "here", "base", SyncDirection.PUSH, "base")
    val download = RemoteChange("README.md", null, "there", SyncDirection.PULL)
    val entries =
        listOf(
            QueueEntry(upload, TransferStatus.DONE),
            QueueEntry(upload.copy(path = "src/Cart.kt"), TransferStatus.FAILED, "Save the file and compare again."),
            QueueEntry(download, TransferStatus.ACTIVE),
            QueueEntry(download.copy(path = "docs/guide.md")),
        )
    val queue = QueueState(entries, phase = QueuePhase.RUNNING)
    RemoteQueuePanel(SshEndpoint("dev@studio", "/srv/shop"), queue, {}, {})
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteQueuePreview() {
    JetaProgTheme { RemoteQueueSpecimen() }
}

@Composable
internal fun RemoteExplorerSpecimen() {
    val entries =
        listOf(
            FolderEntry("src", true, 0),
            FolderEntry("tests", true, 0),
            FolderEntry("build.gradle.kts", false, 2238),
            FolderEntry("README.md", false, 981),
        )
    val state =
        ExplorerState(
            page = FolderPage(entries, entries.size),
            skipped = 3,
            selected =
                mapOf(
                    "README.md" to 981,
                ),
        )
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteExplorerPreview() {
    JetaProgTheme { RemoteExplorerSpecimen() }
}

@Composable
internal fun RemoteEditSpecimen(changed: Boolean = false) {
    val file = RemoteText("src/Cart.kt", "fun total() = 25\n")
    val state =
        ExplorerState(
            resolved = "/srv/shop",
            page = FolderPage(emptyList(), 0),
            preview = file,
            edit = RemoteEdit("fun total() = 27\n"),
            monitor = MonitorState(status = if (changed) FileStatus(file.path, "new") else null),
        )
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteEditPreview() {
    JetaProgTheme { RemoteEditSpecimen() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteMonitorPreview() {
    JetaProgTheme { RemoteEditSpecimen(changed = true) }
}

@Composable
internal fun RemoteManagementSpecimen() {
    val entry = FolderEntry("Cart.kt", false, 1260, "0".repeat(64))
    val change = FolderChange(FileOperation.MOVE, entry, "src/checkout")
    val state = ExplorerState(folder = "src", management = ManagementState(entry, change))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteManagementPreview() {
    JetaProgTheme { RemoteManagementSpecimen() }
}

@Composable
internal fun RemoteSearchSpecimen(replacing: Boolean = false) {
    val query = SearchQuery("src", "total", true, true, false, false, "*.kt")
    val hits =
        listOf(
            SearchHit("src/Cart.kt", "sample", 12, 5, 120, "fun ", "total", "() = 27"),
            SearchHit("src/Checkout.kt", "sample", 24, 12, 269, "val sum = ", "total", "()"),
        )
    val search = RemoteSearchState(query, SearchResults(hits, 18, 1, false))
    val replace = if (replacing) ReplaceState(hits.groupBy { it.path }, text = "subtotal") else null
    val state = ExplorerState(folder = query.folder, search = search, replacing = replace)
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteSearchPreview() {
    JetaProgTheme { RemoteSearchSpecimen() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteReplacePreview() {
    JetaProgTheme { RemoteSearchSpecimen(replacing = true) }
}

@Composable
internal fun RemoteGitSpecimen() {
    val entries =
        listOf(
            GitEntry("src/Cart.kt", "MM"),
            GitEntry("src/Checkout.kt", ".M"),
            GitEntry("tests/CartTest.kt", ".?"),
        )
    val git = RemoteGitState(GitStatus("feature/cart", "a21f95d7".repeat(5), entries))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), ExplorerState(git = git)) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteGitPreview() {
    JetaProgTheme { RemoteGitSpecimen() }
}

@Composable
internal fun RemoteHistorySpecimen() {
    val head = "a21f95d7".repeat(5)
    val commits =
        listOf(
            HistoryCommit(head, "Morgan Lee", "2026-12-27", "Update cart totals after discounts"),
            HistoryCommit("473ad3b1".repeat(5), "Taylor Chen", "2026-12-26", "Cover an empty cart"),
        )
    val log = HistoryState(HistoryQuery(anchor = head), "feature/cart · a21f95d7", commits, false)
    val state = ExplorerState(git = RemoteGitState(log = log))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteHistoryPreview() {
    JetaProgTheme { RemoteHistorySpecimen() }
}

@Composable
internal fun RemoteBlameSpecimen() {
    val latest = HistoryCommit("a21f95d7".repeat(5), "Morgan Lee", "2026-12-27T13:40:00+03:00", "Apply discounts")
    val first = HistoryCommit("473ad3b1".repeat(5), "Taylor Chen", "2026-12-26T09:30:00+03:00", "Add cart")
    val rows =
        listOf(
            BlameRow(first, "fun total(): Int {"),
            BlameRow(latest, "    return price - discount"),
            BlameRow(first, "}"),
        )
    val file = RemoteText("src/Cart.kt", rows.joinToString("\n") { it.text })
    val log =
        HistoryState(
            HistoryQuery(path = file.path, anchor = latest.id, blame = true),
            "feature/cart · a21f95d7",
            emptyList(),
            false,
            blame = BlamePage(rows.size, 0, rows, file.hash),
            selected = 2,
        )
    val state = ExplorerState(preview = file, git = RemoteGitState(log = log))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteBlamePreview() {
    JetaProgTheme { RemoteBlameSpecimen() }
}

@Composable
internal fun RemoteBranchesSpecimen() {
    val head = "a21f95d7".repeat(5)
    val main = "341adcc2".repeat(5)
    val refs =
        listOf(
            BranchRef("refs/heads/feature/cart", head, "refs/remotes/origin/feature/cart", "ahead 2", true),
            BranchRef("refs/heads/main", main, "refs/remotes/origin/main"),
            BranchRef("refs/remotes/origin/main", main),
        )
    val status = GitStatus("feature/cart", head, emptyList(), branches = BranchList(refs.first().ref, refs))
    val state = ExplorerState(git = RemoteGitState(branches = BranchState(status)))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteBranchesPreview() {
    JetaProgTheme { RemoteBranchesSpecimen() }
}

@Composable
internal fun RemoteGitSyncSpecimen() {
    val head = "a21f95d7".repeat(5)
    val commits =
        listOf(
            HistoryCommit(head, "Morgan Lee", "2026-12-27", "Apply discounts to cart totals"),
            HistoryCommit("473ad3b1".repeat(5), "Taylor Chen", "2026-12-26", "Cover an empty cart"),
        )
    val sync = SyncPreview("origin/main", "341adcc2".repeat(5), "a".repeat(64), 0, 2, true, 0, commits, GitAction.SYNC)
    val status = GitStatus("main", head, emptyList(), sync = sync)
    val state = ExplorerState(git = RemoteGitState(sync = GitSyncState(status)))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteGitSyncPreview() {
    JetaProgTheme { RemoteGitSyncSpecimen() }
}

@Composable
internal fun RemoteGitCommitSpecimen() {
    val author = "Morgan Lee <morgan@example.invalid>"
    val files = listOf(HistoryFile("src/Cart.kt", "M"), HistoryFile("tests/CartTest.kt", "A"))
    val review = CommitReview("a".repeat(64), author, author, files)
    val status = GitStatus("main", "341adcc2".repeat(5), emptyList(), commit = review)
    val state = RemoteGitState(commit = GitCommitState(status), commitDraft = "Apply discounts to cart totals")
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), ExplorerState(git = state)) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteGitCommitPreview() {
    JetaProgTheme { RemoteGitCommitSpecimen() }
}

@Composable
internal fun RemoteStashSpecimen() {
    val entries =
        listOf(
            StashEntry("346ad122".repeat(5), "2026-12-27", "On main: Shipping estimates"),
            StashEntry("21bfc215".repeat(5), "2026-12-26", "On discounts: Apply coupon to cart"),
        )
    val snapshot = StashSnapshot(entries, "b".repeat(64), GitAction.STASH_LIST)
    val status = GitStatus("main", "341adcc2".repeat(5), emptyList(), stash = snapshot)
    val state = RemoteGitState(stash = StashState(status))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), ExplorerState(git = state)) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteStashPreview() {
    JetaProgTheme { RemoteStashSpecimen() }
}

@Composable
internal fun RemoteConflictSpecimen() {
    val current = "val total = subtotal + shipping\n"
    val incoming = "val total = subtotal - discount\n"
    val conflict =
        ConflictSnapshot(
            "src/Cart.kt",
            "val total = subtotal\n",
            current,
            incoming,
            "<<<<<<< HEAD\n$current=======\n$incoming>>>>>>> discounts\n",
            "a".repeat(64),
            rebase = false,
        )
    val state = RemoteGitState(conflict = ConflictState(conflict))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), ExplorerState(git = state)) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteConflictPreview() {
    JetaProgTheme { RemoteConflictSpecimen() }
}

@Composable
internal fun RemoteReplaySpecimen() {
    val head = "ae2198ce".repeat(5)
    val commit = HistoryCommit(head, "Morgan Lee", "2026-12-27", "Update cart totals after discounts")
    val detail =
        HistoryDetail(
            head,
            "150fc322".repeat(5),
            commit.subject,
            listOf(HistoryFile("src/Cart.kt", "M"), HistoryFile("test/Discount.kt", "A")),
            limited = false,
            skipped = 0,
            replay = ReplayPlan("refs/heads/main", head, head, "a".repeat(64)),
        )
    val log =
        HistoryState(HistoryQuery(anchor = head), "main", listOf(commit), false, detail = detail, reviewing = true)
    val state = ExplorerState(git = RemoteGitState(log = log))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteReplayPreview() {
    JetaProgTheme { RemoteReplaySpecimen() }
}

@Composable
internal fun RemoteIntegrationSpecimen() {
    val point = IntegrationTarget("refs/heads/main", "ae2198ce".repeat(5), "refs/heads/discounts", "150fc322".repeat(5))
    val comparison =
        BranchComparison(
            point,
            "1221bc04".repeat(5),
            1,
            1,
            listOf(HistoryCommit(point.oid, "Morgan", "2026-12-27", "Apply coupon to cart")),
            listOf(HistoryCommit(point.head, "Sam", "2026-12-26", "Include shipping estimates")),
            merges = false,
            predictedConflicts = 1,
        )
    val snapshot = IntegrationSnapshot(GitAction.INTEGRATION, "a".repeat(64), comparison)
    val state = RemoteGitState(integration = IntegrationState(snapshot))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), ExplorerState(git = state)) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteIntegrationPreview() {
    JetaProgTheme { RemoteIntegrationSpecimen() }
}

private fun sampleWorktrees(): WorktreeList {
    val path = "/srv/shop"
    val head = "a21f95d7".repeat(5)
    val main = WorktreeEntry(path, head, "refs/heads/main", true, false, false, true, 0, false, "Main worktree")
    val cart = main.copy(path = "/srv/shop-cart", ref = "refs/heads/agent/cart", main = false, blocked = "")
    val order = cart.copy(path = "/srv/shop-order", ref = "refs/heads/agent/order", changes = 2)
    val rows = listOf(main, cart, order)
    return WorktreeList(path, rows, rows.associate { it.branch to head }, "b".repeat(64), GitAction.WORKTREES)
}

@Composable
internal fun WorktreeAgentsSpecimen() {
    val list = sampleWorktrees()
    val shop = SavedWorkspace(SshEndpoint("dev@studio", list.current), "shop", true)
    val cart = SavedWorkspace(shop.target.copy(folder = "/srv/shop-cart"), "cart", true)
    val state =
        DashboardState(
            workspaces = listOf(shop, cart),
            loading = false,
            coordination = CoordinationState(shop, list),
        )
    val agents =
        mapOf(
            "shop" to RemoteChatState(status = ChatStatus.BUSY),
            "cart" to RemoteChatState(status = ChatStatus.OFFLINE, canResume = true),
        )
    val terminals = mapOf("shop" to listOf(AgentTerminal(2, "terminal", "Claude Code")))
    RemoteDashboardPanel(state, "shop", agents, DashboardActions({}, {}, {}) { _, _ -> }, terminals)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun WorktreeAgentsPreview() {
    JetaProgTheme { WorktreeAgentsSpecimen() }
}

@Composable
internal fun RemoteWorktreesSpecimen() {
    val list = sampleWorktrees()
    val path = list.current
    val git = RemoteGitState(worktrees = WorktreeState(list))
    RemoteExplorerPanel(SshEndpoint("dev@studio", path), ExplorerState(git = git)) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteWorktreesPreview() {
    JetaProgTheme { RemoteWorktreesSpecimen() }
}

@Composable
internal fun ParallelTasksSpecimen() {
    val list = sampleWorktrees()
    val shop = SavedWorkspace(SshEndpoint("dev@studio", list.current), "shop", true)
    val cart = SavedWorkspace(shop.target.copy(folder = "/srv/shop-cart"), "cart", true)
    val agents =
        mapOf(
            "shop" to RemoteChatState(status = ChatStatus.READY),
            "cart" to RemoteChatState(status = ChatStatus.OFFLINE, canResume = true),
        )
    val prompts = listOf("Check the checkout flow for regressions.", "Add tests for empty carts.")
    val tasks =
        listOf(shop, cart).mapIndexed { index, copy ->
            val chat = agents.getValue(copy.path)
            chat.assignment(copy, list.entries[index], prompts[index])
        }
    var drafts by remember { mutableStateOf(tasks.associateBy { it.row.path }) }
    val state =
        DashboardState(
            workspaces = listOf(shop, cart),
            loading = false,
            coordination = CoordinationState(shop, list, drafts = drafts),
        )
    val actions =
        DashboardActions({
            if (it is CoordinationIntent.Edit) drafts = drafts + (it.assignment.row.path to it.assignment)
        }, {}, {}) { _, _ -> }
    RemoteDashboardPanel(state, "shop", agents, actions)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun ParallelTasksPreview() {
    JetaProgTheme { ParallelTasksSpecimen() }
}

@Composable
internal fun TaskHistorySpecimen() {
    val list = sampleWorktrees()
    val shop = SavedWorkspace(SshEndpoint("dev@studio", list.current), "shop", true)
    val cart = SavedWorkspace(shop.target.copy(folder = "/srv/shop-cart"), "cart", true)
    val archive =
        remember {
            val queued = 1798333200000L
            val main =
                WorktreeTask(
                    "main",
                    list.active.head,
                    TaskPhase.COMPLETED,
                    queuedAt = queued,
                    startedAt = queued + 1000,
                    finishedAt = queued + 120000,
                )
            val failed =
                WorktreeTask(
                    "agent/cart",
                    list.active.head,
                    TaskPhase.FAILED,
                    "Agent disconnected.",
                    queuedAt = queued + 90000,
                    startedAt = queued + 92000,
                    finishedAt = queued + 134000,
                )
            TaskArchive(
                listOf(
                    TaskRecord(cart.target, cart.resolved, "codex-acp", failed),
                    TaskRecord(shop.target, shop.resolved, "claude-agent-acp", main),
                ),
            )
        }
    var filters by remember { mutableStateOf(TaskFilters()) }
    val state = DashboardState(workspaces = listOf(shop, cart), loading = false, history = filters, archive = archive)
    val actions =
        DashboardActions({
            if (it is JournalIntent.History) filters = it.filters ?: TaskFilters()
        }, {}, {}) { _, _ -> }
    RemoteDashboardPanel(state, "cart", mapOf("cart" to RemoteChatState(status = ChatStatus.READY)), actions)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun TaskHistoryPreview() {
    JetaProgTheme { TaskHistorySpecimen() }
}

@Composable
internal fun TaskComparisonSpecimen() {
    var comparison by remember {
        val list = sampleWorktrees()
        val agents = listOf("codex-acp", "claude-agent-acp", "codex-acp")
        val results =
            list.entries.mapIndexed { index, row ->
                val target = SshEndpoint("dev@studio", row.path)
                val task =
                    WorktreeTask(
                        row.branch,
                        row.head,
                        TaskPhase.COMPLETED,
                        startedAt = 1000,
                        finishedAt = 36000L + index * 7000,
                    )
                val record = TaskRecord(target, row.path, agents[index], task)
                val entries =
                    when (index) {
                        0 -> listOf(GitEntry("src/Cart.kt", "M."), GitEntry("tests/Checkout.kt", ".?"))
                        1 -> listOf(GitEntry("src/Cart.kt", ".M"), GitEntry("src/Order.kt", "M."))
                        else -> listOf(GitEntry("src/Order.kt", ".M"))
                    }
                TaskResult(record, GitStatus(row.branch, row.head, entries), null)
            }
        mutableStateOf(TaskComparison(results.map { it.task.id }, results))
    }
    val actions =
        DashboardActions({
            when (it) {
                is ComparisonIntent.Earlier -> comparison = comparison.earlier(it.id)
                ComparisonIntent.Filter -> comparison = comparison.copy(overlapsOnly = !comparison.overlapsOnly)
                else -> Unit
            }
        }, {}, {}) { _, _ -> }
    val state = DashboardState(loading = false, history = TaskFilters(), comparison = comparison)
    RemoteDashboardPanel(state, null, emptyMap(), actions)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun TaskComparisonPreview() {
    JetaProgTheme { TaskComparisonSpecimen() }
}

private fun sampleCheckouts(): List<MergeCheckout> {
    val rows = sampleWorktrees().entries
    val tips = listOf("1d07eac4", "54b234ac", "1a1b235c")
    return rows.mapIndexed { index, row ->
        val copy = SavedWorkspace(SshEndpoint("dev@studio", row.path), row.path, true)
        MergeCheckout(copy, row.ref, tips[index].repeat(5))
    }
}

@Composable
internal fun GuidedMergeSpecimen() {
    val checkouts = sampleCheckouts()
    val target = checkouts.first()
    val point = target.incoming(checkouts[1])
    val comparison =
        BranchComparison(
            point,
            target.head,
            0,
            1,
            listOf(HistoryCommit(point.oid, "Morgan", "2026-12-27", "Apply coupon to cart")),
            emptyList(),
            merges = false,
        )
    val forecast =
        listOf(MergeForecast(MergeKind.FAST_FORWARD), MergeForecast(MergeKind.CONFLICT, 1, listOf("src/Cart.kt")))
    val snapshot = IntegrationSnapshot(GitAction.INTEGRATION, "a".repeat(64), comparison, forecast = forecast)
    var review by remember { mutableStateOf<GitAction?>(null) }
    val guide = GuidedMerge(checkouts, target, checkouts.drop(1), preview = IntegrationState(snapshot, review))
    val actions =
        DashboardActions({
            when (it) {
                is GuideIntent.Review -> review = it.action
                GuideIntent.Back -> review = null
                else -> Unit
            }
        }, {}, {}) { _, _ -> }
    RemoteDashboardPanel(DashboardState(loading = false, guide = guide), null, emptyMap(), actions)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun GuidedMergePreview() {
    JetaProgTheme { GuidedMergeSpecimen() }
}

private fun sampleVerification(): GuidedMerge {
    val checkouts = sampleCheckouts()
    val target = checkouts.first()
    val selected = checkPresets(target.copy.resolved).take(2)
    val build = CheckAttempt(selected.first().label, CheckResult(0), 2450)
    val failed = CheckAttempt(selected.last().label, CheckResult(1, "CartTest > roundsTotal FAILED"), 420)
    val receipt = MergeReceipt(checkouts[1], target.head, listOf(build, failed))
    val checks = Verification(selected, receipts = listOf(receipt))
    return GuidedMerge(
        checkouts,
        target,
        checkouts.drop(1),
        completed = 1,
        attempted = true,
        verification = checks,
    )
}

@Composable
internal fun VerificationSpecimen() {
    var reporting by remember { mutableStateOf(false) }
    val sample = sampleVerification()
    val guide = sample.copy(verification = sample.verification.copy(reporting = reporting))
    val actions = DashboardActions({ reporting = it == VerificationIntent.Report }, {}, {}) { _, _ -> }
    RemoteDashboardPanel(DashboardState(loading = false, guide = guide), null, emptyMap(), actions)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun VerificationPreview() {
    JetaProgTheme { VerificationSpecimen() }
}

@Composable
internal fun IntegrationHistorySpecimen() {
    val plan = remember { sampleVerification().snapshot() }
    val complete =
        plan.copy(
            id = "complete",
            updated = plan.updated - 3600000,
            completed = 2,
            receipts = emptyList(),
            checks = emptyList(),
        )
    val archive = TaskArchive(integrations = listOf(plan, complete))
    val state = DashboardState(loading = false, integrations = true, archive = archive)
    val actions = DashboardActions({}, {}, {}) { _, _ -> }
    RemoteDashboardPanel(state, null, emptyMap(), actions)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun IntegrationHistoryPreview() {
    JetaProgTheme { IntegrationHistorySpecimen() }
}

@Composable
internal fun IntegrationPullSpecimen(watching: Boolean = false) {
    val sample = sampleVerification()
    val target = checkNotNull(sample.target)
    val passed = CheckAttempt("Gradle wrapper · test", CheckResult(0), 620)
    val receipt = MergeReceipt(sample.sources.last(), target.head, listOf(passed))
    val checks = sample.verification.copy(receipts = listOf(receipt))
    val plan = sample.copy(completed = sample.sources.size, verification = checks).snapshot()
    val checkout = PullCheckout(target.copy.path, "example/shop", plan.publicationBranch, target.head)
    val pull =
        GitHubPull(
            47,
            "Validate order totals before checkout",
            "https://github.com/example/shop/pull/47",
            "OPEN",
            checkout.branch,
            checkout.sha,
            "main",
            false,
            reviewDecision = "REVIEW_REQUIRED",
            latestReviews = listOf(GitHubReview(PullAuthor("morgan"), "APPROVED")),
            statusCheckRollup =
                listOf(
                    PullCheck("Build", conclusion = "SUCCESS"),
                    PullCheck("Unit tests", conclusion = "SUCCESS"),
                    PullCheck("Desktop tests", status = "IN_PROGRESS"),
                ),
        )
    val report = PullReport(checkout, "main", pull)
    val linked = plan.copy(pull = IntegrationLink(checkout.repository, pull.number))
    val view = IntegrationPull(linked, report, published = true)
    val watches = if (watching) mapOf(plan.id to PullWatch(report)) else emptyMap()
    val state = DashboardState(loading = false, integrations = true, pull = view, watches = watches)
    val actions = DashboardActions({}, {}, {}) { _, _ -> }
    RemoteDashboardPanel(state, null, emptyMap(), actions)
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun IntegrationPullPreview() {
    JetaProgTheme { IntegrationPullSpecimen() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun IntegrationMonitorPreview() {
    JetaProgTheme { IntegrationPullSpecimen(watching = true) }
}
