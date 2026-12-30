package su.kidoz.jetaprog.app.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.agent.ActivityDialog
import su.kidoz.jetaprog.app.ui.agent.AgentCheckoutSummary
import su.kidoz.jetaprog.app.ui.agent.AgentConfigMenu
import su.kidoz.jetaprog.app.ui.agent.AgentConfigOption
import su.kidoz.jetaprog.app.ui.agent.AgentConfigValue
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentSessionTabs
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherActions
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherState
import su.kidoz.jetaprog.app.ui.agent.DesktopAlertCard
import su.kidoz.jetaprog.app.ui.agent.SessionActivity
import su.kidoz.jetaprog.app.ui.components.ActivityBadge
import su.kidoz.jetaprog.app.ui.components.ActivityBar
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.components.BuildStatus
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJStatusBar
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.JetaProgLogo
import su.kidoz.jetaprog.app.ui.panels.RunOutputPanel
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.configuration.RunOutputLine
import su.kidoz.jetaprog.configuration.RunOutputType

/**
 * IDE-native `@Preview` catalog. Open this file in the IDE and use the preview
 * gutter to render components without launching the app — a lightweight
 * complement to the runnable [ComponentGallery].
 * Entry point used by the IDE preview renderer.
 */
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun GalleryPreview() {
    JetaProgTheme { ComponentGallery() }
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun BrandDarkPreview() {
    BrandPreview(darkTheme = true)
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun BrandLightPreview() {
    BrandPreview(darkTheme = false)
}

@Composable
private fun BrandPreview(darkTheme: Boolean) {
    JetaProgTheme(darkTheme = darkTheme) {
        Column(Modifier.background(LocalIntelliJColors.current.background).padding(Spacing.lg.dp)) {
            JetaProgLogo()
        }
    }
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun ButtonsPreview() {
    JetaProgTheme {
        Column(
            modifier = Modifier.background(LocalIntelliJColors.current.background).padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJButton(text = "Primary", onClick = {}, style = ButtonStyle.PRIMARY, icon = Icons.Default.Add)
            IntelliJButton(text = "Secondary", onClick = {}, style = ButtonStyle.SECONDARY)
            IntelliJButton(text = "Danger", onClick = {}, style = ButtonStyle.DANGER)
            IntelliJButton(text = "Disabled", onClick = {}, enabled = false)
        }
    }
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun TextFieldsPreview() {
    var query by remember { mutableStateOf("") }
    JetaProgTheme {
        Column(
            modifier = Modifier.background(LocalIntelliJColors.current.background).padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search files",
                trailingContent = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search files",
                        tint = LocalIntelliJColors.current.textSecondary,
                        modifier = Modifier.size(Dimensions.iconMd.dp),
                    )
                },
            )
        }
    }
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun StatusBarPreview() {
    JetaProgTheme {
        IntelliJStatusBar(
            gitBranch = "main",
            isDirty = true,
            warningCount = 2,
            errorCount = 1,
            lineInfo = "12:4",
            indentInfo = "4 spaces",
            languageInfo = "Kotlin",
            buildStatus = BuildStatus(success = true),
        )
    }
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun RunOutputPreview() {
    JetaProgTheme {
        RunOutputPanel(
            configurationName = "web-app Dev",
            output =
                listOf(
                    RunOutputLine("Starting: web-app Dev", RunOutputType.INFO),
                    RunOutputLine("VITE ready in 241 ms", RunOutputType.STDOUT),
                    RunOutputLine("Local: http://localhost:5173/", RunOutputType.SUCCESS),
                ),
            isRunning = true,
            exitCode = null,
            onStop = {},
            onClear = {},
            modifier =
                Modifier.size(
                    Dimensions.popupSearchWidth.dp,
                    Dimensions.toolWindowDefaultBottomHeight.dp,
                ),
        )
    }
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentChecksPreview() {
    JetaProgTheme {
        androidx.compose.foundation.layout.Column {
            su.kidoz.jetaprog.app.ui.agent
                .AgentWorkspaceContext("/projects/jetaprog-worktree")
            su.kidoz.jetaprog.app.ui.agent
                .AgentChecksSection(emptyList(), "/projects/jetaprog-worktree")
        }
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentAttentionPreview() {
    JetaProgTheme {
        su.kidoz.jetaprog.app.ui.agent.AgentAttentionSection(
            su.kidoz.jetaprog.app.ui.agent.AgentAttention(
                su.kidoz.jetaprog.app.ui.agent.AgentExecution.RUNNING,
                approval = null,
                pendingFiles = 2,
                failure = null,
            ),
            dispatch = {},
        )
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentQueuePreview() {
    JetaProgTheme {
        su.kidoz.jetaprog.app.ui.agent.AgentQueueSection(
            listOf(
                su.kidoz.jetaprog.app.ui.agent
                    .QueuedFollowUp("Add regression tests", emptyList(), id = "preview"),
            ),
            paused = true,
            dispatch = {},
        )
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentParallelPreview() {
    JetaProgTheme { ParallelAgentsSpecimen() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentRecordedReviewPreview() {
    JetaProgTheme { ReviewWorkspaceSpecimen() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentWorkspaceReviewPreview() {
    JetaProgTheme {
        su.kidoz.jetaprog.app.ui.agent.AgentReviewPanel(
            state =
                su.kidoz.jetaprog.app.ui.agent.AgentUiState(
                    reviewScope = su.kidoz.jetaprog.app.ui.agent.ReviewScope.WORKSPACE,
                ),
            dispatch = {},
            files = emptyList(),
            checks = emptyList(),
        )
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentContextPreview() {
    JetaProgTheme {
        su.kidoz.jetaprog.app.ui.agent.AgentContextInspectorContent(
            su.kidoz.jetaprog.app.ui.agent
                .AgentUiState(workspacePath = "/projects/jetaprog"),
            dispatch = {},
        )
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentResumeConversationPreview() {
    JetaProgTheme {
        su.kidoz.jetaprog.app.ui.agent.AgentRestorationNotice(
            su.kidoz.jetaprog.app.ui.agent.SessionRestoration.Pending,
        )
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentActivityPreview() {
    val task =
        AgentCheckoutSummary(
            checkout = AgentCheckout.MAIN,
            label = "Main",
            path = "/projects/jetaprog",
            title = "Review workspace changes",
            pendingFiles = 2,
            status = AgentSessionStatus.REVIEW_READY,
            statusLabel = "Ready for review",
        )
    JetaProgTheme {
        ActivityDialog(listOf(SessionActivity(task, finished = true)), false, {}, {}) { _, _ -> }
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentDesktopAlertPreview() {
    JetaProgTheme {
        Box(Modifier.width(Dimensions.notificationWidth.dp)) {
            DesktopAlertCard("Changes ready for review", {}, {})
        }
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentTaskSidebarPreview() {
    JetaProgTheme { SessionTabsSpecimen(sidebar = true) }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentSessionTabsPreview() {
    val sessions =
        listOf(
            AgentCheckoutSummary(
                checkout = AgentCheckout.MAIN,
                label = "Main",
                branch = "main",
                path = "/projects/jetaprog",
                active = true,
            ),
            AgentCheckoutSummary(
                checkout = AgentCheckout.WORKTREE,
                label = "Worktree",
                branch = "jetaprog/a1b2c3d4",
                path = "/projects/jetaprog-a1b2c3d4",
                status = AgentSessionStatus.RUNNING,
                statusLabel = "Running",
                isRunning = true,
            ),
            AgentCheckoutSummary(
                checkout = AgentCheckout.WORKTREE,
                label = "Worktree",
                branch = "jetaprog/b2c3d4e5",
                path = "/projects/jetaprog-b2c3d4e5",
                status = AgentSessionStatus.WAITING_APPROVAL,
                statusLabel = "Waiting for approval",
            ),
        )
    val switcher =
        AgentWorkspaceSwitcherState(
            main = sessions.first(),
            worktrees = sessions.drop(1),
        )
    val actions = AgentWorkspaceSwitcherActions(onSelectCheckout = {})
    JetaProgTheme {
        Column {
            // Every session in view, then a strip too narrow for them.
            AgentSessionTabs(switcher = switcher, actions = actions, modifier = Modifier.width(460.dp))
            AgentSessionTabs(switcher = switcher, actions = actions, modifier = Modifier.width(220.dp))
        }
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun ActivityBarBadgePreview() {
    JetaProgTheme {
        Box(modifier = Modifier.size(Dimensions.activityBarWidth.dp, 480.dp)) {
            ActivityBar(
                selectedItem = ActivityBarItem.PROJECT,
                onItemClick = {},
                // Two sessions wait for the user; another one merely finished.
                badges =
                    mapOf(
                        ActivityBarItem.AGENT to ActivityBadge(count = 2, warning = true),
                        ActivityBarItem.VCS to ActivityBadge(count = 1),
                    ),
            )
        }
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentTaskPanelPreview() {
    JetaProgTheme {
        su.kidoz.jetaprog.app.ui.agent.AgentTaskPanel(
            state =
                su.kidoz.jetaprog.app.ui.agent.AgentUiState(
                    connection = su.kidoz.jetaprog.app.ui.agent.AgentConnection.CONNECTED,
                    telemetry =
                        su.kidoz.jetaprog.app.ui.agent.AgentSessionTelemetry(
                            contextUsed = 48_000,
                            contextSize = 200_000,
                            cost =
                                su.kidoz.jetaprog.app.ui.agent
                                    .AgentCost(0.215, "USD"),
                        ),
                ),
            checks = emptyList(),
            dispatch = {},
        )
    }
}

// Entry point used by the IDE preview renderer.
@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentConfigOptionsPreview() {
    JetaProgTheme { AgentConfigSpecimen() }
}

@Composable
internal fun AgentConfigSpecimen() {
    var model by remember { mutableStateOf("deep") }
    var effort by remember { mutableStateOf("balanced") }
    val options =
        buildList {
            val models = listOf(AgentConfigValue("fast", "Fast"), AgentConfigValue("deep", "Deep"))
            add(AgentConfigOption("engine", "Model", model, models, category = "model"))
            if (model == "deep") {
                val levels = listOf(AgentConfigValue("balanced", "Balanced"), AgentConfigValue("high", "High"))
                add(AgentConfigOption("effort", "Reasoning", effort, levels, category = "thought_level"))
            }
        }
    AgentConfigMenu(options, enabled = true, dispatch = { intent ->
        if (intent is AgentIntent.SetConfigOption) {
            if (intent.configId == "engine") model = intent.value else effort = intent.value
        }
    })
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun ToolWindowHeaderPreview() {
    JetaProgTheme { ToolWindowHeaderSample() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun DiagnosticListPreview() {
    JetaProgTheme { DiagnosticListSample() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun ProjectOpeningPreview() {
    JetaProgTheme { ProjectOpeningSample() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun BreakpointMarkerPreview() {
    JetaProgTheme { BreakpointMarkerSample() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun WorkspaceSplitPreview() {
    JetaProgTheme { WorkspaceSplitSpecimen() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun WorkspaceResultsPreview() {
    JetaProgTheme { WorkspaceResultsSpecimen() }
}
