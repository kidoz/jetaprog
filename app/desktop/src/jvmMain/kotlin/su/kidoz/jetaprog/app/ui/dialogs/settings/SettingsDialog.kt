package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.LocalSettingTarget
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.AppearancePanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.EditorPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.LanguagesPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.PluginsPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.ToolsPanel
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.Elevation
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope

/**
 * Main Settings dialog composable.
 */
@Composable
public fun SettingsDialog(
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
    effectiveShortcuts: Map<String, KeyboardShortcut> = DefaultKeymap.shortcuts,
) {
    DialogOverlay(
        isVisible = state.isVisible,
        onDismiss = { onIntent(SettingsIntent.Cancel) },
        modifier = modifier,
    ) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .width(Dimensions.dialogSettingsWidth.dp)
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
                    onClearSearch = { onIntent(SettingsIntent.ClearSearch) },
                    onScopeChange = { onIntent(SettingsIntent.SetScope(it)) },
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
                                    .width(Dimensions.dialogSettingsNavWidth.dp)
                                    .fillMaxHeight()
                                    .background(LocalIntelliJColors.current.backgroundDarker),
                        )
                    }

                    VerticalDivider(color = LocalIntelliJColors.current.border)

                    // Right: Settings panel
                    if (!narrow || !showCategories) {
                        CompositionLocalProvider(LocalSettingTarget provides state.selectedSubItem) {
                            key(state.selectedCategory, state.selectedSubItem) {
                                SettingsPanel(
                                    state = state,
                                    onIntent = onIntent,
                                    panelShortcuts = effectiveShortcuts,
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
                    onResetToDefaults = { onIntent(SettingsIntent.ResetToDefaults) },
                    onCancel = { onIntent(SettingsIntent.Cancel) },
                    onApply = { onIntent(SettingsIntent.Apply) },
                    onOk = { onIntent(SettingsIntent.ApplyAndClose) },
                )
            }
        }
    }
}

@Composable
private fun SettingsHeader(
    onCategories: (() -> Unit)?,
    searchQuery: String,
    activeScope: SettingsScope,
    onSearchChange: (String) -> Unit,
    onOpenMatch: () -> Unit,
    onClearSearch: () -> Unit,
    onScopeChange: (SettingsScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = onCategories != null
    val searchWidth = if (compact) Dimensions.toolbarBranchWidth else Dimensions.searchEverywhereWidth
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (compact) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = Spacing.md.dp, vertical = if (compact) Spacing.xs.dp else Spacing.md.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onCategories != null) {
            IntelliJButton("Categories", onClick = onCategories, modifier = Modifier.padding(end = Spacing.sm.dp))
        } else {
            Text(
                text = "Settings",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 16.sp,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onCategories == null) ScopeSelector(activeScope, onScopeChange)

            // Search field with a clear affordance once a query is typed
            Box {
                IntelliJTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = if (onCategories == null) "Search settings..." else "Search",
                    inputModifier =
                        Modifier.onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown || searchQuery.isBlank()) {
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
                    modifier = Modifier.width(searchWidth.dp),
                )
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear search",
                        tint = LocalIntelliJColors.current.textMuted,
                        modifier =
                            Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = Spacing.sm.dp)
                                .size(Dimensions.iconSm.dp)
                                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                                .clickable(onClick = onClearSearch),
                    )
                }
            }
            if (onCategories != null) ScopeSelector(activeScope, onScopeChange)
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
            val isSelected = scope == activeScope
            val interactionSource = remember { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            val background =
                when {
                    isSelected -> LocalIntelliJColors.current.accent
                    isHovered -> LocalIntelliJColors.current.surfaceHover
                    else -> LocalIntelliJColors.current.backgroundDarker
                }
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                        .background(background)
                        .hoverable(interactionSource)
                        .clickable { onScopeChange(scope) }
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            ) {
                Text(
                    text =
                        if (scope.name ==
                            "IDE"
                        ) {
                            "IDE"
                        } else {
                            scope.name.lowercase().replaceFirstChar { it.uppercase() }
                        },
                    color =
                        if (isSelected) {
                            LocalIntelliJColors.current.textInverse
                        } else {
                            LocalIntelliJColors.current.textSecondary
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
    panelShortcuts: Map<String, KeyboardShortcut>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .background(LocalIntelliJColors.current.toolWindowBackground)
                .padding(Spacing.lg.dp),
    ) {
        when (state.selectedCategory) {
            SettingsCategory.APPEARANCE -> {
                AppearancePanel(
                    settings = state.effectiveSettings.appearance,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.EDITOR -> {
                EditorPanel(
                    settings = state.effectiveSettings.editor,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.LANGUAGES -> {
                LanguagesPanel(
                    settings = state.effectiveSettings.languages,
                    selectedSubItem = state.selectedSubItem,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.TOOLS -> {
                ToolsPanel(
                    settings = state.effectiveSettings.tools,
                    editingServer = state.editingMcpServer,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.PLUGINS -> {
                PluginsPanel(
                    settings = state.effectiveSettings.plugins,
                    onIntent = onIntent,
                )
            }

            SettingsCategory.KEYMAP -> {
                KeymapPanel(
                    settings = state.effectiveSettings.keymap,
                    shortcuts = panelShortcuts,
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
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (narrow) Modifier.horizontalScroll(rememberScrollState(), reverseScrolling = true) else Modifier,
                ).padding(horizontal = Spacing.md.dp, vertical = if (narrow) Spacing.xs.dp else Spacing.md.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (narrow && onResetScale != null) {
            IntelliJButton(text = "100%", onClick = onResetScale)
        }
        if (!narrow || onResetScale == null) {
            IntelliJButton(
                text = "Reset to Defaults",
                onClick = onResetToDefaults,
                style = ButtonStyle.SECONDARY,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJButton(
                text = "Cancel",
                onClick = onCancel,
                style = ButtonStyle.SECONDARY,
            )
            if (!narrow) {
                IntelliJButton(
                    text = "Apply",
                    onClick = onApply,
                    style = ButtonStyle.SECONDARY,
                    enabled = hasUnsavedChanges,
                )
            }
            IntelliJButton(
                text = "OK",
                onClick = onOk,
                style = ButtonStyle.PRIMARY,
            )
        }
    }
}
