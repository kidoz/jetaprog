package su.kidoz.jetaprog.app.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import su.kidoz.jetaprog.app.remote.RemoteChange
import su.kidoz.jetaprog.app.remote.RemotePanel
import su.kidoz.jetaprog.app.remote.RemotePlan
import su.kidoz.jetaprog.app.remote.RemoteSnapshot
import su.kidoz.jetaprog.app.remote.RemoteState
import su.kidoz.jetaprog.app.remote.RemoteText
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.remote.SyncDirection
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.io.File

@Composable
internal fun RemoteWorkspaceSpecimen() {
    var visible by remember { mutableStateOf(true) }
    val host = SshEndpoint("dev@studio", "/srv/shop")
    val snapshot = RemoteSnapshot(host.folder, listOf(RemoteText("README.md", ""), RemoteText("src/Main.kt", "")))
    val changes =
        listOf(
            RemoteChange("README.md", null, "new", SyncDirection.PULL),
            RemoteChange("src/Main.kt", "here", "there", SyncDirection.CONFLICT),
            RemoteChange("tests/ShopTest.kt", "new", null, SyncDirection.PUSH),
        )
    if (visible) {
        val plan = RemotePlan(host, File("SSH-shop"), snapshot, changes)
        RemotePanel(RemoteState(host, listOf(host), plan), {}, { visible = false }, {})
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
