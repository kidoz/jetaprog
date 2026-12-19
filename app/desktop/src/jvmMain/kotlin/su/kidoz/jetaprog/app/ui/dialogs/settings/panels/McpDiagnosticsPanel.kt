package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.mcp.server.McpRequest
import su.kidoz.jetaprog.mcp.server.protocol.McpErrorCodes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val PAGE_SIZE = 6
private val clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

@Composable
internal fun McpDiagnosticsPanel(
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
) {
    val history = state.mcpHistory
    if (history == null && state.mcpEdits == null) return
    var showEdits by remember(state.mcpEdits) { mutableStateOf(false) }
    var expanded by remember(history) { mutableStateOf(false) }
    var restarting by remember(history) { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        if (history != null) {
            IntelliJButton(
                text = if (state.testingMcp) "Testing…" else "Test connection",
                enabled = !state.testingMcp,
                onClick = { onIntent(SettingsIntent.TestMcp) },
            )
            IntelliJButton(
                text = if (expanded) "Hide request history" else "Request history",
                onClick = {
                    expanded = !expanded
                    showEdits = false
                },
            )
        }
        if (state.mcpEdits != null) {
            IntelliJButton(
                text = if (showEdits) "Hide edit history" else "Edit history",
                onClick = {
                    showEdits = !showEdits
                    expanded = false
                },
            )
        }
        if (history != null) {
            IntelliJButton(text = "Restart server…", enabled = !state.testingMcp, onClick = { restarting = true })
        }
    }
    if (restarting) {
        McpNote(
            "Restart cancels pending requests, clears request history and changes the address. Running builds continue.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton(text = "Keep running", onClick = { restarting = false })
            IntelliJButton(text = "Restart server", onClick = {
                restarting = false
                onIntent(SettingsIntent.RestartMcp)
            })
        }
    }
    state.mcpCheck?.let { McpNote(it) }
    if (showEdits) McpEditHistoryPanel(state, onIntent)
    if (expanded && history != null) {
        val records by history.collectAsState()
        RequestHistory(records) { onIntent(SettingsIntent.ClearMcpHistory) }
    }
}

@Composable
private fun RequestHistory(
    records: List<McpRequest>,
    clear: () -> Unit,
) {
    var failuresOnly by remember { mutableStateOf(false) }
    var limit by remember(failuresOnly) { mutableIntStateOf(PAGE_SIZE) }
    val failures = records.count { it.failed }
    val shown = if (failuresOnly) records.filter { it.failed } else records
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = Spacing.sm.dp)
                .background(colors.surfaceContainer, RoundedCornerShape(Dimensions.cornerRadius.dp))
                .padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text(
                if (records.size ==
                    1
                ) {
                    "1 request · $failures failed"
                } else {
                    "${records.size} requests · $failures failed"
                },
                color = colors.textPrimary,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            IntelliJCheckbox(checked = failuresOnly, onCheckedChange = { failuresOnly = it }, label = "Failures only")
            IntelliJButton(text = "Clear history", enabled = records.isNotEmpty(), onClick = clear)
        }
        if (shown.isEmpty()) {
            McpNote(if (failuresOnly) "No failed requests." else "Test the connection or send a request from a client.")
        } else {
            RequestLine("Time", "Operation", "HTTP", "Duration", "Response")
            shown.take(limit).forEach { entry ->
                RequestLine(
                    clock.format(Instant.ofEpochMilli(entry.completedAt)),
                    entry.operation,
                    entry.status.toString(),
                    if (entry.durationMillis == 0L) "<1 ms" else "${entry.durationMillis} ms",
                    "${entry.responseBytes} B",
                    entry.failed,
                )
                if (entry.failed) Text(entry.hint(), color = colors.error, fontSize = 12.sp)
            }
            if (shown.size > limit) IntelliJButton(text = "Show more", onClick = { limit += PAGE_SIZE })
        }
        Text(
            "Last 50 requests · In memory only · Request and response content omitted",
            color = colors.textSecondary,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun RequestLine(
    time: String,
    operation: String,
    status: String,
    duration: String,
    bytes: String,
    failed: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp)) {
        Text(time, Modifier.weight(1f), color = colors.textSecondary, fontSize = 12.sp)
        Text(
            operation,
            Modifier.weight(2.5f),
            color = colors.textPrimary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            status,
            Modifier.weight(0.7f),
            color = if (failed) colors.error else colors.textSecondary,
            fontSize = 12.sp,
        )
        Text(duration, Modifier.weight(1f), color = colors.textSecondary, fontSize = 12.sp)
        Text(bytes, Modifier.weight(1f), color = colors.textSecondary, fontSize = 12.sp)
    }
}

private fun McpRequest.hint(): String =
    when {
        toolError -> "Tool failed. Check the arguments, project state and approval decision."
        errorCode != null -> "RPC $errorCode · " + errorHint(errorCode)
        status == 401 -> "Authentication failed. Reload the current project's private mcp.json."
        status == 403 -> "Browser origins are blocked. Use a local MCP client."
        status == 405 -> "Use POST. This endpoint does not provide an event stream."
        status == 408 -> "Request body timed out. Check the client connection."
        status == 413 -> "Request too large. Send a smaller payload."
        status == 503 -> "Server busy. Wait for active calls to finish."
        status == 504 -> "Request timed out. Check for changes before retrying."
        status == 429 -> "Rate limit reached. Try again in a minute."
        status == 400 -> "Send one valid JSON object per request."
        else -> "Server error. Test the connection and retry."
    }

private fun errorHint(code: Int?): String =
    when (code) {
        McpErrorCodes.INVALID_PARAMS -> "Check enabled tools, arguments and request metadata."
        McpErrorCodes.INVALID_REQUEST -> "Check the JSON-RPC envelope and request ID."
        McpErrorCodes.METHOD_NOT_FOUND -> "Check the method and advertised capabilities."
        McpErrorCodes.RESOURCE_NOT_FOUND -> "Refresh the list of available resources or prompts."
        -32020 -> "Match MCP headers to the request metadata, method and name."
        -32022 -> "Use a supported MCP protocol version."
        else -> "Refresh client discovery and retry."
    }
