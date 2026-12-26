package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.Flow
import su.kidoz.jetaprog.app.plugin.PluginReport
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.LocalSettingLayers
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.LocalSettingTarget
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingLayers
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.AppearancePanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.DotNetSettingsPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.EditorPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.LanguagesPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.PerformancePanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.PluginsPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.TerminalSettingsPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.ToolsPanel
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.Elevation
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.KeymapSettings

// A focused panel with its own Find command takes precedence over Settings search.
internal val LocalPanelFindFocus = staticCompositionLocalOf<MutableState<Boolean>?> { null }

/**
 * Main Settings dialog composable.
 */
@Composable
public fun SettingsDialog(
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
    pluginReports: Flow<PluginReport>? = null,
    automation: (@Composable () -> Unit)? = null,
    javaSettings: (@Composable () -> Unit)? = null,
) {
    if (!state.isVisible) return
    var pendingAction by remember { mutableStateOf<SettingsIntent?>(null) }

    fun request(action: SettingsIntent) {
        if (state.isLoading) return
        if (state.hasUnsavedChanges || action == SettingsIntent.ResetToDefaults) {
            pendingAction = action
        } else {
            onIntent(action)
        }
    }
    DialogOverlay(
        isVisible = state.isVisible,
        onDismiss = { request(SettingsIntent.Cancel) },
        modifier = modifier,
    ) {
        val search = remember { FocusRequester() }
        val panelFindFocus = remember { mutableStateOf(false) }
        BoxWithConstraints(
            modifier =
                Modifier
                    .onPreviewKeyEvent { event ->
                        if (!panelFindFocus.value && event.type == KeyEventType.KeyDown && event.key == Key.F &&
                            (event.isCtrlPressed || event.isMetaPressed)
                        ) {
                            search.requestFocus()
                            true
                        } else {
                            false
                        }
                    }.width(Dimensions.dialogSettingsWidth.dp)
                    .height(Dimensions.dialogSettingsHeight.dp)
                    .shadow(
                        Elevation.dialog.dp,
                        RoundedCornerShape(Dimensions.cornerRadiusLarge.dp),
                    ).clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                    .background(LocalIntelliJColors.current.toolWindowBackground),
        ) {
            val narrow = maxWidth < Dimensions.settingsTreeBreakpoint.dp
            var showCategories by remember(narrow) { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                SettingsHeader(
                    search = search,
                    onCategories = if (narrow) ({ showCategories = !showCategories }) else null,
                    searchQuery = state.searchQuery,
                    activeScope = state.activeScope,
                    onSearchChange = {
                        if (narrow) showCategories = it.isNotBlank()
                        onIntent(SettingsIntent.Search(it))
                    },
                    onOpenMatch = {
                        firstSettingMatch(state.searchQuery)?.let {
                            onIntent(it)
                            showCategories = false
                        }
                    },
                    onClearSearch = {
                        showCategories = false
                        onIntent(SettingsIntent.ClearSearch)
                        search.requestFocus()
                    },
                    onScopeChange = { if (it != state.activeScope) request(SettingsIntent.SetScope(it)) },
                )

                HorizontalDivider(color = LocalIntelliJColors.current.border)

                // Main content
                Row(modifier = Modifier.weight(1f)) {
                    // Left: Navigation tree
                    if (!narrow || showCategories) {
                        SettingsTree(
                            selectedCategory = state.selectedCategory,
                            selectedSubItem = state.selectedSubItem,
                            onSelectCategory = {
                                onIntent(SettingsIntent.SelectCategory(it))
                                showCategories = false
                            },
                            onSelectSubItem = { category, item ->
                                onIntent(SettingsIntent.SelectSubItem(item, category))
                                showCategories = false
                            },
                            searchQuery = state.searchQuery,
                            modifier =
                                Modifier
                                    .then(
                                        if (narrow) {
                                            Modifier.fillMaxWidth()
                                        } else {
                                            Modifier.width(
                                                Dimensions.dialogSettingsNavWidth.dp,
                                            )
                                        },
                                    ).fillMaxHeight()
                                    .background(LocalIntelliJColors.current.backgroundDarker),
                        )
                    }

                    if (!narrow) VerticalDivider(color = LocalIntelliJColors.current.border)

                    // Right: Settings panel
                    if (!narrow || !showCategories) {
                        CompositionLocalProvider(
                            LocalPanelFindFocus provides panelFindFocus,
                            LocalSettingTarget provides state.selectedSubItem,
                            LocalSettingLayers provides SettingLayers(state, onIntent),
                        ) {
                            key(state.activeScope, state.selectedCategory, state.selectedSubItem) {
                                SettingsPanel(
                                    state = state,
                                    onIntent = onIntent,
                                    javaSettings = javaSettings,
                                    automation = automation,
                                    pluginReports = pluginReports,
                                    modifier =
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = LocalIntelliJColors.current.border)

                // Footer
                SettingsFooter(
                    narrow = narrow,
                    onResetScale =
                        if (state.effectiveSettings.appearance.uiScale != 1f) {
                            { onIntent(SettingsIntent.SetUiScale(1f)) }
                        } else {
                            null
                        },
                    hasUnsavedChanges = state.hasUnsavedChanges,
                    onResetToDefaults = { request(SettingsIntent.ResetToDefaults) },
                    onCancel = { request(SettingsIntent.Cancel) },
                    onApply = { onIntent(SettingsIntent.Apply) },
                    onOk = { onIntent(SettingsIntent.ApplyAndClose) },
                )
            }
        }
    }

    pendingAction?.let { action ->
        val scope = state.activeScope.label
        val reset = action == SettingsIntent.ResetToDefaults
        ConfirmationDialog(
            title = if (reset) "Reset $scope settings?" else "Discard changes to $scope settings?",
            message =
                when (action) {
                    SettingsIntent.ResetToDefaults -> {
                        "This immediately removes saved $scope settings and any pending edits. Other scopes stay unchanged."
                    }

                    is SettingsIntent.SetScope -> {
                        "Switching to ${action.scope.label} will discard your edits. Cancel to review or apply them first."
                    }

                    else -> {
                        "Your edits will be lost if you close Settings without saving."
                    }
                },
            confirmLabel = if (reset) "Reset" else "Discard",
            onConfirm = {
                pendingAction = null
                onIntent(action)
            },
            onDismiss = { pendingAction = null },
            alternateLabel = if (action == SettingsIntent.Cancel) "Save" else null,
            onAlternate = {
                pendingAction = null
                onIntent(SettingsIntent.ApplyAndClose)
            },
        )
    }
}

internal val SettingsScope.label: String
    get() = if (this == SettingsScope.IDE) "IDE" else name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
private fun SettingsHeader(
    search: FocusRequester,
    onCategories: (() -> Unit)?,
    searchQuery: String,
    activeScope: SettingsScope,
    onSearchChange: (String) -> Unit,
    onOpenMatch: () -> Unit,
    onClearSearch: () -> Unit,
    onScopeChange: (SettingsScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(search) { search.requestFocus() }
    val compact = onCategories != null
    Row(
        modifier =
            modifier.fillMaxWidth().padding(
                horizontal = if (compact) Spacing.sm.dp else Spacing.md.dp,
                vertical = if (compact) Spacing.xs.dp else Spacing.md.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onCategories != null) {
            ToolWindowButton(Icons.AutoMirrored.Filled.List, onCategories, "Categories")
        } else {
            Text(
                text = "Settings",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 16.sp,
                modifier = Modifier.weight(1f),
            )
            ScopeSelector(activeScope, onScopeChange)
        }

        IntelliJTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = if (compact) "Search" else "Search settings…",
            inputModifier =
                Modifier
                    .focusRequester(search)
                    .semantics { contentDescription = "Search settings" }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || searchQuery.isEmpty()) {
                            false
                        } else {
                            when (event.key) {
                                Key.Enter -> {
                                    onOpenMatch()
                                    true
                                }

                                Key.Escape -> {
                                    onClearSearch()
                                    true
                                }

                                else -> {
                                    false
                                }
                            }
                        }
                    },
            modifier = if (compact) Modifier.weight(1f) else Modifier.width(Dimensions.searchEverywhereWidth.dp),
            trailingContent = {
                if (searchQuery.isNotEmpty()) ToolWindowButton(Icons.Default.Close, onClearSearch, "Clear search")
            },
        )
        if (compact) {
            IntelliJDropdown(
                selectedItem = activeScope,
                items = SettingsScope.entries,
                onItemSelected = onScopeChange,
                accessibleLabel = "Settings scope",
                itemToString = { it.label },
                modifier = Modifier.width(Dimensions.settingsScopeWidth.dp),
            )
        }
    }
}

@Composable
private fun ScopeSelector(
    activeScope: SettingsScope,
    onScopeChange: (SettingsScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .background(LocalIntelliJColors.current.backgroundDarker),
        horizontalArrangement = Arrangement.Center,
    ) {
        SettingsScope.entries.forEach { scope ->
            val colors = LocalIntelliJColors.current
            val isSelected = scope == activeScope
            val interactionSource = remember { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            val background =
                when {
                    isSelected -> colors.accent
                    isHovered -> colors.surfaceHover
                    else -> colors.backgroundDarker
                }
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                        .background(background)
                        .hoverable(interactionSource)
                        .focusOutline(
                            color = if (isSelected) colors.buttonPrimaryForeground else colors.inputBorderFocused,
                            shape = RoundedCornerShape(Dimensions.cornerRadius.dp),
                        ).semantics { selected = isSelected }
                        .clickable { onScopeChange(scope) }
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            ) {
                Text(
                    text = scope.label,
                    color =
                        if (isSelected) {
                            colors.textInverse
                        } else {
                            colors.textSecondary
                        },
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = Spacing.xs.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingsPanel(
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
    automation: (@Composable () -> Unit)?,
    javaSettings: (@Composable () -> Unit)?,
    pluginReports: Flow<PluginReport>?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .background(LocalIntelliJColors.current.toolWindowBackground)
                .padding(horizontal = Spacing.lg.dp, vertical = Spacing.xs.dp),
    ) {
        when (state.selectedCategory) {
            SettingsCategory.APPEARANCE -> {
                AppearancePanel(
                    settings = (LocalSettingLayers.current?.shown ?: state.effectiveSettings).appearance,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.EDITOR -> {
                EditorPanel(
                    settings = (LocalSettingLayers.current?.shown ?: state.effectiveSettings).editor,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.LANGUAGES -> {
                if (state.selectedSubItem == ".NET") {
                    if (state.isLoading) {
                        Text("Loading .NET settings…", color = LocalIntelliJColors.current.textSecondary)
                    } else if (state.activeScope == SettingsScope.USER) {
                        DotNetSettingsPanel(state.languages.dotNet, state.effectiveSettings.languages.dotNet, onIntent)
                    } else {
                        Text(
                            "Switch to User settings to configure local .NET executables.",
                            color = LocalIntelliJColors.current.textSecondary,
                        )
                    }
                } else if (state.selectedSubItem == "Java") {
                    if (javaSettings != null) {
                        javaSettings()
                    } else {
                        Text(
                            "Open a project to inspect Java levels.",
                            color = LocalIntelliJColors.current.textSecondary,
                        )
                    }
                } else {
                    LanguagesPanel(
                        settings = state.effectiveSettings.languages,
                        selectedSubItem = state.selectedSubItem,
                        onIntent = onIntent,
                    )
                }
            }

            SettingsCategory.TOOLS -> {
                if (state.selectedSubItem == "Automation") {
                    if (automation != null) {
                        automation()
                    } else {
                        Text(
                            "Open a project to manage its templates.",
                            color = LocalIntelliJColors.current.textSecondary,
                        )
                    }
                } else if (state.selectedSubItem == "Terminal") {
                    if (state.activeScope == SettingsScope.USER) {
                        TerminalSettingsPanel(state.effectiveSettings.tools.terminal, onIntent)
                    } else {
                        Text(
                            "Switch to User settings to configure terminal profiles on this computer.",
                            color = LocalIntelliJColors.current.textSecondary,
                        )
                    }
                } else {
                    ToolsPanel(
                        settings = state.effectiveSettings.tools,
                        editingServer = state.editingMcpServer,
                        state = state,
                        onIntent = onIntent,
                    )
                }
            }

            SettingsCategory.PERFORMANCE -> {
                PerformancePanel(
                    settings = (LocalSettingLayers.current?.shown ?: state.effectiveSettings).performance.normalized(),
                    onIntent = onIntent,
                )
            }

            SettingsCategory.PLUGINS -> {
                PluginsPanel(
                    reports = pluginReports,
                    settings = state.effectiveSettings.plugins,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.KEYMAP -> {
                KeymapPanel(
                    settings = state.effectiveSettings.keymap,
                    canUndo = !state.isLoading && state.keymapHistory.canUndo,
                    canRedo = !state.isLoading && state.keymapHistory.canRedo,
                    parent = LocalSettingLayers.current?.parentKeymap ?: KeymapSettings.DEFAULT,
                    scope = state.activeScope,
                    onIntent = onIntent,
                )
            }
        }
    }
}

@Composable
private fun SettingsFooter(
    narrow: Boolean,
    hasUnsavedChanges: Boolean,
    onResetToDefaults: () -> Unit,
    onResetScale: (() -> Unit)?,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    onOk: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gap = if (narrow) Spacing.xs.dp else Spacing.sm.dp
    Row(
        modifier = modifier.fillMaxWidth().padding(if (narrow) Spacing.xs.dp else Spacing.md.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (narrow) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolWindowButton(Icons.Default.RestartAlt, onResetToDefaults, "Reset to Defaults")
                if (onResetScale != null) IntelliJButton(text = "100%", onClick = onResetScale)
            }
        } else {
            IntelliJButton(text = "Reset to Defaults", onClick = onResetToDefaults)
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            IntelliJButton(
                text = "Cancel",
                onClick = onCancel,
                style = ButtonStyle.SECONDARY,
            )
            IntelliJButton(
                text = "Apply",
                onClick = onApply,
                style = ButtonStyle.SECONDARY,
                enabled = hasUnsavedChanges,
            )
            IntelliJButton(
                text = "OK",
                onClick = onOk,
                style = ButtonStyle.PRIMARY,
            )
        }
    }
}
