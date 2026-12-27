package su.kidoz.jetaprog.app.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import su.kidoz.jetaprog.app.remote.ChatLine
import su.kidoz.jetaprog.app.remote.ChatStatus
import su.kidoz.jetaprog.app.remote.ConnectionCheck
import su.kidoz.jetaprog.app.remote.DashboardActions
import su.kidoz.jetaprog.app.remote.DashboardIntent
import su.kidoz.jetaprog.app.remote.DashboardState
import su.kidoz.jetaprog.app.remote.EnvironmentActions
import su.kidoz.jetaprog.app.remote.EnvironmentPanel
import su.kidoz.jetaprog.app.remote.EnvironmentState
import su.kidoz.jetaprog.app.remote.ExplorerState
import su.kidoz.jetaprog.app.remote.FileOperation
import su.kidoz.jetaprog.app.remote.FileReview
import su.kidoz.jetaprog.app.remote.FolderChange
import su.kidoz.jetaprog.app.remote.FolderEntry
import su.kidoz.jetaprog.app.remote.FolderPage
import su.kidoz.jetaprog.app.remote.HostResources
import su.kidoz.jetaprog.app.remote.ManagementState
import su.kidoz.jetaprog.app.remote.MergeDraft
import su.kidoz.jetaprog.app.remote.PendingSync
import su.kidoz.jetaprog.app.remote.PendingSyncPanel
import su.kidoz.jetaprog.app.remote.PortForward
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
import su.kidoz.jetaprog.app.remote.RemoteMergePanel
import su.kidoz.jetaprog.app.remote.RemotePanel
import su.kidoz.jetaprog.app.remote.RemotePlan
import su.kidoz.jetaprog.app.remote.RemoteQueuePanel
import su.kidoz.jetaprog.app.remote.RemoteRunDialog
import su.kidoz.jetaprog.app.remote.RemoteService
import su.kidoz.jetaprog.app.remote.RemoteSnapshot
import su.kidoz.jetaprog.app.remote.RemoteState
import su.kidoz.jetaprog.app.remote.RemoteText
import su.kidoz.jetaprog.app.remote.SavedWorkspace
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.remote.SyncDirection
import su.kidoz.jetaprog.app.remote.SyncSummary
import su.kidoz.jetaprog.app.remote.TransferStatus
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
internal fun RemoteEditSpecimen() {
    val file = RemoteText("src/Cart.kt", "fun total() = 25\n")
    val state = ExplorerState(preview = file, edit = RemoteEdit("fun total() = 27\n"))
    RemoteExplorerPanel(SshEndpoint("dev@studio", "/srv/shop"), state) {}
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RemoteEditPreview() {
    JetaProgTheme { RemoteEditSpecimen() }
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
