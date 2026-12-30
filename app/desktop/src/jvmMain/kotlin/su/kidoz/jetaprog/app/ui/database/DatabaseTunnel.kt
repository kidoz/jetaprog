package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.remote.PortForwards
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal val LocalDatabaseForwards = staticCompositionLocalOf<PortForwards?> { null }

/** Project-owned listeners share the existing SSH trust, host verification and shutdown lifecycle. */
@Composable
internal fun DatabaseTunnel(
    port: Int,
    use: (Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val service = LocalDatabaseForwards.current ?: return
    val active by service.state.collectAsState()
    var host by remember { mutableStateOf("") }
    var local by remember { mutableStateOf("") }
    var remote by remember { mutableStateOf(port.toString()) }
    val endpoint = SshEndpoint(host.trim(), "/database")
    val localPort = local.toIntOrNull()
    val remotePort = remote.toIntOrNull()
    Text("SSH port forwarding", color = colors.textPrimary)
    Text(
        "Uses OpenSSH keys and known hosts. The listener stays open until stopped or the project closes.",
        color = colors.textSecondary,
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        IntelliJTextField(
            host,
            { host = it },
            Modifier.weight(2f),
            label = "SSH host",
            placeholder = "user@host or alias",
        )
        IntelliJTextField(local, { local = it }, Modifier.weight(1f), label = "Local port")
        IntelliJTextField(remote, { remote = it }, Modifier.weight(1f), label = "Remote port")
        IntelliJButton(
            "Start",
            { service.start(endpoint, checkNotNull(localPort), checkNotNull(remotePort)) },
            enabled =
                endpoint.problem == null && localPort in 1024..65535 && remotePort in 1..65535 && localPort !in active,
        )
    }
    if (host.isNotBlank()) endpoint.problem?.let { Text(it, color = colors.error) }
    Text(
        "SSH connects to remote loopback on first use. Check the listener before each session. " +
            "Only the local database endpoint is saved.",
        color = colors.textSecondary,
    )
    for (forward in active.values) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val status =
                when {
                    forward.error != null -> forward.error
                    forward.listening -> "Listening"
                    else -> "Starting…"
                }
            Text(
                "127.0.0.1:${forward.local} → ${forward.host}:${forward.remote} · $status",
                color = if (forward.error == null) colors.textPrimary else colors.error,
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Use port", { use(forward.local) }, enabled = forward.listening)
            IntelliJButton(if (forward.listening) "Stop" else "Remove", { service.stop(forward.local) })
        }
    }
}
