package su.kidoz.jetaprog.app.ui.dialogs.settings

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import su.kidoz.jetaprog.app.mcp.McpEdit
import su.kidoz.jetaprog.app.mcp.McpMergeReview
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.mcp.server.McpRequest
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.CFamilyConfig
import su.kidoz.jetaprog.settings.model.CMakeConfig
import su.kidoz.jetaprog.settings.model.CompletionProviderPreference
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import su.kidoz.jetaprog.settings.model.LanguagesSettings
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.MesonConfig
import su.kidoz.jetaprog.settings.model.NativeDebugConfig
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.PluginUpdatePolicy
import su.kidoz.jetaprog.settings.model.PluginsSettings
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.model.ShortcutSpec
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.Theme
import su.kidoz.jetaprog.settings.model.ToolsSettings

/**
 * MVI State for the Settings dialog.
 */
@Serializable
public data class SettingsState(
    /**
     * Whether the settings dialog is visible.
     */
    val isVisible: Boolean = false,
    /**
     * Currently selected category in the navigation tree.
     */
    val selectedCategory: SettingsCategory = SettingsCategory.APPEARANCE,
    /**
     * Currently selected sub-item within a category (e.g., "kotlin" in Languages).
     */
    val selectedSubItem: String? = null,
    /**
     * Search query for filtering settings.
     */
    val searchQuery: String = "",
    /**
     * Whether settings are currently being loaded.
     */
    val isLoading: Boolean = false,
    /**
     * Whether there are unsaved changes.
     */
    val hasUnsavedChanges: Boolean = false,
    /**
     * The active scope for editing settings.
     */
    val activeScope: SettingsScope = SettingsScope.USER,
    /**
     * Current appearance settings.
     */
    val appearance: AppearanceSettings = AppearanceSettings.DEFAULT,
    /**
     * Current editor settings.
     */
    val editor: EditorSettings = EditorSettings.DEFAULT,
    /**
     * Current languages settings.
     */
    val languages: LanguagesSettings = LanguagesSettings.DEFAULT,
    /**
     * Current tools settings.
     */
    val tools: ToolsSettings = ToolsSettings.DEFAULT,
    /**
     * Current plugins settings.
     */
    val plugins: PluginsSettings = PluginsSettings.DEFAULT,
    /**
     * Current keymap settings (custom shortcut overrides).
     */
    val keymap: KeymapSettings = KeymapSettings.DEFAULT,
    /**
     * Pending changes not yet saved.
     */
    val pendingChanges: AllSettings? = null,
    /** Raw resource preferences at the edited scope. */
    val performance: PerformanceSettings = PerformanceSettings.DEFAULT,
    val explicitDefaults: Set<String> = emptySet(),
    val otherLayers: Map<SettingsScope, AllSettings> = emptyMap(),
    /**
     * Validation errors keyed by setting path.
     */
    val validationErrors: Map<String, String> = emptyMap(),
    /**
     * MCP server currently being edited (null = not editing).
     */
    val editingMcpServer: EditingMcpServer? = null,
    /** Live connection summary. No credential values are stored here. */
    val mcpEndpoint: String = "No project open",
    /** Whether the active project can retry an unavailable endpoint or private configuration. */
    val retryMcpAvailable: Boolean = false,
    /** Whether an agent chat can be started for an open checkout. */
    val hasMcpProject: Boolean = false,
    val mcpStatus: Map<String, String> = emptyMap(),
    /** Live server metadata, collected only while the diagnostics panel is expanded. */
    @Transient val mcpHistory: StateFlow<List<McpRequest>>? = null,
    /** Reviews for this project opening only. */
    @Transient val mcpEdits: StateFlow<List<McpEdit>>? = null,
    /** Local comparison for an undo or redo that encountered newer saved text. */
    @Transient val mcpMerge: StateFlow<McpMergeReview?>? = null,
    /** A local undo or redo is in progress. */
    @Transient val applyingMcpEdit: Boolean = false,
    /** Failure associated with the selected edit. */
    @Transient val mcpUndoError: Pair<String, String>? = null,
    /** Failed attempt to reapply an edit. */
    @Transient val mcpRedoError: Pair<String, String>? = null,
    /** Local connection check in progress. */
    @Transient val testingMcp: Boolean = false,
    /** Last check for this dialog and project. */
    @Transient val mcpCheck: String? = null,
    val trustedMcp: Set<String> = emptySet(),
    /** Pending keymap edits stay local to this dialog and scope. */
    @Transient val keymapHistory: KeymapHistory = KeymapHistory(),
) : State {
    /**
     * Get the effective settings (pending changes or current).
     */
    val effectiveSettings: AllSettings
        get() = pendingChanges ?: savedSettings

    internal val savedSettings: AllSettings
        get() =
            AllSettings(
                appearance = appearance,
                editor = editor,
                languages = languages,
                tools = tools,
                plugins = plugins,
                performance = performance,
                keymap = keymap,
                explicitDefaults = explicitDefaults,
            )
}

/**
 * State for editing an MCP server.
 */
@Serializable
public data class EditingMcpServer(
    val id: String?,
    val isNew: Boolean,
    val config: McpServerConfig,
)

/**
 * MVI Intents for the Settings dialog.
 */
public sealed interface SettingsIntent : Intent {
    public data class Inherit(
        val field: su.kidoz.jetaprog.settings.model.SettingField,
    ) : SettingsIntent

    // Dialog visibility
    public data object Show : SettingsIntent

    /** Open Java language levels for the current workspace from the status bar. */
    public data object ShowJavaLevels : SettingsIntent

    public data object ShowTerminal : SettingsIntent

    /** Open the Tools page containing the embedded server status and retry action. */
    public data object ShowMcp : SettingsIntent

    public data class SetTerminal(
        val settings: TerminalSettings,
    ) : SettingsIntent

    /** Replace a workspace Java level, or restore automatic detection with null. */
    public data class SetJavaLevel(
        val key: String,
        val level: JavaLevelOverride?,
    ) : SettingsIntent

    public data object Hide : SettingsIntent

    // Navigation
    public data class SelectCategory(
        val category: SettingsCategory,
    ) : SettingsIntent

    public data class SelectSubItem(
        val subItem: String?,
        val category: SettingsCategory? = null,
    ) : SettingsIntent

    public data class SetScope(
        val scope: SettingsScope,
    ) : SettingsIntent

    // Search
    public data class Search(
        val query: String,
    ) : SettingsIntent

    public data object ClearSearch : SettingsIntent

    // Appearance settings
    public data class SetTheme(
        val theme: Theme,
    ) : SettingsIntent

    public data class SetFontFamily(
        val fontFamily: String,
    ) : SettingsIntent

    public data class SetFontLigatures(
        val enabled: Boolean,
    ) : SettingsIntent

    public data class SetFontSize(
        val size: Int,
    ) : SettingsIntent

    public data class SetLineHeight(
        val height: Float,
    ) : SettingsIntent

    public data class SetUiScale(
        val scale: Float,
    ) : SettingsIntent

    public data class SetShowToolbarLabels(
        val show: Boolean,
    ) : SettingsIntent

    public data class SetCompactMode(
        val compact: Boolean,
    ) : SettingsIntent

    // Editor settings
    public data class SetTabSize(
        val size: Int,
    ) : SettingsIntent

    public data class SetUseTabs(
        val useTabs: Boolean,
    ) : SettingsIntent

    public data class SetShowLineNumbers(
        val show: Boolean,
    ) : SettingsIntent

    /** Controls the default visual folding of dependency declarations. */
    public data class SetCollapseImportsByDefault(
        val collapse: Boolean,
    ) : SettingsIntent

    public data class SetWordWrap(
        val wrap: Boolean,
    ) : SettingsIntent

    public data class SetShowWhitespace(
        val show: Boolean,
    ) : SettingsIntent

    public data class SetHighlightCurrentLine(
        val highlight: Boolean,
    ) : SettingsIntent

    public data class SetBracketMatching(
        val match: Boolean,
    ) : SettingsIntent

    public data class SetAutoCloseBrackets(
        val close: Boolean,
    ) : SettingsIntent

    public data class SetAutoSave(
        val enabled: Boolean,
    ) : SettingsIntent

    public data class SetAutoSaveDelay(
        val delayMs: Long,
    ) : SettingsIntent

    /** Save each file after its own delay. */
    public data class SetAutoSaveAfterEdit(
        val value: Boolean,
    ) : SettingsIntent

    /** Save all modified files when switching apps or entering the terminal. */
    public data class SetSaveOnFocusLoss(
        val value: Boolean,
    ) : SettingsIntent

    /** Save all modified files after inactivity across IDE windows. */
    public data class SetAutoSaveOnIdle(
        val value: Boolean,
    ) : SettingsIntent

    /** Seconds of inactivity before saving (1–300). */
    public data class SetAutoSaveIdleSeconds(
        val value: Int,
    ) : SettingsIntent

    public data class SetTrimTrailingWhitespace(
        val trim: Boolean,
    ) : SettingsIntent

    public data class SetInsertFinalNewline(
        val insert: Boolean,
    ) : SettingsIntent

    public data class SetMaxLineLength(
        val length: Int,
    ) : SettingsIntent

    // Language settings

    /** Edit executable overrides in user settings. */
    public data class SetDotNetTools(
        val settings: DotNetToolSettings,
    ) : SettingsIntent

    public data class SetCompletionPreference(
        val languageId: String,
        val preference: CompletionProviderPreference,
    ) : SettingsIntent

    // MCP Servers

    /** Use on-demand discovery and smaller result pages for embedded clients. */
    public data class CompactMcp(
        val enabled: Boolean,
    ) : SettingsIntent

    /** Require individual approval for mutations by these tools. */
    public data class ReviewMcp(
        val names: Set<String>,
    ) : SettingsIntent

    /** Send an authenticated ping to the embedded server. */
    public data object TestMcp : SettingsIntent

    /** Discard this project's completed requests. */
    public data object ClearMcpHistory : SettingsIntent

    /** Undo a reviewed change immediately, independently of pending settings. */
    public data class UndoMcpEdit(
        val id: String,
        val selection: Set<Int>? = null,
    ) : SettingsIntent

    /** Reapply previously undone changes from the reviewed local snapshots. */
    public data class RedoMcpEdit(
        val id: String,
        val selection: Set<Int>? = null,
    ) : SettingsIntent

    /** Resolve each overlap once, using a current/proposed choice or an exact edited replacement. */
    public data class ApplyMcpMerge(
        val id: String,
        val choices: Map<Int, Boolean>,
        val customResults: Map<Int, String> = emptyMap(),
    ) : SettingsIntent {
        /** Exclude local source text from intent diagnostics. */
        override fun toString(): String = "ApplyMcpMerge(choices=${choices.size}, edited=${customResults.size})"
    }

    /** Discard the pending comparison without changing files. */
    public data class CancelMcpMerge(
        val id: String,
    ) : SettingsIntent

    /** Discard local reviews and their undo and redo data. */
    public data object ClearMcpEdits : SettingsIntent

    /** Cancel outstanding requests and bind the project server again. */
    public data object RestartMcp : SettingsIntent

    /** Retry a failed bind on a free port or rebuild the private configuration. */
    public data object RetryMcp : SettingsIntent

    /** Start a new ACP conversation with the applied server choices. */
    public data object NewMcpChat : SettingsIntent

    /** Approve the reviewed server for this checkout, or revoke its approval. */
    public data class TrustMcp(
        val id: String,
        val config: McpServerConfig,
        val allow: Boolean,
    ) : SettingsIntent

    /** Select the embedded entries disabled at this scope. */
    public data class RestrictMcp(
        val disabled: Set<String>,
    ) : SettingsIntent

    public data object AddMcpServer : SettingsIntent

    public data class EditMcpServer(
        val id: String,
    ) : SettingsIntent

    public data class UpdateEditingMcpServer(
        val config: McpServerConfig,
    ) : SettingsIntent

    public data object SaveEditingMcpServer : SettingsIntent

    public data object CancelEditingMcpServer : SettingsIntent

    public data class RemoveMcpServer(
        val id: String,
    ) : SettingsIntent

    public data class ToggleMcpServer(
        val id: String,
        val enabled: Boolean,
    ) : SettingsIntent

    // Tools - Build Systems
    public data class SetBuildSystemAutoDetect(
        val autoDetect: Boolean,
    ) : SettingsIntent

    public data class UpdateCMakeSettings(
        val settings: CMakeConfig,
    ) : SettingsIntent

    public data class UpdateMesonSettings(
        val settings: MesonConfig,
    ) : SettingsIntent

    public data class UpdateCFamilySettings(
        val settings: CFamilyConfig,
    ) : SettingsIntent

    public data class UpdateNativeDebugSettings(
        val settings: NativeDebugConfig,
    ) : SettingsIntent

    /** Change one field without copying inherited settings into this scope. */
    public data class SetPerformance(
        val field: SettingField,
        val settings: PerformanceSettings,
    ) : SettingsIntent

    // Plugins
    public data class TogglePlugin(
        val pluginId: String,
        val enabled: Boolean,
    ) : SettingsIntent

    public data class SetPluginUpdatePolicy(
        val policy: PluginUpdatePolicy,
    ) : SettingsIntent

    public data class SetAllowPrerelease(
        val allow: Boolean,
    ) : SettingsIntent

    /** Select a base keymap at this scope, or inherit it when null. */
    public data class SetKeymapPreset(
        val preset: KeymapPreset?,
    ) : SettingsIntent

    /** Select a named preset owned by the active scope. */
    public data class SelectKeymapProfile(
        val name: String,
    ) : SettingsIntent

    /** Create a new, duplicated or imported preset and select it for preview. */
    public data class AddKeymapProfile(
        val name: String,
        val profile: KeymapProfile,
    ) : SettingsIntent

    /** Switch the selected local preset's base without changing its overrides. */
    public data class SetKeymapProfileBase(
        val name: String,
        val base: KeymapPreset,
    ) : SettingsIntent

    /** Rename the selected local preset as one pending edit. */
    public data class RenameKeymapProfile(
        val name: String,
        val newName: String,
    ) : SettingsIntent

    /** Remove a confirmed local preset from the pending settings. */
    public data class RemoveKeymapProfile(
        val name: String,
    ) : SettingsIntent

    /** Apply one reviewed copy to a local preset. A null original creates a new, inactive preset. */
    public data class CopyKeymapShortcuts(
        val destination: String,
        val original: KeymapProfile?,
        val updated: KeymapProfile,
    ) : SettingsIntent

    /** Replace an action's primary shortcut and any alternatives at the selected scope. */
    public data class SetShortcut(
        val action: String,
        val spec: ShortcutSpec,
        val additional: List<ShortcutSpec> = emptyList(),
        /** Remaining overrides for other actions after the user confirms reassignment. */
        val displaced: Map<String, List<ShortcutSpec>> = emptyMap(),
    ) : SettingsIntent

    /** Remove the last shortcut without restoring the inherited bindings. */
    public data class UnassignShortcut(
        val action: String,
    ) : SettingsIntent

    /** Drop the local override and restore the preset or inherited bindings. */
    public data class ResetShortcut(
        val action: String,
    ) : SettingsIntent

    /** Confirm the previewed reset of local overrides for the current layout. */
    public data object ResetAllShortcuts : SettingsIntent

    /** Restore the previous pending keymap without touching other Settings panels. */
    public data object UndoKeymap : SettingsIntent

    /** Reapply the most recently undone keymap edit. */
    public data object RedoKeymap : SettingsIntent

    // Actions
    public data object Apply : SettingsIntent

    public data object ApplyAndClose : SettingsIntent

    public data object Cancel : SettingsIntent

    public data object ResetToDefaults : SettingsIntent

    public data class ResetCategoryToDefaults(
        val category: SettingsCategory,
    ) : SettingsIntent

    // Internal
    public data class LoadSettings(
        val settings: AllSettings,
    ) : SettingsIntent

    public data class LoadError(
        val error: String,
    ) : SettingsIntent
}

/**
 * MVI Effects for the Settings dialog.
 */
public sealed interface SettingsEffect : Effect {
    /**
     * Show an error message.
     */
    public data class ShowError(
        val message: String,
    ) : SettingsEffect

    /**
     * Show a success message.
     */
    public data class ShowSuccess(
        val message: String,
    ) : SettingsEffect

    /**
     * Settings were saved successfully.
     */
    public data object SettingsSaved : SettingsEffect

    /**
     * Some changes require restart to take effect.
     */
    public data object RequiresRestart : SettingsEffect

    /**
     * Open the JSON settings file in editor.
     */
    public data class OpenJsonEditor(
        val path: String,
    ) : SettingsEffect

    /**
     * Close the settings dialog.
     */
    public data object CloseDialog : SettingsEffect
}

/** Labels in dropdowns and inherited values use the same units. */
internal fun SettingField.performanceValue(value: Any): String =
    when {
        this == SettingField.AUTOMATIC_UNLOADING -> {
            if (value == true) "On" else "Off"
        }

        this == SettingField.INDEX_HEAP -> {
            "$value%"
        }

        value == 0 -> {
            "Never"
        }

        this == SettingField.PLUGIN_IDLE && value is Int -> {
            if (value % 60 == 0) "${value / 60} min" else "$value sec"
        }

        else -> {
            "$value min"
        }
    }
