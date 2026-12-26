package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentAttentionTracker
import su.kidoz.jetaprog.app.viewmodel.AgentDesktopEvent
import su.kidoz.jetaprog.app.viewmodel.AgentSessionHost
import su.kidoz.jetaprog.platform.attention.SystemAttention

private const val ALERT_LIFETIME_MS = 9000L
private const val MAX_ALERTS = 3

/** A non-focusable desktop window can offer a per-session action even without a system tray. */
@Composable
internal fun AgentDesktopAlerts(
    host: AgentSessionHost,
    tracker: AgentAttentionTracker,
    system: SystemAttention,
    onOpen: () -> Unit,
) {
    var alerts by remember(host) { mutableStateOf(emptyList<AgentDesktopEvent>()) }
    LaunchedEffect(host, tracker, system) {
        tracker.desktopEvents.collect { event ->
            if (host.main.state.value.desktopAlerts && !system.isAppActive() && event.current()) {
                alerts = (alerts.filterNot { it.session.path == event.session.path } + event).takeLast(MAX_ALERTS)
            }
        }
    }
    if (alerts.isEmpty()) return
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (focused && system.isAppActive()) alerts = emptyList() }
    LaunchedEffect(host) {
        host.main.state
            .map { it.desktopAlerts }
            .distinctUntilChanged()
            .collect { if (!it) alerts = emptyList() }
    }
    LaunchedEffect(host) {
        host.worktrees.collect { trees ->
            alerts =
                alerts.filter { alert ->
                    host.main.state === alert.session.state || trees.any { it.session.state === alert.session.state }
                }
        }
    }
    alerts.forEach { event ->
        key(event) {
            LaunchedEffect(event) {
                delay(ALERT_LIFETIME_MS)
                alerts = alerts - event
            }
            LaunchedEffect(event, system) {
                event.session.state.collect {
                    if (!event.current()) alerts = alerts - event
                }
            }
        }
    }
    AlertWindow(alerts, { alerts = it }) { alert ->
        if (alert.open(host)) onOpen()
    }
}

@Composable
internal fun AlertWindow(
    alerts: List<AgentDesktopEvent>,
    update: (List<AgentDesktopEvent>) -> Unit,
    open: (AgentDesktopEvent) -> Unit,
) {
    key(alerts.size) {
        val state =
            rememberWindowState(
                position = WindowPosition.Aligned(Alignment.BottomEnd),
                size = DpSize.Unspecified,
            )
        Window(
            onCloseRequest = { update(emptyList()) },
            title = "JetaProg",
            state = state,
            undecorated = true,
            alwaysOnTop = true,
            focusable = false,
            resizable = false,
        ) {
            Column(Modifier.width(Dimensions.notificationWidth.dp)) {
                alerts.forEach { alert ->
                    key(alert) {
                        DesktopAlertCard(
                            alert.message,
                            onOpen = {
                                update(alerts - alert)
                                open(alert)
                            },
                            onDismiss = { update(alerts - alert) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DesktopAlertCard(
    message: String,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(Spacing.xxs.dp, colors.border)
            .padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text("JetaProg", color = colors.textSecondary)
        Text(message, color = colors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton("Open session", onClick = onOpen)
            IntelliJButton("Dismiss", onClick = onDismiss)
        }
    }
}
