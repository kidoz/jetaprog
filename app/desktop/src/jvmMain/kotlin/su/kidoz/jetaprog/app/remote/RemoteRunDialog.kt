package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.RunConfiguration

private enum class Task(
    val label: String,
    val action: String,
) {
    BUILD("Build", "Start build"),
    CONFIG("Run configuration", "Run configuration on host"),
    AGENT("AI agent", "Start agent"),
}

@Immutable
private data class RunSelection(
    val configuration: ConfigurationId?,
    val task: Task = if (configuration == null) Task.BUILD else Task.CONFIG,
    val build: RemoteBuild = RemoteBuild.WRAPPER,
    val agent: RemoteAgent = RemoteAgent.CODEX,
    val executable: String = agent.executable,
)

private sealed interface Select {
    data class Mode(
        val task: Task,
    ) : Select

    data class Tool(
        val build: RemoteBuild,
    ) : Select

    data class Config(
        val id: ConfigurationId,
    ) : Select

    data class Agent(
        val agent: RemoteAgent,
    ) : Select

    data class Executable(
        val value: String,
    ) : Select
}

private class RunPicker(
    active: ConfigurationId?,
) {
    val state = MutableStateFlow(RunSelection(active))

    fun select(intent: Select) {
        state.update { choice ->
            when (intent) {
                is Select.Mode -> choice.copy(task = intent.task)
                is Select.Tool -> choice.copy(build = intent.build)
                is Select.Config -> choice.copy(configuration = intent.id)
                is Select.Agent -> choice.copy(agent = intent.agent, executable = intent.agent.executable)
                is Select.Executable -> choice.copy(executable = intent.value)
            }
        }
    }
}

@Composable
internal fun RemoteRunDialog(
    target: SshEndpoint,
    configurations: ConfigurationState,
    prepare: (RunConfiguration) -> RemoteCommand,
    onRun: (RemoteCommand) -> Unit,
    onCompare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val choices = configurations.configurations.filterNot { it.useAsTemplate }
    val model = remember(target) { RunPicker(configurations.activeConfigurationId ?: choices.firstOrNull()?.id) }
    val selection by model.state.collectAsState()
    val config = choices.find { it.id == selection.configuration }
    var problem: String? = null
    val command =
        try {
            when (selection.task) {
                Task.BUILD -> RemoteCommand(selection.build.label, target.folder, selection.build.arguments)
                Task.CONFIG -> prepare(requireNotNull(config) { "Choose a saved run configuration for this project." })
                Task.AGENT -> selection.agent.command(target, selection.executable)
            }
        } catch (failure: IllegalArgumentException) {
            problem = failure.message ?: "Check the selected command."
            null
        }

    DialogOverlay(true, onDismiss) {
        DialogContainer(
            Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
                Text("Run over SSH", color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
                Text(target.label, color = colors.textSecondary)
                FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                    for (task in Task.entries) {
                        IntelliJButton(
                            task.label,
                            { model.select(Select.Mode(task)) },
                            style = if (task == selection.task) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                        )
                    }
                }
                when (selection.task) {
                    Task.BUILD -> {
                        IntelliJDropdown(
                            selection.build,
                            RemoteBuild.entries,
                            { model.select(Select.Tool(it)) },
                            Modifier.fillMaxWidth(),
                            label = "Build tool",
                            itemToString = { it.label },
                        )
                    }

                    Task.CONFIG -> {
                        IntelliJDropdown(
                            config,
                            choices,
                            { it?.let { choice -> model.select(Select.Config(choice.id)) } },
                            Modifier.fillMaxWidth(),
                            label = "Configuration",
                            itemToString = { it?.name ?: "Select…" },
                        )
                    }

                    Task.AGENT -> {
                        IntelliJDropdown(
                            selection.agent,
                            RemoteAgent.entries,
                            { model.select(Select.Agent(it)) },
                            Modifier.fillMaxWidth(),
                            label = "Agent CLI",
                            itemToString = { it.label },
                        )
                        IntelliJTextField(
                            selection.executable,
                            { model.select(Select.Executable(it)) },
                            label = "Remote executable",
                            placeholder = "/usr/local/bin/agent",
                        )
                        Text(
                            "Use the interactive CLI and account on the host. The agent can change remote files.",
                            color = colors.textSecondary,
                        )
                    }
                }
                HorizontalDivider(color = colors.border)
                if (command != null) {
                    Text("Command on ${target.host}", color = colors.textSecondary)
                    SelectionContainer {
                        Text(command.preview, color = colors.textPrimary, fontFamily = JetaProgFonts.jetBrainsMono)
                    }
                }
                problem?.let { Text(it, color = colors.warning) }
                Text(
                    "Uses the files on the host. Compare and upload local edits first. Output opens in a new SSH terminal.",
                    color = colors.textSecondary,
                )
                FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                    IntelliJButton(
                        selection.task.action,
                        { command?.let(onRun) },
                        enabled = command != null,
                        style = ButtonStyle.PRIMARY,
                    )
                    IntelliJButton("Compare files…", onCompare)
                    IntelliJButton("Cancel", onDismiss)
                }
            }
        }
    }
}
