package su.kidoz.jetaprog.configuration

import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.State

/**
 * State for run configuration management.
 */
@Serializable
public data class ConfigurationState(
    /** All available configurations. */
    val configurations: List<RunConfiguration> = emptyList(),
    /** Currently active/selected configuration ID. */
    val activeConfigurationId: ConfigurationId? = null,
    /** Recently used configuration IDs (most recent first). */
    val recentConfigurationIds: List<ConfigurationId> = emptyList(),
    /** Currently running configuration ID. */
    val runningConfigurationId: ConfigurationId? = null,
    /** Whether configuration is currently executing. */
    val isRunning: Boolean = false,
    val runningServers: List<ConfigurationId> = emptyList(),
    /** Whether the configuration dialog is open. */
    val isDialogOpen: Boolean = false,
    /** Configuration being edited in dialog. */
    val editingConfiguration: RunConfiguration? = null,
    /** Persistence error for the open editor, independent of execution errors. */
    val dialogError: String? = null,
    /** Error message if any. */
    val error: String? = null,
    /** Configuration whose streamed output is shown in the Build tool window. */
    val outputConfigurationId: ConfigurationId? = null,
    /** Streamed output from the active or most recent orchestrated run. */
    val executionOutput: List<RunOutputLine> = emptyList(),
    /** Exit code from the most recent orchestrated run. */
    val lastExecutionExitCode: Int? = null,
    /** Editor launch kept for the Run console without persisting an editor action. */
    @kotlinx.serialization.Transient
    val editorTarget: RunConfiguration? = null,
    /** Optional CLI commands discovered for the open Poetry configuration. */
    @kotlinx.serialization.Transient
    val poetryPlugins: Set<PoetryCommand> = emptySet(),
) : State {
    /** Get the active configuration. */
    val activeConfiguration: RunConfiguration?
        get() =
            activeConfigurationId?.let { id ->
                configurations.find { it.id == id }
            }

    /** Get the running configuration. */
    val runningConfiguration: RunConfiguration?
        get() =
            runningConfigurationId?.let { id ->
                configurations.find { it.id == id }
            }

    /** Get permanent configurations (non-temporary). */
    val permanentConfigurations: List<RunConfiguration>
        get() = configurations.filter { !it.isTemporary }

    /** Get temporary configurations. */
    val temporaryConfigurations: List<RunConfiguration>
        get() = configurations.filter { it.isTemporary }

    /** Get configurations grouped by folder. */
    val configurationsByFolder: Map<String?, List<RunConfiguration>>
        get() = configurations.groupBy { it.folderName }

    /** Get configurations grouped by type. */
    val configurationsByType: Map<ConfigurationType, List<RunConfiguration>>
        get() = configurations.groupBy { it.type }

    /** Maximum number of temporary configurations. */
    public companion object {
        public const val MAX_TEMPORARY_CONFIGURATIONS: Int = 5
        public const val MAX_RECENT_CONFIGURATIONS: Int = 10
    }
}

/**
 * Intents for configuration management.
 */
public sealed interface ConfigurationIntent : Intent {
    /** Replace transient Cargo targets after a successful metadata import. */
    public data class RefreshCargo(
        val targets: List<RunConfiguration>,
    ) : ConfigurationIntent

    /** Re-read project targets after changing the manifest, environment or lock. */
    public data object RefreshPython : ConfigurationIntent

    /** Rebuild actions after a solution, startup target or MSBuild input changes. */
    public data object RefreshDotNet : ConfigurationIntent

    /** Run or debug an editor target without saving a run configuration. */
    public data class EditorTarget(
        val target: RunConfiguration,
        val debug: Boolean = false,
    ) : ConfigurationIntent

    /** Load configurations from storage. */
    public data class Initialize(
        val projectPath: String,
    ) : ConfigurationIntent

    /** Select a configuration as active. */
    public data class SelectConfiguration(
        val id: ConfigurationId,
    ) : ConfigurationIntent

    /** Run the active configuration. */
    public data object RunActive : ConfigurationIntent

    /** Debug the active configuration. */
    public data object DebugActive : ConfigurationIntent

    /** Run a specific configuration. */
    public data class Run(
        val id: ConfigurationId,
    ) : ConfigurationIntent

    /** Stop the running configuration. */
    public data object Stop : ConfigurationIntent

    public data object Redeploy : ConfigurationIntent

    public data class ShowServer(
        val id: ConfigurationId,
    ) : ConfigurationIntent

    /** Stop the running configuration (if any), then debug the active one. */
    public data object Restart : ConfigurationIntent

    /** Create a new configuration. */
    public data class Create(
        val configuration: RunConfiguration,
    ) : ConfigurationIntent

    /** Update an existing configuration. */
    public data class Update(
        val configuration: RunConfiguration,
    ) : ConfigurationIntent

    /** Delete a configuration. */
    public data class Delete(
        val id: ConfigurationId,
    ) : ConfigurationIntent

    /** Duplicate a configuration. */
    public data class Duplicate(
        val id: ConfigurationId,
    ) : ConfigurationIntent

    /** Make a temporary configuration permanent. */
    public data class MakePermanent(
        val id: ConfigurationId,
    ) : ConfigurationIntent

    /** Move configuration to folder. */
    public data class MoveToFolder(
        val id: ConfigurationId,
        val folderName: String?,
    ) : ConfigurationIntent

    /** Open the configuration dialog. */
    public data object OpenDialog : ConfigurationIntent

    /** Open dialog to edit specific configuration. */
    public data class EditConfiguration(
        val id: ConfigurationId,
    ) : ConfigurationIntent

    /** Open dialog to create new configuration of type. */
    public data class CreateNew(
        val type: ConfigurationType,
    ) : ConfigurationIntent

    /** Open dialog to create a recommended configuration based on project type. */
    public data object CreateRecommended : ConfigurationIntent

    /** Close the configuration dialog. */
    public data object CloseDialog : ConfigurationIntent

    /** Save changes from dialog. */
    public data class SaveFromDialog(
        val configuration: RunConfiguration,
        /** OK closes the editor after success. Apply keeps editing the saved configuration. */
        val closeAfterSave: Boolean = true,
    ) : ConfigurationIntent

    /** Clear error. */
    public data object ClearError : ConfigurationIntent

    /** Clear streamed run output and return the Build tool window to Gradle output. */
    public data object ClearExecutionOutput : ConfigurationIntent

    /** Auto-discover configurations from project. */
    public data class DiscoverConfigurations(
        val projectPath: String,
    ) : ConfigurationIntent
}

/**
 * Side effects from configuration operations.
 */
public sealed interface ConfigurationEffect : Effect {
    /** Configuration started running. */
    public data class ConfigurationStarted(
        val configuration: RunConfiguration,
    ) : ConfigurationEffect

    /** Configuration started under a debugger. */
    public data class DebugConfigurationStarted(
        val configuration: RunConfiguration,
    ) : ConfigurationEffect

    /** Configuration finished. */
    public data class ConfigurationFinished(
        val configuration: RunConfiguration,
        val success: Boolean,
        val exitCode: Int,
    ) : ConfigurationEffect

    /** Structured summary from a Go test configuration. */
    public data class GoTestsFinished(
        val passed: Int,
        val failed: Int,
        val skipped: Int,
        val failedPackages: Set<String>,
    ) : ConfigurationEffect

    /** Show error notification. */
    public data class ShowError(
        val message: String,
    ) : ConfigurationEffect

    /** Show success notification. */
    public data class ShowSuccess(
        val message: String,
    ) : ConfigurationEffect

    /** Navigate to configuration output. */
    public data class ShowOutput(
        val configurationId: ConfigurationId,
    ) : ConfigurationEffect

    /** Configurations loaded from storage. */
    public data class ConfigurationsLoaded(
        val count: Int,
    ) : ConfigurationEffect

    /** Configuration saved. */
    public data class ConfigurationSaved(
        val configuration: RunConfiguration,
    ) : ConfigurationEffect
}

/**
 * A line displayed in the generic run-output view.
 */
@Serializable
public data class RunOutputLine(
    /** Text rendered for the output line. */
    val text: String,
    /** Visual category used to style the line. */
    val type: RunOutputType,
)

/**
 * Visual category for a streamed run-output line.
 */
@Serializable
public enum class RunOutputType {
    /** Informational lifecycle output. */
    INFO,

    /** Standard process output. */
    STDOUT,

    /** Standard process error output. */
    STDERR,

    /** Successful lifecycle result. */
    SUCCESS,

    /** Failed or cancelled lifecycle result. */
    ERROR,
}
