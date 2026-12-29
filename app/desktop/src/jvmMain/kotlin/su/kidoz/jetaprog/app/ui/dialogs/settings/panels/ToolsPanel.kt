package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.mcp.databaseContext
import su.kidoz.jetaprog.app.mcp.issue
import su.kidoz.jetaprog.app.mcp.mcpActions
import su.kidoz.jetaprog.app.mcp.mcpDatabaseTools
import su.kidoz.jetaprog.app.mcp.mcpEntries
import su.kidoz.jetaprog.app.mcp.mcpJava
import su.kidoz.jetaprog.app.mcp.mcpMandatoryReviews
import su.kidoz.jetaprog.app.mcp.mcpResources
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.EditingMcpServer
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingRow
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingSection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.McpTransport
import su.kidoz.jetaprog.settings.model.ToolsSettings

/**
 * Panel for tools settings (build systems, MCP servers, external tools).
 */
@Composable
public fun ToolsPanel(
    settings: ToolsSettings,
    editingServer: EditingMcpServer?,
    onIntent: (SettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
    state: SettingsState = SettingsState(),
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
    ) {
        val section = state.selectedSubItem
        if (section == null || section == "Build Systems" || section == "Auto-detect Build Systems") {
            BuildSystemSections(settings, onIntent)
        }
        if (section == null || section == "MCP Servers") {
            McpServerSections(settings, editingServer, state, onIntent)
        }
        if (section == null || section == "External Tools") {
            ExternalToolsSection(settings)
        }
    }
}

@Composable
private fun BuildSystemSections(
    settings: ToolsSettings,
    onIntent: (SettingsIntent) -> Unit,
) {
    SettingSection(title = "BUILD SYSTEMS") {
        SettingRow(
            label = "Auto-detect Build Systems",
            description = "Automatically detect build systems in the project",
        ) {
            IntelliJCheckbox(
                checked = settings.buildSystems.autoDetect,
                onCheckedChange = { onIntent(SettingsIntent.SetBuildSystemAutoDetect(it)) },
            )
        }

        Text(
            text = "Gradle",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = Spacing.md.dp, bottom = Spacing.xs.dp),
        )
        Text(
            text = "Use Wrapper: ${if (settings.buildSystems.gradle.useWrapper) "Yes" else "No"}",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
        )
        Text(
            text = "Parallel Builds: ${if (settings.buildSystems.gradle.parallelBuilds) "Yes" else "No"}",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
        )
    }

    NativeBuildSettingsSections(settings, onIntent)
}

@Composable
private fun McpServerSections(
    settings: ToolsSettings,
    editingServer: EditingMcpServer?,
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
) {
    EmbeddedMcpPanel(settings, state, onIntent)

    SettingSection(title = "EXTERNAL MCP SERVERS") {
        Text(
            text =
                "Apply changes, then edit a server to review and approve it for this project. " +
                    "Start a new chat to send approved servers to the agent.",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(bottom = Spacing.md.dp),
        )

        // Server list
        settings.mcpServers.forEach { (id, server) ->
            McpServerRow(
                server = server,
                status = state.mcpStatus[id] ?: "Apply changes",
                onEdit = { onIntent(SettingsIntent.EditMcpServer(id)) },
                onRemove = { onIntent(SettingsIntent.RemoveMcpServer(id)) },
                onToggle = { enabled -> onIntent(SettingsIntent.ToggleMcpServer(id, enabled)) },
            )
        }

        // Add button
        IntelliJButton(
            text = "Add MCP Server",
            onClick = { onIntent(SettingsIntent.AddMcpServer) },
            style = ButtonStyle.SECONDARY,
            icon = Icons.Default.Add,
            modifier = Modifier.padding(top = Spacing.sm.dp),
        )
    }

    // MCP Server edit dialog
    if (editingServer != null) {
        McpServerEditPanel(
            editingServer = editingServer,
            state = state,
            onIntent = onIntent,
            onUpdate = { onIntent(SettingsIntent.UpdateEditingMcpServer(it)) },
            onSave = { onIntent(SettingsIntent.SaveEditingMcpServer) },
            onCancel = { onIntent(SettingsIntent.CancelEditingMcpServer) },
        )
    }

    if (state.hasMcpProject) {
        IntelliJButton(
            text = "Start new agent chat",
            enabled = !state.hasUnsavedChanges && editingServer == null,
            onClick = { onIntent(SettingsIntent.NewMcpChat) },
        )
    }
}

@Composable
private fun ExternalToolsSection(settings: ToolsSettings) {
    SettingSection(title = "EXTERNAL TOOLS") {
        if (settings.externalTools.isEmpty()) {
            Text(
                text = "No external tools configured.",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 12.sp,
            )
        } else {
            settings.externalTools.forEach { tool ->
                Text(
                    text = "• ${tool.name}",
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                )
                Text(
                    text = tool.command,
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = Spacing.xs.dp),
                )
            }
        }
    }
}

@Composable
private fun McpServerRow(
    server: McpServerConfig,
    status: String,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = Spacing.xs.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .background(LocalIntelliJColors.current.surfaceContainer)
                .padding(Spacing.sm.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            IntelliJCheckbox(
                checked = server.enabled,
                onCheckedChange = onToggle,
            )
            Column(modifier = Modifier.padding(start = Spacing.sm.dp)) {
                Text(
                    text = server.name,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                )
                Text(
                    text = "${server.transport} · $status",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 11.sp,
                )
            }
        }

        Row {
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Edit",
                    tint = LocalIntelliJColors.current.textSecondary,
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Remove",
                    tint = LocalIntelliJColors.current.error,
                )
            }
        }
    }
}

@Composable
private fun McpServerEditPanel(
    editingServer: EditingMcpServer,
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
    onUpdate: (McpServerConfig) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = Spacing.lg.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                .background(LocalIntelliJColors.current.surfaceElevated)
                .padding(Spacing.md.dp),
    ) {
        Text(
            text = if (editingServer.isNew) "Add MCP Server" else "Edit MCP Server",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 14.sp,
            modifier = Modifier.padding(bottom = Spacing.md.dp),
        )

        IntelliJTextField(
            value = editingServer.config.name,
            onValueChange = { onUpdate(editingServer.config.copy(name = it)) },
            label = "Name",
            placeholder = "Server name",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )

        val config = editingServer.config
        val id = editingServer.id
        val duplicate =
            state.effectiveSettings.tools.mcpServers.any { (key, entry) ->
                key != id && entry.name.equals(config.name, true)
            }
        val issue = if (duplicate) "Duplicate name" else config.issue()
        IntelliJCheckbox(
            checked = config.transport == McpTransport.HTTP,
            onCheckedChange = {
                onUpdate(config.copy(transport = if (it) McpTransport.HTTP else McpTransport.STDIO))
            },
            label = "Streamable HTTP",
        )
        if (config.transport == McpTransport.HTTP) {
            IntelliJTextField(
                value = config.url,
                onValueChange = { onUpdate(config.copy(url = it)) },
                label = "Endpoint URL",
                modifier = Modifier.fillMaxWidth(),
            )
            IntelliJTextField(
                value = config.tokenVariable,
                onValueChange = { onUpdate(config.copy(tokenVariable = it)) },
                label = "Bearer token environment variable (optional)",
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            IntelliJTextField(
                value = config.command,
                onValueChange = { onUpdate(config.copy(command = it)) },
                label = "Executable",
                modifier = Modifier.fillMaxWidth(),
            )
            config.args.forEachIndexed { index, arg ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IntelliJTextField(
                        value = arg,
                        onValueChange = { value ->
                            onUpdate(config.copy(args = config.args.toMutableList().apply { set(index, value) }))
                        },
                        label = "Argument ${index + 1}",
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        onUpdate(config.copy(args = config.args.filterIndexed { pos, _ -> pos != index }))
                    }) {
                        Icon(Icons.Default.Delete, "Remove argument ${index + 1}")
                    }
                }
            }
            IntelliJButton(text = "Add argument", onClick = { onUpdate(config.copy(args = config.args + "")) })
            if (config.env.isNotEmpty()) {
                McpNote("Environment names · ${config.env.keys.joinToString()}")
            }
        }
        issue?.let { McpNote(it) }
        if (config.autoStart || config.workingDirectory != null ||
            config.transport !in setOf(McpTransport.STDIO, McpTransport.HTTP)
        ) {
            IntelliJButton(text = "Reset legacy options to stdio", onClick = {
                onUpdate(config.copy(workingDirectory = null, autoStart = false, transport = McpTransport.STDIO))
            })
        }
        if (id != null && !state.hasUnsavedChanges && state.tools.mcpServers[id] == config) {
            val trusted = id in state.trustedMcp
            if (trusted || state.mcpStatus[id] == "Needs approval") {
                McpNote(
                    "${state.activeScope} settings · The agent can run this command or access this endpoint " +
                        "with your permissions. Approval ends when the project closes.",
                )
                IntelliJButton(
                    text = if (trusted) "Revoke approval" else "Approve for this project",
                    onClick = { onIntent(SettingsIntent.TrustMcp(id, config, !trusted)) },
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.End,
            modifier = Modifier.fillMaxWidth(),
        ) {
            IntelliJButton(
                text = "Cancel",
                onClick = onCancel,
                style = ButtonStyle.SECONDARY,
                modifier = Modifier.padding(end = Spacing.sm.dp),
            )
            IntelliJButton(
                text = "Save",
                onClick = onSave,
                style = ButtonStyle.PRIMARY,
                enabled = issue == null,
            )
        }
    }
}

@Composable
internal fun McpNote(message: String) {
    Text(
        message,
        color = LocalIntelliJColors.current.textSecondary,
        fontSize = 12.sp,
        modifier = Modifier.padding(vertical = Spacing.sm.dp),
    )
}

@Composable
private fun EmbeddedMcpPanel(
    settings: ToolsSettings,
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
) {
    val disabled = settings.disabledMcpEntries
    var expanded by remember { mutableStateOf(false) }
    SettingSection(title = "EMBEDDED MCP SERVER") {
        McpNote(state.mcpEndpoint)
        McpDiagnosticsPanel(state, onIntent)
        if (state.retryMcpAvailable) {
            IntelliJButton(text = "Retry connection", onClick = { onIntent(SettingsIntent.RetryMcp) })
        }
        val restricted =
            state.otherLayers.values
                .flatMap { it.tools.disabledMcpEntries }
                .toSet()
        val active = mcpEntries - disabled - restricted - mcpDatabaseTools - databaseContext
        McpNote("Database tools, schema and prompts require sharing in Database → MCP. Each write needs review.")
        McpNote(
            "Enabled across scopes · " + active.count { it !in mcpResources } + " tools and " +
                active.count { it in mcpResources } + " resources. Refresh your client after applying changes.",
        )
        if ("edit_files" in active && ("read_file" !in active || "write_file" !in active)) {
            McpNote("Multi-file edits require both read_file and write_file.")
        }
        if ("rename_symbol" in active && "write_file" !in active) {
            McpNote("Applying a symbol rename requires write_file.")
        }
        if ("run_gradle_task" in active && "build_status" !in active) {
            McpNote("Enable build_status to check Gradle results and recover interrupted starts.")
        }
        if (state.activeScope == SettingsScope.USER) {
            IntelliJCheckbox(
                checked = settings.compactMcp,
                onCheckedChange = { onIntent(SettingsIntent.CompactMcp(it)) },
                label = "Compact MCP catalog and results",
            )
            McpNote("Group read-only queries under inspect. File reads and text searches can request standard pages.")
        }
        if (restricted.isNotEmpty()) McpNote("Restricted by another scope · " + restricted.sorted().joinToString())
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton(text = "Inspection", onClick = {
                onIntent(SettingsIntent.RestrictMcp(mcpActions + mcpResources + mcpDatabaseTools + mcpJava))
            })
            IntelliJButton(text = "Inspection + Java", onClick = {
                onIntent(SettingsIntent.RestrictMcp(mcpActions + mcpResources + mcpDatabaseTools))
            })
            IntelliJButton(text = "All", onClick = { onIntent(SettingsIntent.RestrictMcp(emptySet())) })
        }
        IntelliJCheckbox(
            checked = expanded,
            onCheckedChange = { expanded = it },
            label = "Show individual tools and resources",
        )
        if (expanded) {
            McpNote("Always ask before changes, even with full access")
            val reviewed = settings.reviewMcpTools
            val inherited =
                state.otherLayers.values
                    .flatMap { it.tools.reviewMcpTools }
                    .toSet()
            McpNote("Symbol renames and multi-file edits always require review.")
            (mcpActions - mcpMandatoryReviews).forEach { name ->
                IntelliJCheckbox(
                    checked = name in reviewed,
                    label = "Ask for $name",
                    onCheckedChange = { enabled ->
                        onIntent(SettingsIntent.ReviewMcp(if (enabled) reviewed + name else reviewed - name))
                    },
                )
            }
            if (inherited.isNotEmpty()) McpNote("Also required by another scope · " + inherited.sorted().joinToString())
            McpNote("Enabled tools and resources")
            mcpEntries.forEach { name ->
                IntelliJCheckbox(
                    checked = name !in disabled,
                    label = name,
                    onCheckedChange = { enabled ->
                        onIntent(SettingsIntent.RestrictMcp(if (enabled) disabled - name else disabled + name))
                    },
                )
            }
        }
    }
}
