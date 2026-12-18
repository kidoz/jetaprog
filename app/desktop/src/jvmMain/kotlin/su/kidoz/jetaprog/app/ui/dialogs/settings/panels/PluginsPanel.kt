package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.Flow
import su.kidoz.jetaprog.app.plugin.BundledPluginCatalog
import su.kidoz.jetaprog.app.plugin.METADATA_ID
import su.kidoz.jetaprog.app.plugin.PYTHON_ID
import su.kidoz.jetaprog.app.plugin.PluginReport
import su.kidoz.jetaprog.app.plugin.PluginStatus
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingRow
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingSection
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.PluginUpdatePolicy
import su.kidoz.jetaprog.settings.model.PluginsSettings

/**
 * Panel for plugin management settings.
 */
@Composable
public fun PluginsPanel(
    settings: PluginsSettings,
    onIntent: (SettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
    reports: Flow<PluginReport>? = null,
) {
    val report = reports?.collectAsState(initial = null)?.value
    val statuses = report?.plugins.orEmpty().associateBy { it.id }
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
    ) {
        if (report != null) ProjectActivity(report)
        // Installed Plugins section
        SettingSection(title = "INSTALLED PLUGINS") {
            Text(
                text = "Plugins start on demand. Disabling one also disables its dependent features.",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = Spacing.md.dp),
            )

            BundledPluginCatalog.plugins.forEach { plugin ->
                PluginRow(
                    name = plugin.name,
                    description = plugin.description,
                    status = statuses[plugin.id],
                    metadata = if (plugin.id == PYTHON_ID) statuses[METADATA_ID] else null,
                    version = plugin.version,
                    isBundled = true,
                    isEnabled = plugin.id !in settings.disabledPlugins,
                    onToggle = { enabled -> onIntent(SettingsIntent.TogglePlugin(plugin.id, enabled)) },
                )
            }
        }

        // Update Policy section
        SettingSection(title = "UPDATE POLICY") {
            SettingRow(
                label = "Update Policy",
                description = "Plugin updates are not available in this version",
            ) {
                IntelliJDropdown(
                    items = PluginUpdatePolicy.entries.toList(),
                    modifier = Modifier.fillMaxWidth(0.35f),
                    selectedItem = settings.updatePolicy,
                    enabled = false,
                    onItemSelected = { onIntent(SettingsIntent.SetPluginUpdatePolicy(it)) },
                    itemToString = { it.displayName },
                )
            }

            SettingRow(
                label = "Allow Pre-release Versions",
                description = "Available when plugin updates are supported",
            ) {
                IntelliJCheckbox(
                    checked = settings.allowPrerelease,
                    enabled = false,
                    onCheckedChange = { onIntent(SettingsIntent.SetAllowPrerelease(it)) },
                )
            }
        }

        // Disabled Plugins section
        if (settings.disabledPlugins.isNotEmpty()) {
            SettingSection(title = "DISABLED PLUGINS") {
                settings.disabledPlugins.forEach { pluginId ->
                    val plugin = BundledPluginCatalog.plugins.find { it.id == pluginId }
                    Text(
                        text = "• ${plugin?.name ?: pluginId}",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = Spacing.xxs.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginRow(
    name: String,
    description: String,
    status: PluginStatus?,
    metadata: PluginStatus?,
    version: String,
    isBundled: Boolean,
    isEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = Spacing.xs.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(LocalIntelliJColors.current.surfaceContainer)
                .padding(Spacing.sm.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = Icons.Default.Extension,
                contentDescription = null,
                tint = if (isEnabled) LocalIntelliJColors.current.accent else LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(24.dp),
            )
            Column(modifier = Modifier.padding(start = Spacing.sm.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = name,
                        color =
                            if (isEnabled) {
                                LocalIntelliJColors.current.textPrimary
                            } else {
                                LocalIntelliJColors.current.textMuted
                            },
                        fontSize = 13.sp,
                    )
                    Text(
                        text = "v$version",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = Spacing.sm.dp),
                    )
                    if (isBundled) {
                        Text(
                            text = "Bundled",
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 10.sp,
                            modifier =
                                Modifier
                                    .padding(start = Spacing.sm.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(LocalIntelliJColors.current.backgroundDarker)
                                    .padding(horizontal = Spacing.xs.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = description,
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (status != null) ActivityLine(status)
                if (metadata != null) ActivityLine(metadata, "pyproject.toml · ")
            }
        }

        IntelliJCheckbox(
            checked = isEnabled,
            onCheckedChange = onToggle,
        )
    }
}

@Composable
private fun ProjectActivity(report: PluginReport) {
    val colors = LocalIntelliJColors.current
    val active = report.plugins.filter { it.active }
    SettingSection(title = "CURRENT PROJECT") {
        Text(
            text = "${active.size} of ${report.plugins.size} plugins active · IDE heap ${report.heapMiB} MiB",
            color = colors.textPrimary,
            style = MaterialTheme.typography.labelLarge,
        )
        if (active.isNotEmpty()) {
            Text(
                text = active.joinToString { it.name },
                color = colors.accent,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (report.loadedFeatures.isNotEmpty()) {
            Text(
                text = "Loaded features · " + report.loadedFeatures.joinToString(),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val servers =
            report.servers.joinToString("\n") { server ->
                val cpu = server.cpuMillis?.let { " · $it ms CPU time" }.orEmpty()
                "${server.name} · PID ${server.pid}$cpu"
            }
        Text(
            text = servers.ifEmpty { "No external language servers running" },
            color = colors.textSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ActivityLine(
    status: PluginStatus,
    prefix: String = "",
) {
    val colors = LocalIntelliJColors.current
    Text(
        text = prefix + status.detail,
        color = if (status.active) colors.accent else colors.textSecondary,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(top = Spacing.xxs.dp),
    )
}
