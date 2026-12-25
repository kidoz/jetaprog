package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.build.validPaths
import su.kidoz.jetaprog.app.mcp.McpConnections
import su.kidoz.jetaprog.app.mcp.McpEditHistory
import su.kidoz.jetaprog.app.mcp.issue
import su.kidoz.jetaprog.app.mcp.testConnection
import su.kidoz.jetaprog.app.ui.dialogs.settings.EditingMcpServer
import su.kidoz.jetaprog.app.ui.dialogs.settings.KeymapHistory
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsEffect
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.dialogs.settings.copyKeymapShortcuts
import su.kidoz.jetaprog.app.ui.dialogs.settings.editKeymap
import su.kidoz.jetaprog.app.ui.dialogs.settings.redoKeymap
import su.kidoz.jetaprog.app.ui.dialogs.settings.undoKeymap
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.SettingField

/**
 * ViewModel for the Settings dialog.
 */
public class SettingsViewModel(
    private val settingsService: SettingsService,
    private val connections: () -> McpConnections? = { null },
    private val endpointStatus: () -> String = { "No project open" },
    private val retryMcp: suspend () -> Unit = {},
    private val restartMcp: suspend (EmbeddedMcpServer) -> Unit = {},
    private val shouldRetryMcp: () -> Boolean = { false },
    private val embeddedServer: () -> EmbeddedMcpServer? = { null },
    private val editHistory: () -> McpEditHistory? = { null },
    private val newAgentChat: () -> Unit = {},
) : MviViewModel<SettingsIntent, SettingsState, SettingsEffect>(SettingsState()) {
    private var probe: Job? = null

    override suspend fun handleIntent(intent: SettingsIntent) {
        when (intent) {
            // Dialog visibility
            is SettingsIntent.Show -> {
                handleShow()
            }

            SettingsIntent.ShowTerminal, SettingsIntent.ShowMcp -> {
                updateState {
                    copy(
                        isVisible = true,
                        selectedCategory = SettingsCategory.TOOLS,
                        selectedSubItem = if (intent == SettingsIntent.ShowMcp) "MCP Servers" else "Terminal",
                        searchQuery = "",
                    )
                }
                handleSetScope(SettingsScope.USER)
            }

            is SettingsIntent.SetTerminal -> {
                if (currentState.activeScope == SettingsScope.USER) {
                    updateTools { copy(terminal = intent.settings) }
                }
            }

            SettingsIntent.ShowJavaLevels -> {
                updateState {
                    copy(
                        isVisible = true,
                        selectedCategory = SettingsCategory.LANGUAGES,
                        selectedSubItem = "Java",
                        searchQuery = "",
                    )
                }
                handleSetScope(SettingsScope.WORKSPACE)
            }

            is SettingsIntent.SetDotNetTools -> {
                if (currentState.activeScope == SettingsScope.USER) {
                    updateLanguages { copy(dotNet = intent.settings) }
                }
            }

            is SettingsIntent.SetJavaLevel -> {
                if (currentState.activeScope == SettingsScope.WORKSPACE) {
                    updateLanguages {
                        val choice = intent.level
                        val levels =
                            if (choice ==
                                null
                            ) {
                                javaLevels - intent.key
                            } else {
                                javaLevels + (intent.key to choice)
                            }
                        copy(javaLevels = levels)
                    }
                }
            }

            is SettingsIntent.Hide -> {
                handleHide()
            }

            // Navigation
            is SettingsIntent.SelectCategory -> {
                handleSelectCategory(intent.category)
            }

            is SettingsIntent.SelectSubItem -> {
                handleSelectSubItem(intent)
            }

            is SettingsIntent.SetScope -> {
                handleSetScope(intent.scope)
            }

            // Search
            is SettingsIntent.Search -> {
                handleSearch(intent.query)
            }

            is SettingsIntent.ClearSearch -> {
                handleClearSearch()
            }

            is SettingsIntent.Inherit -> {
                updateState {
                    copy(pendingChanges = intent.field.inherit(effectiveSettings), hasUnsavedChanges = true)
                }
            }

            // Appearance settings
            is SettingsIntent.SetTheme -> {
                updateAppearance(SettingField.THEME) { copy(theme = intent.theme) }
            }

            is SettingsIntent.SetFontFamily -> {
                updateAppearance(SettingField.FONT_FAMILY) { copy(fontFamily = intent.fontFamily) }
            }

            is SettingsIntent.SetFontLigatures -> {
                updateAppearance(SettingField.FONT_LIGATURES) { copy(fontLigatures = intent.enabled) }
            }

            is SettingsIntent.SetFontSize -> {
                updateAppearance(SettingField.FONT_SIZE) { copy(fontSize = intent.size) }
            }

            is SettingsIntent.SetLineHeight -> {
                updateAppearance(SettingField.LINE_HEIGHT) { copy(lineHeight = intent.height) }
            }

            is SettingsIntent.SetUiScale -> {
                updateAppearance(SettingField.UI_SCALE) { copy(uiScale = intent.scale) }
            }

            is SettingsIntent.SetShowToolbarLabels -> {
                updateAppearance(SettingField.SHOW_TOOLBAR_LABELS) { copy(showToolbarLabels = intent.show) }
            }

            is SettingsIntent.SetCompactMode -> {
                updateAppearance(SettingField.COMPACT_MODE) { copy(compactMode = intent.compact) }
            }

            // Editor settings
            is SettingsIntent.SetTabSize -> {
                updateEditor(SettingField.TAB_SIZE) { copy(tabSize = intent.size) }
            }

            is SettingsIntent.SetUseTabs -> {
                updateEditor(SettingField.USE_TABS) { copy(useTabs = intent.useTabs) }
            }

            is SettingsIntent.SetShowLineNumbers -> {
                updateEditor(SettingField.SHOW_LINE_NUMBERS) { copy(showLineNumbers = intent.show) }
            }

            is SettingsIntent.SetWordWrap -> {
                updateEditor(SettingField.WORD_WRAP) { copy(wordWrap = intent.wrap) }
            }

            is SettingsIntent.SetCollapseImportsByDefault -> {
                updateEditor(
                    SettingField.COLLAPSE_IMPORTS_BY_DEFAULT,
                ) { copy(collapseImportsByDefault = intent.collapse) }
            }

            is SettingsIntent.SetShowWhitespace -> {
                updateEditor(SettingField.SHOW_WHITESPACE) { copy(showWhitespace = intent.show) }
            }

            is SettingsIntent.SetHighlightCurrentLine -> {
                updateEditor(SettingField.HIGHLIGHT_CURRENT_LINE) { copy(highlightCurrentLine = intent.highlight) }
            }

            is SettingsIntent.SetBracketMatching -> {
                updateEditor(SettingField.BRACKET_MATCHING) { copy(bracketMatching = intent.match) }
            }

            is SettingsIntent.SetAutoCloseBrackets -> {
                updateEditor(SettingField.AUTO_CLOSE_BRACKETS) { copy(autoCloseBrackets = intent.close) }
            }

            is SettingsIntent.SetAutoSave -> {
                updateEditor(SettingField.AUTO_SAVE) { copy(autoSave = intent.enabled) }
            }

            is SettingsIntent.SetAutoSaveDelay -> {
                updateEditor(SettingField.AUTO_SAVE_DELAY_MS) { copy(autoSaveDelayMs = intent.delayMs) }
            }

            is SettingsIntent.SetAutoSaveAfterEdit -> {
                updateEditor(SettingField.AUTO_SAVE_AFTER_EDIT) { copy(autoSaveAfterEdit = intent.value) }
            }

            is SettingsIntent.SetSaveOnFocusLoss -> {
                updateEditor(SettingField.SAVE_ON_FOCUS_LOSS) { copy(saveOnFocusLoss = intent.value) }
            }

            is SettingsIntent.SetAutoSaveOnIdle -> {
                updateEditor(SettingField.AUTO_SAVE_ON_IDLE) { copy(autoSaveOnIdle = intent.value) }
            }

            is SettingsIntent.SetAutoSaveIdleSeconds -> {
                updateEditor(
                    SettingField.AUTO_SAVE_IDLE_SECONDS,
                ) { copy(autoSaveIdleSeconds = intent.value.coerceIn(1, 300)) }
            }

            is SettingsIntent.SetTrimTrailingWhitespace -> {
                updateEditor(SettingField.TRIM_TRAILING_WHITESPACE) { copy(trimTrailingWhitespace = intent.trim) }
            }

            is SettingsIntent.SetInsertFinalNewline -> {
                updateEditor(SettingField.INSERT_FINAL_NEWLINE) { copy(insertFinalNewline = intent.insert) }
            }

            is SettingsIntent.SetMaxLineLength -> {
                updateEditor(SettingField.MAX_LINE_LENGTH) { copy(maxLineLength = intent.length) }
            }

            // Language settings
            is SettingsIntent.SetCompletionPreference -> {
                updateLanguages {
                    val langConfig =
                        languages[intent.languageId] ?: su.kidoz.jetaprog.settings.model
                            .LanguageConfig()
                    copy(
                        languages =
                            languages + (
                                intent.languageId to
                                    langConfig.copy(
                                        completionPreference = intent.preference,
                                    )
                            ),
                    )
                }
            }

            // Tools - Build Systems
            is SettingsIntent.SetBuildSystemAutoDetect -> {
                updateTools {
                    copy(buildSystems = buildSystems.copy(autoDetect = intent.autoDetect))
                }
            }

            is SettingsIntent.UpdateCMakeSettings -> {
                updateTools { copy(buildSystems = buildSystems.copy(cmake = intent.settings)) }
            }

            is SettingsIntent.UpdateMesonSettings -> {
                updateTools { copy(buildSystems = buildSystems.copy(meson = intent.settings)) }
            }

            is SettingsIntent.UpdateCFamilySettings -> {
                updateTools { copy(cFamily = intent.settings) }
            }

            is SettingsIntent.UpdateNativeDebugSettings -> {
                updateTools { copy(nativeDebug = intent.settings) }
            }

            // MCP Servers
            SettingsIntent.TestMcp -> {
                testMcp()
            }

            is SettingsIntent.UndoMcpEdit -> {
                applyMcpEdit(intent.id, intent.selection, redo = false)
            }

            is SettingsIntent.RedoMcpEdit -> {
                applyMcpEdit(intent.id, intent.selection, redo = true)
            }

            is SettingsIntent.ApplyMcpMerge -> {
                val review = activeEdits()?.merge?.value?.takeIf { it.id == intent.id } ?: return
                applyMcpEdit(review.edit.id, null, review.redo, intent)
            }

            is SettingsIntent.CancelMcpMerge -> {
                activeEdits()?.cancelMerge(intent.id)
                updateState { copy(mcpUndoError = null, mcpRedoError = null) }
            }

            SettingsIntent.ClearMcpEdits -> {
                activeEdits()?.clear()
                updateState { copy(mcpUndoError = null, mcpRedoError = null) }
            }

            SettingsIntent.ClearMcpHistory -> {
                embeddedServer()?.takeIf { it.diagnostics.history === currentState.mcpHistory }?.diagnostics?.clear()
            }

            SettingsIntent.RestartMcp -> {
                val server = embeddedServer() ?: return
                if (currentState.mcpHistory !== server.diagnostics.history) return
                probe?.cancel()
                restartMcp(server)
                refreshMcp()
                updateState {
                    val message =
                        if (retryMcpAvailable) {
                            "Restart incomplete. Retry the connection."
                        } else {
                            "Server restarted. Reload mcp.json or start a new agent chat."
                        }
                    copy(testingMcp = false, mcpCheck = message)
                }
            }

            SettingsIntent.RetryMcp -> {
                retryMcp()
                refreshMcp()
            }

            SettingsIntent.NewMcpChat -> {
                if (!currentState.hasUnsavedChanges) {
                    newAgentChat()
                    handleHide()
                }
            }

            is SettingsIntent.TrustMcp -> {
                if (currentState.tools.mcpServers[intent.id] == intent.config) {
                    connections()?.approve(intent.id, intent.config, intent.allow)
                    handleCancelEditingMcpServer()
                    refreshMcp()
                }
            }

            is SettingsIntent.CompactMcp -> {
                if (currentState.activeScope == SettingsScope.USER) {
                    updateTools { copy(compactMcp = intent.enabled) }
                }
            }

            is SettingsIntent.ReviewMcp -> {
                updateTools { copy(reviewMcpTools = intent.names) }
            }

            is SettingsIntent.RestrictMcp -> {
                updateTools { copy(disabledMcpEntries = intent.disabled) }
            }

            is SettingsIntent.AddMcpServer -> {
                handleAddMcpServer()
            }

            is SettingsIntent.EditMcpServer -> {
                handleEditMcpServer(intent.id)
            }

            is SettingsIntent.UpdateEditingMcpServer -> {
                handleUpdateEditingMcpServer(intent.config)
            }

            is SettingsIntent.SaveEditingMcpServer -> {
                handleSaveEditingMcpServer()
            }

            is SettingsIntent.CancelEditingMcpServer -> {
                handleCancelEditingMcpServer()
            }

            is SettingsIntent.RemoveMcpServer -> {
                handleRemoveMcpServer(intent.id)
            }

            is SettingsIntent.ToggleMcpServer -> {
                handleToggleMcpServer(intent.id, intent.enabled)
            }

            is SettingsIntent.SetPerformance -> {
                updateState {
                    val raw = effectiveSettings
                    val form = raw.copy(performance = intent.settings.normalized())
                    copy(pendingChanges = intent.field.applyFrom(raw, form), hasUnsavedChanges = true)
                }
            }

            // Plugins
            is SettingsIntent.TogglePlugin -> {
                handleTogglePlugin(intent.pluginId, intent.enabled)
            }

            is SettingsIntent.SetPluginUpdatePolicy -> {
                updatePlugins { copy(updatePolicy = intent.policy) }
            }

            is SettingsIntent.SetAllowPrerelease -> {
                updatePlugins { copy(allowPrerelease = intent.allow) }
            }

            // Keymap
            is SettingsIntent.SetKeymapPreset -> {
                updateKeymap { copy(preset = intent.preset, activeProfile = null) }
            }

            is SettingsIntent.SelectKeymapProfile -> {
                updateKeymap { if (intent.name in profiles) copy(activeProfile = intent.name) else this }
            }

            is SettingsIntent.AddKeymapProfile -> {
                updateKeymap { addProfile(intent.name, intent.profile) }
            }

            is SettingsIntent.SetKeymapProfileBase -> {
                updateKeymap { changeProfileBase(intent.name, intent.base) }
            }

            is SettingsIntent.RenameKeymapProfile -> {
                val newName = intent.newName.trim()
                val inherited =
                    currentState.otherLayers.any { (scope, settings) ->
                        scope < currentState.activeScope &&
                            settings.keymap.profiles.keys
                                .any { it.equals(newName, ignoreCase = true) }
                    }
                if (!inherited) {
                    updateKeymap { if (activeProfile == intent.name) renameProfile(intent.name, newName) else this }
                }
            }

            is SettingsIntent.RemoveKeymapProfile -> {
                updateKeymap { removeProfile(intent.name) }
            }

            is SettingsIntent.CopyKeymapShortcuts -> {
                updateState { copyKeymapShortcuts(intent) }
            }

            is SettingsIntent.SetShortcut -> {
                updateKeymap { withShortcuts(intent.action, listOf(intent.spec) + intent.additional, intent.displaced) }
            }

            is SettingsIntent.UnassignShortcut -> {
                updateKeymap { unassign(intent.action) }
            }

            is SettingsIntent.ResetShortcut -> {
                updateKeymap { withShortcuts(intent.action, emptyList()) }
            }

            SettingsIntent.ResetAllShortcuts -> {
                updateKeymap { resetAllShortcuts() }
            }

            SettingsIntent.UndoKeymap -> {
                updateState { undoKeymap() }
            }

            SettingsIntent.RedoKeymap -> {
                updateState { redoKeymap() }
            }

            // Actions
            is SettingsIntent.Apply -> {
                handleApply()
            }

            is SettingsIntent.ApplyAndClose -> {
                handleApplyAndClose()
            }

            is SettingsIntent.Cancel -> {
                handleCancel()
            }

            is SettingsIntent.ResetToDefaults -> {
                handleResetToDefaults()
            }

            is SettingsIntent.ResetCategoryToDefaults -> {
                handleResetCategoryToDefaults(intent.category)
            }

            // Internal
            is SettingsIntent.LoadSettings -> {
                handleLoadSettings(intent.settings)
            }

            is SettingsIntent.LoadError -> {
                handleLoadError(intent.error)
            }
        }
    }

    private suspend fun handleShow() {
        updateState { copy(isVisible = true, isLoading = true) }
        loadScopeSettings(currentState.activeScope)
    }

    private fun handleHide() {
        probe?.cancel()
        activeEdits()?.let { history -> history.merge.value?.let { history.cancelMerge(it.id) } }
        updateState {
            copy(
                isVisible = false,
                keymapHistory = KeymapHistory(),
                editingMcpServer = null,
                mcpHistory = null,
                mcpEdits = null,
                mcpMerge = null,
                mcpUndoError = null,
                mcpRedoError = null,
                testingMcp = false,
                mcpCheck = null,
            )
        }
    }

    private fun handleSelectCategory(category: SettingsCategory) {
        updateState { copy(selectedCategory = category, selectedSubItem = null) }
        if (category == SettingsCategory.TOOLS) refreshMcp()
    }

    private fun handleSelectSubItem(intent: SettingsIntent.SelectSubItem) {
        updateState { copy(selectedCategory = intent.category ?: selectedCategory, selectedSubItem = intent.subItem) }
        if (currentState.selectedCategory == SettingsCategory.TOOLS) refreshMcp()
    }

    private suspend fun handleSetScope(scope: su.kidoz.jetaprog.settings.SettingsScope) {
        updateState {
            copy(
                activeScope = scope,
                keymapHistory = KeymapHistory(),
                editingMcpServer = null,
                // In-flight edits belong to the scope being edited; carrying them
                // into the other scope would save them to the wrong layer.
                pendingChanges = null,
                hasUnsavedChanges = false,
                isLoading = true,
            )
        }
        loadScopeSettings(scope)
    }

    private fun handleSearch(query: String) {
        updateState { copy(searchQuery = query) }
    }

    private fun handleClearSearch() {
        updateState { copy(searchQuery = "") }
    }

    private inline fun updateAppearance(
        field: SettingField,
        crossinline update: su.kidoz.jetaprog.settings.model.AppearanceSettings.() ->
        su.kidoz.jetaprog.settings.model.AppearanceSettings,
    ) {
        updateState {
            val currentSettings = pendingChanges ?: effectiveSettings
            val newAppearance = currentSettings.appearance.update()
            copy(
                pendingChanges = field.pin(currentSettings.copy(appearance = newAppearance)),
                hasUnsavedChanges = true,
            )
        }
    }

    private inline fun updateEditor(
        field: SettingField,
        crossinline update: su.kidoz.jetaprog.settings.model.EditorSettings.() ->
        su.kidoz.jetaprog.settings.model.EditorSettings,
    ) {
        updateState {
            val currentSettings = pendingChanges ?: effectiveSettings
            val newEditor = currentSettings.editor.update()
            copy(
                pendingChanges = field.pin(currentSettings.copy(editor = newEditor)),
                hasUnsavedChanges = true,
            )
        }
    }

    private inline fun updateLanguages(
        crossinline update: su.kidoz.jetaprog.settings.model.LanguagesSettings.() ->
        su.kidoz.jetaprog.settings.model.LanguagesSettings,
    ) {
        updateState {
            val currentSettings = pendingChanges ?: effectiveSettings
            val newLanguages = currentSettings.languages.update()
            copy(
                pendingChanges = currentSettings.copy(languages = newLanguages),
                hasUnsavedChanges = true,
            )
        }
    }

    private inline fun updateTools(
        crossinline update: su.kidoz.jetaprog.settings.model.ToolsSettings.() ->
        su.kidoz.jetaprog.settings.model.ToolsSettings,
    ) {
        updateState {
            val currentSettings = pendingChanges ?: effectiveSettings
            val newTools = currentSettings.tools.update()
            copy(
                pendingChanges = currentSettings.copy(tools = newTools),
                hasUnsavedChanges = true,
            )
        }
    }

    private inline fun updatePlugins(
        crossinline update: su.kidoz.jetaprog.settings.model.PluginsSettings.() ->
        su.kidoz.jetaprog.settings.model.PluginsSettings,
    ) {
        updateState {
            val currentSettings = pendingChanges ?: effectiveSettings
            val newPlugins = currentSettings.plugins.update()
            copy(
                pendingChanges = currentSettings.copy(plugins = newPlugins),
                hasUnsavedChanges = true,
            )
        }
    }

    private inline fun updateKeymap(
        crossinline update: su.kidoz.jetaprog.settings.model.KeymapSettings.() ->
        su.kidoz.jetaprog.settings.model.KeymapSettings,
    ) {
        updateState {
            editKeymap(effectiveSettings.keymap.update())
        }
    }

    private fun testMcp() {
        val server = embeddedServer() ?: return
        if (currentState.testingMcp || currentState.mcpHistory !== server.diagnostics.history) return
        updateState { copy(testingMcp = true, mcpCheck = null) }
        probe =
            viewModelScope.launch {
                val result = server.testConnection()
                updateState {
                    if (mcpHistory === server.diagnostics.history) {
                        copy(testingMcp = false, mcpCheck = result.takeIf { embeddedServer() === server })
                    } else {
                        this
                    }
                }
            }
    }

    private suspend fun applyMcpEdit(
        id: String,
        selection: Set<Int>?,
        redo: Boolean,
        resolution: SettingsIntent.ApplyMcpMerge? = null,
    ) {
        val edits = activeEdits() ?: return
        updateState { copy(applyingMcpEdit = true, mcpUndoError = null, mcpRedoError = null) }
        try {
            val error =
                withContext(Dispatchers.IO) {
                    when {
                        resolution != null -> {
                            edits.applyMerge(
                                resolution.id,
                                resolution.choices,
                                resolution.customResults,
                            )
                        }

                        redo -> {
                            edits.redo(id, selection)
                        }

                        else -> {
                            edits.undo(id, selection)
                        }
                    }
                }
            if (error != null && edits === activeEdits()) {
                updateState {
                    if (redo) copy(mcpRedoError = id to error) else copy(mcpUndoError = id to error)
                }
            }
        } finally {
            updateState { copy(applyingMcpEdit = false) }
        }
    }

    private fun activeEdits(): McpEditHistory? = editHistory()?.takeIf { it.history === currentState.mcpEdits }

    private fun refreshMcp() {
        val editLog = editHistory()
        val edits = editLog?.history
        val history = embeddedServer()?.takeIf { it.running }?.diagnostics?.history
        val active = connections()
        val entries = currentState.tools.mcpServers
        updateState {
            copy(
                mcpHistory = history,
                mcpEdits = edits,
                mcpMerge = editLog?.merge,
                mcpUndoError = mcpUndoError.takeIf { mcpEdits === edits },
                mcpRedoError = mcpRedoError.takeIf { mcpEdits === edits },
                testingMcp = testingMcp && mcpHistory === history,
                mcpCheck = mcpCheck.takeIf { mcpHistory === history },
                mcpEndpoint = endpointStatus(),
                hasMcpProject = active != null,
                retryMcpAvailable = active != null && shouldRetryMcp(),
                mcpStatus = entries.mapValues { (id, config) -> active?.status(id, config) ?: "Open a project" },
                trustedMcp = entries.filter { (id, config) -> active?.isTrusted(id, config) == true }.keys,
            )
        }
    }

    private fun handleAddMcpServer() {
        updateState {
            copy(
                editingMcpServer =
                    EditingMcpServer(
                        id = null,
                        isNew = true,
                        config =
                            McpServerConfig(
                                name = "New Server",
                                command = "",
                            ),
                    ),
            )
        }
    }

    private fun handleEditMcpServer(id: String) {
        val server = currentState.effectiveSettings.tools.mcpServers[id] ?: return
        updateState {
            copy(
                editingMcpServer =
                    EditingMcpServer(
                        id = id,
                        isNew = false,
                        config = server,
                    ),
            )
        }
    }

    private fun handleUpdateEditingMcpServer(config: McpServerConfig) {
        updateState {
            copy(editingMcpServer = editingMcpServer?.copy(config = config))
        }
    }

    private fun handleSaveEditingMcpServer() {
        val editing = currentState.editingMcpServer ?: return
        if (editing.config.issue() != null) return
        val id = editing.id ?: generateServerId(editing.config.name)
        if (currentState.effectiveSettings.tools.mcpServers.any { (key, entry) ->
                key != id && entry.name.equals(editing.config.name, true)
            }
        ) {
            return
        }

        updateTools {
            copy(mcpServers = mcpServers + (id to editing.config))
        }

        updateState { copy(editingMcpServer = null) }
    }

    private fun handleCancelEditingMcpServer() {
        updateState { copy(editingMcpServer = null) }
    }

    private fun handleRemoveMcpServer(id: String) {
        updateTools {
            copy(mcpServers = mcpServers - id)
        }
    }

    private fun handleToggleMcpServer(
        id: String,
        enabled: Boolean,
    ) {
        updateTools {
            val server = mcpServers[id] ?: return@updateTools this
            copy(mcpServers = mcpServers + (id to server.copy(enabled = enabled)))
        }
    }

    private fun handleTogglePlugin(
        pluginId: String,
        enabled: Boolean,
    ) {
        updatePlugins {
            val newDisabled =
                if (enabled) {
                    disabledPlugins - pluginId
                } else {
                    disabledPlugins + pluginId
                }
            copy(disabledPlugins = newDisabled)
        }
    }

    private suspend fun handleApply() {
        val pending = currentState.pendingChanges ?: return
        if (currentState.activeScope == SettingsScope.USER) {
            pending.tools.terminal.issue()?.let {
                emitEffect(SettingsEffect.ShowError("Tools → Terminal — $it"))
                return
            }
        }
        if (currentState.activeScope == SettingsScope.USER && !pending.languages.dotNet.validPaths()) {
            emitEffect(
                SettingsEffect.ShowError("Use absolute paths or clear the fields in Languages & Frameworks → .NET."),
            )
            return
        }

        updateState { copy(isLoading = true) }

        val baseline = currentState.savedSettings
        settingsService
            .updateSettings(currentState.activeScope) {
                check(this == baseline) { "Settings changed on disk. Reopen Settings before applying your changes." }
                pending
            }.onSuccess {
                currentState.tools.mcpServers.forEach { (id, config) ->
                    if (pending.tools.mcpServers[id] != config) connections()?.approve(id, config, false)
                }
                updateState {
                    copy(
                        appearance = pending.appearance,
                        editor = pending.editor,
                        languages = pending.languages,
                        tools = pending.tools,
                        plugins = pending.plugins,
                        performance = pending.performance,
                        keymap = pending.keymap,
                        keymapHistory = KeymapHistory(),
                        explicitDefaults = pending.explicitDefaults,
                        pendingChanges = null,
                        hasUnsavedChanges = false,
                        isLoading = false,
                    )
                }
                refreshMcp()
                emitEffect(SettingsEffect.SettingsSaved)
                emitEffect(SettingsEffect.ShowSuccess("Settings saved"))
            }.onFailure { error ->
                updateState { copy(isLoading = false) }
                emitEffect(SettingsEffect.ShowError("Failed to save settings: ${error.message}"))
            }
    }

    private suspend fun handleApplyAndClose() {
        handleApply()
        if (!currentState.hasUnsavedChanges) {
            handleHide()
            emitEffect(SettingsEffect.CloseDialog)
        }
    }

    private suspend fun handleCancel() {
        updateState {
            copy(
                pendingChanges = null,
                hasUnsavedChanges = false,
            )
        }
        handleHide()
        emitEffect(SettingsEffect.CloseDialog)
    }

    private suspend fun handleResetToDefaults() {
        settingsService
            .resetToDefaults(currentState.activeScope, null)
            .onSuccess {
                loadScopeSettings(currentState.activeScope)
                emitEffect(SettingsEffect.ShowSuccess("Settings reset to defaults"))
            }.onFailure { error ->
                emitEffect(SettingsEffect.ShowError("Failed to reset settings: ${error.message}"))
            }
    }

    private suspend fun handleResetCategoryToDefaults(category: SettingsCategory) {
        settingsService
            .resetToDefaults(currentState.activeScope, category)
            .onSuccess {
                loadScopeSettings(currentState.activeScope)
                emitEffect(SettingsEffect.ShowSuccess("${category.displayName} settings reset to defaults"))
            }.onFailure { error ->
                emitEffect(SettingsEffect.ShowError("Failed to reset settings: ${error.message}"))
            }
    }

    private fun handleLoadSettings(settings: AllSettings) {
        updateState {
            copy(
                appearance = settings.appearance,
                editor = settings.editor,
                languages = settings.languages,
                tools = settings.tools,
                plugins = settings.plugins,
                performance = settings.performance,
                keymap = settings.keymap,
                keymapHistory = KeymapHistory(),
                explicitDefaults = settings.explicitDefaults,
                pendingChanges = null,
                hasUnsavedChanges = false,
                isLoading = false,
            )
        }
    }

    private suspend fun handleLoadError(error: String) {
        updateState { copy(isLoading = false) }
        emitEffect(SettingsEffect.ShowError(error))
    }

    /**
     * Loads the raw stored values of [scope] (falling back to defaults) into the form.
     *
     * Raw — not resolved — values are the correct edit surface: resolved settings
     * mix in other scopes, and saving them would copy those overrides into this one.
     */
    private suspend fun loadScopeSettings(scope: su.kidoz.jetaprog.settings.SettingsScope) {
        val raw = settingsService.getRawSettings(scope) ?: AllSettings.DEFAULT
        // Finish the load before a subsequent intent can edit the newly selected scope.
        val others =
            SettingsScope.entries.filter { it != scope }.associateWith {
                settingsService.getRawSettings(it) ?: AllSettings.DEFAULT
            }
        updateState { copy(otherLayers = others) }
        handleLoadSettings(raw)
        refreshMcp()
    }

    private fun generateServerId(name: String): String {
        val base =
            name
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
        val existing = currentState.effectiveSettings.tools.mcpServers.keys
        var id = base
        var counter = 1
        while (id in existing) {
            id = "$base-$counter"
            counter++
        }
        return id
    }
}
