package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.editor.DiskDiff
import su.kidoz.jetaprog.app.ui.editor.compareDiskText
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val MONITOR_INTERVAL_MS = 15_000L

@Composable
internal fun MonitorBar(
    state: ExplorerState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val watch = state.monitor
    val currentDispatch by rememberUpdatedState(dispatch)
    if (watch.enabled && !watch.failed) {
        LaunchedEffect(state.resolved, state.folder, state.offset, state.preview?.path) {
            while (true) {
                delay(MONITOR_INTERVAL_MS)
                currentDispatch(MonitorIntent.Tick)
            }
        }
    }
    val colors = LocalIntelliJColors.current
    val format = remember { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()) }
    val changed = state.fileChanged
    val unavailable = changed && watch.status?.version == null
    val message =
        when {
            watch.failed -> "Check failed. Monitoring paused."
            unavailable -> "File removed or unavailable."
            changed -> "File changed on host."
            watch.folderChanged -> "Folder changed. Refresh to see changes."
            watch.checking -> "Checking for changes…"
            !watch.enabled -> "Automatic checks off"
            watch.checkedAt != null -> "Checked at ${format.format(Instant.ofEpochMilli(watch.checkedAt))}"
            else -> "Checks every 15 seconds"
        }
    val warning = watch.failed || changed || watch.folderChanged
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
        IntelliJCheckbox(watch.enabled, { dispatch(MonitorIntent.Enable(it)) }, label = "Monitor")
        Text(message, Modifier.weight(1f), color = if (warning) colors.warning else colors.textSecondary)
        if (changed && !unavailable && !watch.failed) {
            IntelliJButton("Compare", { dispatch(MonitorIntent.Compare) })
        } else {
            IntelliJButton(
                if (watch.failed) "Retry check" else "Check now",
                { dispatch(MonitorIntent.Check) },
                enabled = !watch.checking,
            )
        }
    }
}

@Composable
internal fun ColumnScope.MonitorComparison(
    state: ExplorerState,
    latest: RemoteText,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val preview = checkNotNull(state.preview)
    val draft = state.edit?.text?.takeIf { it != preview.text }
    val shown = draft ?: preview.text
    Text(
        preview.path,
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    val diff by produceState<DiskDiff?>(null, latest, shown) {
        value = withContext(Dispatchers.Default) { compareDiskText(latest.text, shown) { ensureActive() } }
    }
    val result = diff
    if (result == null) {
        Text("Comparing changes…", color = colors.textSecondary)
        return
    }
    ReviewLines(result, "Remote · current", if (draft != null) "Your edits" else "Opened version")
    HorizontalDivider(color = colors.border)
    if (draft != null) {
        Text("Keep your edits and use this version as the base for the next save review.", color = colors.textSecondary)
    }
    val label =
        when {
            draft != null -> "Use latest as base"
            state.edit != null -> "Reload editor"
            else -> "Reload preview"
        }
    IntelliJButton(label, { dispatch(MonitorIntent.Load) })
}
