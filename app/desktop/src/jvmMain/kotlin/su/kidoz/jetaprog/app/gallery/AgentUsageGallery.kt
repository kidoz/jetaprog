package su.kidoz.jetaprog.app.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import su.kidoz.jetaprog.app.ui.agent.UsagePanel
import su.kidoz.jetaprog.app.ui.agent.UsageRow
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme

@Composable
internal fun AgentUsageSpecimen() {
    var visible by remember { mutableStateOf(true) }
    var history by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("main") }
    val sessions =
        remember {
            val time = System.currentTimeMillis()
            listOf(
                UsageRow(
                    "/shop",
                    "main",
                    "Validate shipping addresses",
                    "Claude",
                    AgentUsageReport(time, "Claude", "Sonnet", 164000, 200000, 1.48, "USD"),
                    "main",
                    true,
                ),
                UsageRow(
                    "/tax",
                    "tax",
                    "Check tax rounding",
                    "Codex",
                    AgentUsageReport(time, "Codex", "Codex", 56000, 256000),
                    "fix/rounding",
                    true,
                ),
                UsageRow(
                    "/shop",
                    "cart",
                    "Restore cart quantities",
                    "Claude",
                    AgentUsageReport(time, "Claude", "Sonnet", 40000, 200000, 0.32, "USD"),
                    "/shop",
                    false,
                ),
            )
        }
    if (visible) {
        UsagePanel(
            sessions.filter { history || it.open }.map { it.copy(active = it.id == current) },
            history,
            false,
            { history = it },
            { visible = false },
        ) { current = it.id.orEmpty() }
    } else {
        IntelliJButton("Agent Usage and Cost", { visible = true })
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentUsagePreview() {
    JetaProgTheme { AgentUsageSpecimen() }
}
