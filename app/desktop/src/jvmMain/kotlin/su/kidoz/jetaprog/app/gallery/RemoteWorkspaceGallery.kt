package su.kidoz.jetaprog.app.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import su.kidoz.jetaprog.app.remote.ChatLine
import su.kidoz.jetaprog.app.remote.ChatStatus
import su.kidoz.jetaprog.app.remote.RemoteChange
import su.kidoz.jetaprog.app.remote.RemoteChatPanel
import su.kidoz.jetaprog.app.remote.RemoteChatState
import su.kidoz.jetaprog.app.remote.RemotePanel
import su.kidoz.jetaprog.app.remote.RemotePlan
import su.kidoz.jetaprog.app.remote.RemoteRunDialog
import su.kidoz.jetaprog.app.remote.RemoteSnapshot
import su.kidoz.jetaprog.app.remote.RemoteState
import su.kidoz.jetaprog.app.remote.RemoteText
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.remote.SyncDirection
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
