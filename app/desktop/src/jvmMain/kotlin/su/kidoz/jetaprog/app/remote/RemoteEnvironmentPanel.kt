package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.JumpTarget
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class EnvironmentActions(
    val dispatch: (EnvironmentIntent) -> Unit,
    val back: () -> Unit,
    val dismiss: () -> Unit,
    val run: () -> Unit,
    val view: (RemoteService) -> Unit,
    val close: (RemoteService) -> Unit,
)

@Composable
internal fun RemoteEnvironment(
    owner: ProjectWindow,
    session: ProjectSession,
    target: SshEndpoint,
    back: () -> Unit,
    dismiss: () -> Unit,
    compare: (SshEndpoint) -> Unit,
) {
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (running) {
        val configurations by session.configurationViewModel.state.collectAsState()
        RemoteRunDialog(
            target,
            configurations,
            { session.executionOrchestrator.remoteCommand(it, session.projectPath, target) },
            onRun = { command ->
                running = false
                scope.launch {
                    if (session.workspaceTrust.allow(reconsider = true) && owner.app.session.value === session) {
                        val profile = target.terminal(command)
                        session.terminalViewModel
                            .dispatch(
                                TerminalIntent.CreateTerminal(
                                    name = profile.name,
                                    profile = profile,
                                    sshAgent = command.agent?.label,
                                ),
                            )
                    }
                }
            },
            onCompare = { compare(target) },
            onDismiss = { running = false },
        )
        return
    }

    val panelScope = rememberCoroutineScope()
    val ports = session.portForwards
    val model = remember(target) { EnvironmentModel(target, panelScope, ports, owner.app.remoteCopies::resources) }
    val state by model.state.collectAsState()
    val forwards by ports.state.collectAsState()
    val activeTerminal by session.activeTerminal.collectAsState()
    val services =
        remember(activeTerminal) {
            activeTerminal?.state?.map { it.services() }?.distinctUntilChanged()
        }?.collectAsState(emptyList())?.value.orEmpty()
    val actions =
        EnvironmentActions(
            model::dispatch,
            back,
            dismiss,
            run = { running = true },
            view = {
                dismiss()
                owner.focus()
                owner.jumps.trySend(JumpTarget(session.projectPath, JumpKind.TERMINAL, it.navigationId))
            },
            close = { service ->
                val terminal = session.currentTerminal
                if (terminal != null &&
                    terminal.state.value.tabs
                        .any { it.remote && it.navigationId == service.navigationId && it.id == service.tab }
                ) {
                    terminal.dispatch(TerminalIntent.CloseTerminal(service.tab))
                }
            },
        )
    EnvironmentPanel(target, state, forwards.values.toList(), services, actions)
}

@Composable
internal fun EnvironmentPanel(
    target: SshEndpoint,
    state: EnvironmentState,
    forwards: List<PortForward>,
    services: List<RemoteService>,
    actions: EnvironmentActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    DialogOverlay(true, actions.dismiss) {
        DialogContainer(
            Modifier.width(Dimensions.dialogFilePickerWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                Text(
                    "Remote environment",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
                IntelliJButton("Dashboard", actions.back)
                IntelliJButton("Close", actions.dismiss)
            }
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
                Text(target.label, color = colors.textSecondary)
                HorizontalDivider(color = colors.border)
                ResourcePanel(state, actions.dispatch)
                HorizontalDivider(color = colors.border)
                ForwardPanel(state, forwards, actions.dispatch)
                HorizontalDivider(color = colors.border)
                ServicePanel(services, actions)
            }
        }
    }
}

private fun Long.gib(): String = "%.1f GiB".format(this / 1073741824.0)

@Composable
private fun ResourcePanel(
    state: EnvironmentState,
    dispatch: (EnvironmentIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        Text(
            "Host resources",
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        IntelliJButton(
            if (state.refreshing) "Refreshing…" else "Refresh",
            { dispatch(EnvironmentIntent.Refresh) },
            enabled = !state.refreshing && !state.monitoring,
        )
        IntelliJButton(
            if (state.monitoring) "Stop monitoring" else "Monitor every 15 s",
            { dispatch(EnvironmentIntent.ToggleMonitor) },
            enabled = !state.refreshing || state.monitoring,
        )
    }
    val sample = state.resources
    if (sample == null) {
        Text("Refresh once or monitor while this panel is open.", color = colors.textSecondary)
    } else {
        val time =
            state.updated?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            }
        Text("Last sample · $time", color = colors.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp), verticalArrangement = space) {
            val load = sample.load?.let { "%.2f".format(it) } ?: "—"
            Text("Load (1 min)  $load · ${sample.cores ?: "—"} CPUs", color = colors.textPrimary)
            val memory =
                if (sample.memoryAvailable != null && sample.memoryTotal != null) {
                    val kind = if (sample.freeOnly) "free" else "available"
                    "${sample.memoryAvailable.gib()} $kind of ${sample.memoryTotal.gib()}"
                } else {
                    "Unavailable"
                }
            Text("RAM  $memory", color = colors.textPrimary)
            Text("Disk  ${sample.diskFree.gib()} free of ${sample.diskTotal.gib()}", color = colors.textPrimary)
        }
    }
    state.error?.let { Text(it, color = colors.error) }
}

@Composable
private fun ForwardPanel(
    state: EnvironmentState,
    forwards: List<PortForward>,
    dispatch: (EnvironmentIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Text("Port forwarding", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
    Text(
        "Loopback only. SSH connects when a client uses the port. Forwards stop when the project closes.",
        color = colors.textSecondary,
    )
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = space) {
        IntelliJTextField(
            state.local,
            { dispatch(EnvironmentIntent.Local(it)) },
            Modifier.weight(1f),
            label = "Local port",
            placeholder = "1024–65535",
        )
        IntelliJTextField(
            state.remote,
            { dispatch(EnvironmentIntent.Remote(it)) },
            Modifier.weight(1f),
            label = "Remote port",
            placeholder = "1–65535",
        )
        IntelliJButton(
            "Forward port",
            { dispatch(EnvironmentIntent.Forward) },
            style = ButtonStyle.PRIMARY,
            enabled = state.validPorts && forwards.none { it.local == state.local.toIntOrNull() },
        )
    }
    for (forward in forwards) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SelectionContainer {
                    Text("127.0.0.1:${forward.local} → 127.0.0.1:${forward.remote}", color = colors.textPrimary)
                }
                if (forward.listening) {
                    Text("Listening · ${forward.clients} active", color = colors.success)
                } else if (forward.error == null) {
                    Text("Starting…", color = colors.textSecondary)
                }
                forward.error?.let { Text(it, color = colors.error) }
            }
            IntelliJButton(
                if (!forward.listening && forward.error != null) "Dismiss" else "Stop forwarding",
                { dispatch(EnvironmentIntent.StopForward(forward.local)) },
            )
        }
    }
}

@Composable
private fun ServicePanel(
    services: List<RemoteService>,
    actions: EnvironmentActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Services and terminals",
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        IntelliJButton("Run over SSH…", actions.run)
    }
    if (services.isEmpty()) {
        Text("Run a configuration to start a foreground service on the host.", color = colors.textSecondary)
    }
    for (service in services) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
            Column(Modifier.weight(1f)) {
                Text(service.label, color = colors.textPrimary)
                val status =
                    when {
                        service.running -> "Running"
                        service.exitCode != null -> "Exited · ${service.exitCode}"
                        else -> "Stopped"
                    }
                Text(status, color = if (service.running) colors.success else colors.textSecondary)
            }
            IntelliJButton("View output", { actions.view(service) })
            IntelliJButton(if (service.running) "Stop and close" else "Close tab", { actions.close(service) })
        }
    }
}
