package su.kidoz.jetaprog.app.ui.dialogs.configuration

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import su.kidoz.jetaprog.app.nameProblem
import su.kidoz.jetaprog.app.pathProblem
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.validationProblem
import su.kidoz.jetaprog.configuration.CargoProfileType
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.DotNetConfigurationType
import su.kidoz.jetaprog.configuration.GoDebugMode
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.JavaCommand
import su.kidoz.jetaprog.configuration.NodePackageManager
import su.kidoz.jetaprog.configuration.PoetryCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.UvCommand
import su.kidoz.jetaprog.configuration.execution.cargoProblem
import su.kidoz.jetaprog.configuration.pythonProblem
import su.kidoz.jetaprog.configuration.tomcatProblem

/**
 * Dialog for editing run configurations.
 *
 * Similar to IntelliJ IDEA's Run/Debug Configurations dialog.
 */
@Composable
public fun RunConfigurationDialog(
    state: ConfigurationState,
    onSave: (RunConfiguration, closeAfterSave: Boolean) -> Unit,
    onDelete: (ConfigurationId) -> Unit,
    onDuplicate: (ConfigurationId) -> Unit,
    onSelect: (ConfigurationId) -> Unit,
    onCreateNew: (ConfigurationType) -> Unit,
    onCreateRecommended: () -> Unit,
    workspaceSelector: @Composable () -> Unit = {},
    onClose: () -> Unit,
) {
    if (!state.isDialogOpen) return

    var editingConfig by remember(state.editingConfiguration?.id) {
        mutableStateOf(state.editingConfiguration)
    }

    val saved = state.configurations.find { it.id == editingConfig?.id }
    val modified = editingConfig != state.editingConfiguration
    val nameError = editingConfig?.nameProblem(state.configurations)
    val valid = editingConfig != null && nameError == null && editingConfig?.validationProblem == null
    val canApply = valid && editingConfig != saved
    var discardAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var deleteTarget by remember { mutableStateOf<RunConfiguration?>(null) }

    fun leaveEditor(action: () -> Unit) {
        if (modified) discardAction = action else action()
    }

    fun save(close: Boolean) {
        val draft = editingConfig ?: return
        if (!valid) return
        if (canApply) {
            onSave(draft, close)
        } else if (close) {
            onClose()
        }
    }

    Dialog(
        onDismissRequest = { leaveEditor(onClose) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.S &&
                            (event.isCtrlPressed || event.isMetaPressed)
                        ) {
                            save(close = false)
                            true
                        } else {
                            false
                        }
                    }.size(Dimensions.configurationWidth.dp, Dimensions.configurationHeight.dp)
                    .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                    .background(LocalIntelliJColors.current.background),
        ) {
            val narrow = maxWidth < Dimensions.configurationSplitWidth.dp
            val split = !narrow && (state.configurations.isNotEmpty() || editingConfig != null)
            var listOpen by remember(narrow, editingConfig?.id) { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxSize()) {
                DialogHeader(
                    onClose = { leaveEditor(onClose) },
                    onToggle = if (narrow && state.configurations.isNotEmpty()) ({ listOpen = !listOpen }) else null,
                    showingList = listOpen,
                    hasSelection = editingConfig != null,
                )

                HorizontalDivider(color = LocalIntelliJColors.current.border)

                workspaceSelector()

                // Main content
                Row(modifier = Modifier.weight(1f)) {
                    if (split || listOpen) {
                        ConfigurationListPanel(
                            configurations = state.configurations,
                            selectedId = saved?.id,
                            showingChooser = editingConfig == null && !listOpen,
                            onSelect = { id ->
                                if (id == saved?.id) {
                                    listOpen = false
                                } else {
                                    leaveEditor { onSelect(id) }
                                }
                            },
                            onDelete = { deleteTarget = saved },
                            onDuplicate = { id -> leaveEditor { onDuplicate(id) } },
                            onCreateNew = { type -> leaveEditor { onCreateNew(type) } },
                            onCreateRecommended = { leaveEditor(onCreateRecommended) },
                            modifier =
                                if (narrow) {
                                    Modifier.fillMaxSize()
                                } else {
                                    Modifier.width(Dimensions.configurationListWidth.dp).fillMaxHeight()
                                },
                        )
                    }

                    if (split) {
                        Box(
                            modifier =
                                Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(LocalIntelliJColors.current.border),
                        )
                    }
                    if (!narrow || !listOpen) {
                        key(editingConfig?.id) {
                            ConfigurationEditorPanel(
                                configuration = editingConfig,
                                configurations = state.configurations,
                                poetryPlugins = state.poetryPlugins,
                                nameError = nameError,
                                onRecommended = onCreateRecommended,
                                onCreateNew = onCreateNew,
                                onConfigurationChange = { editingConfig = it },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }

                HorizontalDivider(color = LocalIntelliJColors.current.border)

                (state.dialogError ?: editingConfig?.settings?.tomcatProblem())?.let { message ->
                    Text(
                        text = message,
                        color = LocalIntelliJColors.current.error,
                        fontSize = 12.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                    )
                }
                DialogFooter(
                    onCancel = { leaveEditor(onClose) },
                    onApply = { save(close = false) },
                    onOk = { save(close = true) },
                    canApply = canApply,
                    canAccept = valid,
                    status =
                        when {
                            editingConfig == null -> null
                            saved == null -> "New configuration"
                            modified -> "Unsaved changes"
                            else -> null
                        },
                )
            }
        }

        discardAction?.let { action ->
            ConfirmationDialog(
                title = "Discard configuration changes?",
                message = "You will lose your edits. Cancel to keep editing or apply them first.",
                confirmLabel = "Discard",
                onConfirm = {
                    discardAction = null
                    action()
                },
                onDismiss = { discardAction = null },
            )
        }
        deleteTarget?.let { target ->
            ConfirmationDialog(
                title = "Delete configuration?",
                message = "“${target.name}” and any unsaved edits will be removed from this project.",
                confirmLabel = "Delete",
                onConfirm = {
                    deleteTarget = null
                    onDelete(target.id)
                },
                onDismiss = { deleteTarget = null },
            )
        }
    }
}

@Composable
private fun DialogHeader(
    onClose: () -> Unit,
    onToggle: (() -> Unit)?,
    showingList: Boolean,
    hasSelection: Boolean,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(LocalIntelliJColors.current.toolWindowHeader)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onToggle != null) {
            val label =
                when {
                    !showingList -> "Configurations…"
                    hasSelection -> "Edit configuration"
                    else -> "New configuration…"
                }
            IntelliJButton(label, onToggle)
        } else {
            Text(
                text = "Run/Debug Configurations",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(modifier = Modifier.weight(1f))

        ToolWindowButton(Icons.Default.Close, onClose, "Close")
    }
}

@Composable
private fun ConfigurationListPanel(
    configurations: List<RunConfiguration>,
    selectedId: ConfigurationId?,
    showingChooser: Boolean,
    onSelect: (ConfigurationId) -> Unit,
    onDelete: (ConfigurationId) -> Unit,
    onDuplicate: (ConfigurationId) -> Unit,
    onCreateNew: (ConfigurationType) -> Unit,
    onCreateRecommended: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.background(LocalIntelliJColors.current.toolWindowBackground)) {
        var addMenuExpanded by remember { mutableStateOf(false) }
        var addMenuAnchorPx by remember { mutableStateOf(0) }

        if (showingChooser) {
            Text(
                text = "Saved configurations",
                fontSize = 12.sp,
                color = LocalIntelliJColors.current.textSecondary,
                modifier = Modifier.padding(Spacing.sm.dp),
            )
        } else {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .padding(horizontal = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
            ) {
                Box(
                    modifier = Modifier.onSizeChanged { addMenuAnchorPx = it.height },
                ) {
                    ToolWindowButton(
                        icon = Icons.Default.Add,
                        contentDescription = "Add configuration",
                        onClick = { addMenuExpanded = true },
                    )
                    PopupChromeMenu(
                        expanded = addMenuExpanded,
                        onDismissRequest = { addMenuExpanded = false },
                        modifier = Modifier.width(Dimensions.configurationListWidth.dp),
                        offsetY = addMenuAnchorPx,
                    ) {
                        ConfigurationTypeChooser(
                            onCreate = { type ->
                                addMenuExpanded = false
                                onCreateNew(type)
                            },
                            onRecommended = {
                                addMenuExpanded = false
                                onCreateRecommended()
                            },
                            modifier = Modifier.heightIn(max = Dimensions.popupListMaxHeight.dp).padding(Spacing.xs.dp),
                        )
                    }
                }

                ToolWindowButton(
                    icon = Icons.Default.Delete,
                    contentDescription = "Delete configuration",
                    enabled = selectedId != null,
                    onClick = { selectedId?.let { onDelete(it) } },
                )
                ToolWindowButton(
                    icon = Icons.Default.ContentCopy,
                    contentDescription = "Duplicate configuration",
                    enabled = selectedId != null,
                    onClick = { selectedId?.let { onDuplicate(it) } },
                )
            }
        }

        HorizontalDivider(color = LocalIntelliJColors.current.border)

        // Configuration list
        LazyColumn(modifier = Modifier.weight(1f)) {
            val byType = configurations.groupBy { it.type }

            byType.forEach { (type, configs) ->
                // Type header
                item {
                    ConfigurationTypeHeader(type = type)
                }

                configs.groupBy { it.folderName }.forEach { (folder, members) ->
                    if (folder != null) {
                        item {
                            Text(
                                folder,
                                color = LocalIntelliJColors.current.textSecondary,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                    items(members) { config ->
                        ConfigurationListItem(
                            configuration = config,
                            isSelected = config.id == selectedId,
                            onClick = { onSelect(config.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigurationTypeHeader(type: ConfigurationType) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = type.toIcon(),
            contentDescription = null,
            tint = LocalIntelliJColors.current.textMuted,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(Spacing.xs.dp))
        Text(
            text = type.displayName + if (type.unavailableReason != null) " (unavailable)" else "",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ConfigurationListItem(
    configuration: RunConfiguration,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    when {
                        isSelected -> LocalIntelliJColors.current.selectionBackground
                        isHovered -> LocalIntelliJColors.current.buttonBackgroundHover
                        else -> LocalIntelliJColors.current.toolWindowBackground
                    },
                ).hoverable(interactionSource)
                .focusOutline()
                .semantics { selected = isSelected }
                .clickable(onClick = onClick)
                .padding(start = Spacing.lg.dp, end = Spacing.sm.dp, top = Spacing.xs.dp, bottom = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = configuration.name,
            color =
                if (configuration.isTemporary) {
                    LocalIntelliJColors.current.textSecondary
                } else {
                    LocalIntelliJColors.current.textPrimary
                },
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConfigurationTypeChooser(
    onCreate: (ConfigurationType) -> Unit,
    onRecommended: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    val types = configurationCreationTypes.filter { it.displayName.contains(query.trim(), ignoreCase = true) }
    var index by remember(query) { mutableStateOf(0) }
    val search = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { search.requestFocus() }
    LaunchedEffect(index, query) {
        if (types.isNotEmpty()) list.revealSelection(index)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            label = "Choose a configuration type",
            value = query,
            onValueChange = { query = it },
            placeholder = "Filter types…",
            inputModifier =
                Modifier.focusRequester(search).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> index = (index + 1).coerceAtMost(types.lastIndex.coerceAtLeast(0))
                        Key.DirectionUp -> index = (index - 1).coerceAtLeast(0)
                        Key.Enter -> types.getOrNull(index)?.let(onCreate)
                        Key.Escape -> if (query.isNotEmpty()) query = "" else return@onPreviewKeyEvent false
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
            trailingContent = {
                if (query.isNotEmpty()) {
                    ToolWindowButton(Icons.Default.Close, {
                        query = ""
                        search.requestFocus()
                    }, "Clear type filter")
                }
            },
        )
        if (query.isBlank()) {
            PopupListRow(selected = false, onClick = onRecommended) {
                Icon(
                    Icons.Default.Add,
                    null,
                    Modifier.size(Dimensions.iconMd.dp),
                    LocalIntelliJColors.current.iconDefault,
                )
                Spacer(Modifier.width(Spacing.sm.dp))
                Text("Add Recommended", color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
            }
            HorizontalDivider(color = LocalIntelliJColors.current.border)
        }
        if (types.isEmpty()) {
            Text("No matching types", color = LocalIntelliJColors.current.textSecondary, fontSize = 12.sp)
        }
        LazyColumn(Modifier.weight(1f, fill = false), state = list) {
            itemsIndexed(types, key = { _, type -> type.name }) { position, type ->
                PopupListRow(selected = position == index, onClick = { onCreate(type) }) {
                    Icon(
                        type.toIcon(),
                        null,
                        Modifier.size(Dimensions.iconMd.dp),
                        LocalIntelliJColors.current.iconDefault,
                    )
                    Spacer(Modifier.width(Spacing.sm.dp))
                    Text(type.displayName, color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ConfigurationEditorPanel(
    configurations: List<RunConfiguration>,
    configuration: RunConfiguration?,
    poetryPlugins: Set<PoetryCommand>,
    nameError: String?,
    onRecommended: () -> Unit,
    onCreateNew: (ConfigurationType) -> Unit,
    onConfigurationChange: (RunConfiguration) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (configuration == null) {
        ConfigurationTypeChooser(
            onCreate = onCreateNew,
            onRecommended = onRecommended,
            modifier = modifier.padding(Spacing.md.dp),
        )
        return
    }

    Column(
        modifier =
            modifier
                .background(LocalIntelliJColors.current.background)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        val nameFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            if (nameError != null || configuration.validationProblem == null) nameFocus.requestFocus()
        }
        IntelliJTextField(
            inputModifier = Modifier.focusRequester(nameFocus),
            error = nameError,
            value = configuration.name,
            onValueChange = { onConfigurationChange(configuration.copy(name = it)) },
            label = "Name:",
            modifier = Modifier.fillMaxWidth(),
        )

        HorizontalDivider(color = LocalIntelliJColors.current.border)

        // Type-specific settings
        when (val settings = configuration.settings) {
            is ConfigurationSettings.Gradle -> {
                GradleSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.MesonBuild -> {
                MesonBuildSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.CMakeBuild -> {
                CMakeBuildSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.MesonRun -> {
                MesonRunSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Application -> {
                ApplicationSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.ShellScript -> {
                ShellScriptSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Compound -> {
                CompoundSettingsEditor(
                    choices = configurations.filter { it.settings !is ConfigurationSettings.Compound },
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Python -> {
                PythonSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Poetry -> {
                PoetrySettingsEditor(
                    plugins = poetryPlugins,
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Uv -> {
                UvSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.CargoBuild,
            is ConfigurationSettings.CargoRun,
            is ConfigurationSettings.CargoTest,
            is ConfigurationSettings.CargoClippy,
            -> {
                CargoSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Go -> {
                GoSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.GoDebug -> {
                GoDebugSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Node -> {
                NodeSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.Java -> {
                JavaSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.DotNetBuild -> {
                DotNetBuildSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.DotNetRun -> {
                DotNetRunSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.DotNetTest -> {
                DotNetTestSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is ConfigurationSettings.DotNetDebug -> {
                DotNetDebugSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is su.kidoz.jetaprog.configuration.TomcatLocalSettings,
            is su.kidoz.jetaprog.configuration.TomcatRemoteSettings,
            -> {
                TomcatEditor(configuration, configurations, onConfigurationChange)
            }

            is su.kidoz.jetaprog.configuration.SpringBootSettings -> {
                SpringBootSettingsEditor(
                    settings = settings,
                    onSettingsChange = { onConfigurationChange(configuration.copy(settings = it)) },
                )
            }

            is su.kidoz.jetaprog.configuration.SpringBootDevServerSettings -> {
                SpringBootSettingsEditor(
                    settings = settings.baseSettings,
                    onSettingsChange = {
                        onConfigurationChange(configuration.copy(settings = settings.copy(baseSettings = it)))
                    },
                )
            }

            is su.kidoz.jetaprog.configuration.DockerBuildSettings,
            is su.kidoz.jetaprog.configuration.DockerRunSettings,
            is su.kidoz.jetaprog.configuration.DockerComposeSettings,
            -> {
                Text(
                    text = "Docker configuration editing and execution are not available in this version.",
                    color = LocalIntelliJColors.current.textSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        HorizontalDivider(color = LocalIntelliJColors.current.border)
        IntelliJTextField(
            value = configuration.folderName.orEmpty(),
            onValueChange = { onConfigurationChange(configuration.copy(folderName = it.ifBlank { null })) },
            label = "Folder",
            modifier = Modifier.fillMaxWidth(),
        )
        if (configuration.isTemporary) {
            IntelliJButton("Make permanent", { onConfigurationChange(configuration.copy(isTemporary = false)) })
        }
        IntelliJCheckbox(
            checked = configuration.useAsTemplate,
            onCheckedChange = { onConfigurationChange(configuration.copy(useAsTemplate = it)) },
            label = "Use as defaults for new ${configuration.type.displayName} configurations",
        )
        IntelliJCheckbox(
            checked = configuration.storeAsProjectFile,
            onCheckedChange = { onConfigurationChange(configuration.copy(storeAsProjectFile = it)) },
            label = "Store as project file",
        )
        IntelliJCheckbox(
            checked = configuration.allowParallelRun,
            onCheckedChange = { onConfigurationChange(configuration.copy(allowParallelRun = it)) },
            label = "Allow parallel run",
        )
    }
}

@Composable
private fun GradleSettingsEditor(
    settings: ConfigurationSettings.Gradle,
    onSettingsChange: (ConfigurationSettings.Gradle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = settings.taskPath,
            onValueChange = { onSettingsChange(settings.copy(taskPath = it)) },
            label = "Gradle task:",
            placeholder = "e.g., :app:desktop:run",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.arguments.joinToString(" "),
            onValueChange = {
                onSettingsChange(
                    settings.copy(
                        arguments =
                            it.split(" ").filter { s ->
                                s.isNotBlank()
                            },
                    ),
                )
            },
            label = "Arguments:",
            placeholder = "--info --stacktrace",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.jvmArguments.joinToString(" "),
            onValueChange = {
                onSettingsChange(
                    settings.copy(
                        jvmArguments =
                            it.split(" ").filter { s ->
                                s.isNotBlank()
                            },
                    ),
                )
            },
            label = "JVM Arguments:",
            placeholder = "-Xmx2g -Dsome.property=value",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun MesonBuildSettingsEditor(
    settings: ConfigurationSettings.MesonBuild,
    onSettingsChange: (ConfigurationSettings.MesonBuild) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = settings.buildDirectory,
            onValueChange = { onSettingsChange(settings.copy(buildDirectory = it)) },
            label = "Build directory:",
            placeholder = "builddir",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.target ?: "",
            onValueChange = { onSettingsChange(settings.copy(target = it.ifBlank { null })) },
            label = "Target:",
            placeholder = "All targets if empty",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.arguments.joinToString(" "),
            onValueChange = {
                onSettingsChange(
                    settings.copy(
                        arguments =
                            it.split(" ").filter { s ->
                                s.isNotBlank()
                            },
                    ),
                )
            },
            label = "Arguments:",
            placeholder = "Additional meson compile arguments",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun MesonRunSettingsEditor(
    settings: ConfigurationSettings.MesonRun,
    onSettingsChange: (ConfigurationSettings.MesonRun) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = settings.buildDirectory,
            onValueChange = { onSettingsChange(settings.copy(buildDirectory = it)) },
            label = "Build directory:",
            placeholder = "builddir",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.executable,
            onValueChange = { onSettingsChange(settings.copy(executable = it)) },
            label = "Executable:",
            placeholder = "Target executable name",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.programArguments.joinToString(" "),
            onValueChange = {
                onSettingsChange(
                    settings.copy(
                        programArguments =
                            it.split(" ").filter { s ->
                                s.isNotBlank()
                            },
                    ),
                )
            },
            label = "Program arguments:",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ApplicationSettingsEditor(
    settings: ConfigurationSettings.Application,
    onSettingsChange: (ConfigurationSettings.Application) -> Unit,
) {
    val executableFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (settings.pathProblem != null) executableFocus.requestFocus()
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = settings.executablePath,
            error = settings.pathProblem,
            inputModifier = Modifier.focusRequester(executableFocus),
            onValueChange = { onSettingsChange(settings.copy(executablePath = it)) },
            label = "Executable path:",
            placeholder = "/path/to/executable",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.programArguments.joinToString(" "),
            onValueChange = {
                onSettingsChange(
                    settings.copy(
                        programArguments =
                            it.split(" ").filter { s ->
                                s.isNotBlank()
                            },
                    ),
                )
            },
            label = "Program arguments:",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ShellScriptSettingsEditor(
    settings: ConfigurationSettings.ShellScript,
    onSettingsChange: (ConfigurationSettings.ShellScript) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = settings.script,
            onValueChange = { onSettingsChange(settings.copy(script = it)) },
            label = if (settings.isFile) "Script path:" else "Script content:",
            placeholder = if (settings.isFile) "/path/to/script.sh" else "echo 'Hello World'",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.interpreter ?: "",
            onValueChange = { onSettingsChange(settings.copy(interpreter = it.ifBlank { null })) },
            label = "Interpreter:",
            placeholder = "/bin/sh (default)",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.arguments.joinToString(" "),
            onValueChange = {
                onSettingsChange(
                    settings.copy(
                        arguments =
                            it.split(" ").filter { s ->
                                s.isNotBlank()
                            },
                    ),
                )
            },
            label = "Arguments:",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CompoundSettingsEditor(
    choices: List<RunConfiguration>,
    settings: ConfigurationSettings.Compound,
    onSettingsChange: (ConfigurationSettings.Compound) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text(
            text = "Compound configurations run multiple configurations.",
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 12.sp,
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = settings.parallel,
                onCheckedChange = { onSettingsChange(settings.copy(parallel = it)) },
                colors =
                    CheckboxDefaults.colors(
                        checkedColor = LocalIntelliJColors.current.accent,
                        uncheckedColor = LocalIntelliJColors.current.textSecondary,
                    ),
            )
            Spacer(modifier = Modifier.width(Spacing.xs.dp))
            Text(
                text = "Run in parallel",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 12.sp,
            )
        }

        choices.forEach { child ->
            IntelliJCheckbox(
                checked = child.id in settings.configurationIds,
                onCheckedChange = { checked ->
                    val ids = settings.configurationIds
                    onSettingsChange(settings.copy(configurationIds = if (checked) ids + child.id else ids - child.id))
                },
                label = child.name,
            )
        }
        Text(
            text = "Configurations: ${settings.configurationIds.size}",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun QuotedArguments(
    arguments: List<String>,
    problem: String?,
    label: String = "Arguments",
    onChange: (List<String>) -> Unit,
) {
    var draft by remember { mutableStateOf(renderPythonArguments(arguments)) }
    IntelliJTextField(
        value = draft,
        onValueChange = {
            draft = it
            onChange(parsePythonArguments(it))
        },
        label = label,
        error = problem,
        placeholder = "Quote arguments containing spaces",
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PythonSettingsEditor(
    settings: ConfigurationSettings.Python,
    onSettingsChange: (ConfigurationSettings.Python) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = settings.scriptPath,
            onValueChange = { onSettingsChange(settings.copy(scriptPath = it)) },
            label = "Script path:",
            placeholder = "path/to/script.py",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.pythonInterpreter,
            onValueChange = { onSettingsChange(settings.copy(pythonInterpreter = it)) },
            label = "Python interpreter:",
            placeholder = "python3",
            modifier = Modifier.fillMaxWidth(),
        )

        QuotedArguments(settings.scriptArguments, settings.pythonProblem) {
            onSettingsChange(settings.copy(scriptArguments = it))
        }

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.module ?: "",
            onValueChange = { onSettingsChange(settings.copy(module = it.ifBlank { null })) },
            label = "Module (-m):",
            placeholder = "Optional: module name (e.g., pytest)",
            modifier = Modifier.fillMaxWidth(),
        )
        IntelliJTextField(
            value = settings.consoleScript.orEmpty(),
            onValueChange = { onSettingsChange(settings.copy(consoleScript = it.ifBlank { null })) },
            label = "Installed entry point",
            placeholder = "Optional command from project.scripts",
            modifier = Modifier.fillMaxWidth(),
        )
        IntelliJTextField(
            value = settings.envFile.orEmpty(),
            onValueChange = { onSettingsChange(settings.copy(envFile = it.ifBlank { null })) },
            label = "Env file:",
            placeholder = "Optional .env path (defaults to .env when present)",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PoetrySettingsEditor(
    plugins: Set<PoetryCommand>,
    settings: ConfigurationSettings.Poetry,
    onSettingsChange: (ConfigurationSettings.Poetry) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJDropdown(
            selectedItem = settings.command,
            items =
                PoetryCommand.entries.filter {
                    it == settings.command || it in plugins || (it != PoetryCommand.SHELL && it != PoetryCommand.EXPORT)
                },
            onItemSelected = { onSettingsChange(settings.copy(command = it)) },
            itemToString = { it.displayName },
            label = "Command",
            modifier = Modifier.fillMaxWidth(),
        )
        QuotedArguments(settings.arguments, settings.pythonProblem) {
            onSettingsChange(settings.copy(arguments = it))
        }

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun UvSettingsEditor(
    settings: ConfigurationSettings.Uv,
    onSettingsChange: (ConfigurationSettings.Uv) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJDropdown(
            selectedItem = settings.command,
            items = UvCommand.entries.toList(),
            onItemSelected = { onSettingsChange(settings.copy(command = it)) },
            itemToString = { it.displayName },
            label = "Command",
            modifier = Modifier.fillMaxWidth(),
        )
        QuotedArguments(settings.arguments, settings.pythonProblem) {
            onSettingsChange(settings.copy(arguments = it))
        }

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GoSettingsEditor(
    settings: ConfigurationSettings.Go,
    onSettingsChange: (ConfigurationSettings.Go) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text(
            text = "Command: go ${settings.command.value}",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
        )

        IntelliJTextField(
            value = settings.packagePattern,
            onValueChange = { onSettingsChange(settings.copy(packagePattern = it)) },
            label = "Package:",
            placeholder = ". or ./...",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.arguments.joinToString(" "),
            onValueChange = { onSettingsChange(settings.copy(arguments = parseArguments(it))) },
            label = "Go arguments:",
            placeholder = "-race -v",
            modifier = Modifier.fillMaxWidth(),
        )

        if (settings.command == su.kidoz.jetaprog.configuration.GoCommand.RUN) {
            IntelliJTextField(
                value = settings.programArguments.joinToString(" "),
                onValueChange = { onSettingsChange(settings.copy(programArguments = parseArguments(it))) },
                label = "Program arguments:",
                modifier = Modifier.fillMaxWidth(),
            )
        }

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GoDebugSettingsEditor(
    settings: ConfigurationSettings.GoDebug,
    onSettingsChange: (ConfigurationSettings.GoDebug) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        GoDebugModeSelector(mode = settings.mode, onModeChange = { onSettingsChange(settings.copy(mode = it)) })

        IntelliJTextField(
            value = settings.program,
            onValueChange = { onSettingsChange(settings.copy(program = it)) },
            label = "Program:",
            placeholder = ". for the current package, or a binary path in exec mode",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.buildFlags,
            onValueChange = { onSettingsChange(settings.copy(buildFlags = it)) },
            label = "Build flags:",
            placeholder = "-tags=integration",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.programArguments.joinToString(" "),
            onValueChange = { onSettingsChange(settings.copy(programArguments = parseArguments(it))) },
            label = "Program arguments:",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GoDebugModeSelector(
    mode: GoDebugMode,
    onModeChange: (GoDebugMode) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        IntelliJButton(
            text = "Mode: ${mode.value}",
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        )
        PopupChromeMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offsetY = anchorHeightPx,
        ) {
            GoDebugMode.entries.forEach { entry ->
                PopupListRow(
                    selected = entry == mode,
                    onClick = {
                        onModeChange(entry)
                        expanded = false
                    },
                ) {
                    Text(entry.value, color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun NodeSettingsEditor(
    settings: ConfigurationSettings.Node,
    onSettingsChange: (ConfigurationSettings.Node) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        NodePackageManagerSelector(
            packageManager = settings.packageManager,
            onPackageManagerChange = { onSettingsChange(settings.copy(packageManager = it)) },
        )

        IntelliJTextField(
            value = settings.script,
            onValueChange = { onSettingsChange(settings.copy(script = it)) },
            label = "Package script:",
            placeholder = "start, dev, build, or test",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.arguments.joinToString(" "),
            onValueChange = { onSettingsChange(settings.copy(arguments = parseArguments(it))) },
            label = "Script arguments:",
            placeholder = "--watch",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun NodePackageManagerSelector(
    packageManager: NodePackageManager,
    onPackageManagerChange: (NodePackageManager) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    var anchorHeightPx by remember { mutableStateOf(0) }
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        IntelliJButton(
            text = "Package manager: ${packageManager.displayName}",
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        )
        PopupChromeMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offsetY = anchorHeightPx,
        ) {
            NodePackageManager.entries.forEach { manager ->
                PopupListRow(selected = false, onClick = {
                    onPackageManagerChange(manager)
                    expanded = false
                }) {
                    Text(manager.displayName, color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun JavaSettingsEditor(
    settings: ConfigurationSettings.Java,
    onSettingsChange: (ConfigurationSettings.Java) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        JavaBuildToolSelector(
            buildTool = settings.buildTool,
            onBuildToolChange = { buildTool ->
                onSettingsChange(
                    settings.copy(
                        buildTool = buildTool,
                        task =
                            when {
                                settings.command == JavaCommand.TEST -> "test"
                                buildTool == JavaBuildTool.GRADLE -> "run"
                                else -> "compile exec:java"
                            },
                        executable = null,
                    ),
                )
            },
        )

        IntelliJTextField(
            value = settings.task,
            onValueChange = { onSettingsChange(settings.copy(task = it)) },
            label = "Task or goal:",
            placeholder = if (settings.buildTool == JavaBuildTool.GRADLE) "run" else "compile exec:java",
            modifier = Modifier.fillMaxWidth(),
        )

        if (settings.buildTool == JavaBuildTool.MAVEN) {
            IntelliJTextField(
                value = settings.executable ?: "",
                onValueChange = { onSettingsChange(settings.copy(executable = it.ifBlank { null })) },
                label = "Build tool executable:",
                placeholder = settings.buildTool.defaultExecutable,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (settings.command != JavaCommand.TEST) {
            IntelliJTextField(
                value = settings.mainClass ?: "",
                onValueChange = { onSettingsChange(settings.copy(mainClass = it.ifBlank { null })) },
                label = "Main class:",
                placeholder = "Configured by the build when empty",
                modifier = Modifier.fillMaxWidth(),
            )

            IntelliJTextField(
                value = settings.programArguments.joinToString(" "),
                onValueChange = { onSettingsChange(settings.copy(programArguments = parseArguments(it))) },
                label = "Program arguments:",
                placeholder = "arg1 --flag",
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            IntelliJTextField(
                value = settings.testFilter ?: "",
                onValueChange = { onSettingsChange(settings.copy(testFilter = it.ifBlank { null })) },
                label = "Test filter:",
                placeholder = "com.example.MainTest or com.example.MainTest.method",
                modifier = Modifier.fillMaxWidth(),
            )
        }

        IntelliJTextField(
            value = settings.buildArguments.joinToString(" "),
            onValueChange = { onSettingsChange(settings.copy(buildArguments = parseArguments(it))) },
            label = "Build arguments:",
            placeholder = "--info or -Pprofile=dev",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.jvmArguments.joinToString(" "),
            onValueChange = { onSettingsChange(settings.copy(jvmArguments = parseArguments(it))) },
            label =
                if (settings.buildTool == JavaBuildTool.GRADLE) {
                    "Gradle JVM properties:"
                } else {
                    "JVM arguments:"
                },
            placeholder =
                if (settings.buildTool ==
                    JavaBuildTool.GRADLE
                ) {
                    "property=value"
                } else {
                    "-Xmx1g -Dproperty=value"
                },
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun JavaBuildToolSelector(
    buildTool: JavaBuildTool,
    onBuildToolChange: (JavaBuildTool) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        IntelliJButton(
            text = "Build tool: ${buildTool.displayName}",
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        )
        PopupChromeMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offsetY = anchorHeightPx,
        ) {
            JavaBuildTool.entries.forEach { tool ->
                PopupListRow(selected = false, onClick = {
                    onBuildToolChange(tool)
                    expanded = false
                }) {
                    Text(tool.displayName, color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun DotNetBuildSettingsEditor(
    settings: ConfigurationSettings.DotNetBuild,
    onSettingsChange: (ConfigurationSettings.DotNetBuild) -> Unit,
) {
    DotNetConfigurationSelector(
        configuration = settings.configuration,
        onConfigurationChange = { onSettingsChange(settings.copy(configuration = it)) },
    )

    IntelliJTextField(
        value = settings.targetPath ?: "",
        onValueChange = { onSettingsChange(settings.copy(targetPath = it.ifBlank { null })) },
        label = "Solution or project:",
        placeholder = "Workspace root if empty",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.targetFramework.orEmpty(),
        onValueChange = { onSettingsChange(settings.copy(targetFramework = it.trim().ifBlank { null })) },
        label = "Target framework",
        placeholder = "net10.0 or net11.0",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.arguments.joinToString(" "),
        onValueChange = { onSettingsChange(settings.copy(arguments = parseArguments(it))) },
        label = "Arguments:",
        placeholder = "--no-incremental",
        modifier = Modifier.fillMaxWidth(),
    )

    DotNetCommonOptions(
        noRestore = settings.noRestore,
        onNoRestoreChange = { onSettingsChange(settings.copy(noRestore = it)) },
        workingDirectory = settings.workingDirectory,
        onWorkingDirectoryChange = { onSettingsChange(settings.copy(workingDirectory = it)) },
    )
}

@Composable
private fun DotNetRunSettingsEditor(
    settings: ConfigurationSettings.DotNetRun,
    onSettingsChange: (ConfigurationSettings.DotNetRun) -> Unit,
) {
    DotNetConfigurationSelector(
        configuration = settings.configuration,
        onConfigurationChange = { onSettingsChange(settings.copy(configuration = it)) },
    )

    IntelliJTextField(
        value = settings.projectPath ?: "",
        onValueChange = { onSettingsChange(settings.copy(projectPath = it.ifBlank { null })) },
        label = "Project:",
        placeholder = "Workspace root if empty",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.targetFramework.orEmpty(),
        onValueChange = { onSettingsChange(settings.copy(targetFramework = it.trim().ifBlank { null })) },
        label = "Target framework",
        placeholder = "net10.0 or net11.0",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.programArguments.joinToString(" "),
        onValueChange = { onSettingsChange(settings.copy(programArguments = parseArguments(it))) },
        label = "Program arguments:",
        modifier = Modifier.fillMaxWidth(),
    )

    DotNetCommonOptions(
        noRestore = settings.noRestore,
        onNoRestoreChange = { onSettingsChange(settings.copy(noRestore = it)) },
        workingDirectory = settings.workingDirectory,
        onWorkingDirectoryChange = { onSettingsChange(settings.copy(workingDirectory = it)) },
    )
}

@Composable
private fun DotNetTestSettingsEditor(
    settings: ConfigurationSettings.DotNetTest,
    onSettingsChange: (ConfigurationSettings.DotNetTest) -> Unit,
) {
    DotNetConfigurationSelector(
        configuration = settings.configuration,
        onConfigurationChange = { onSettingsChange(settings.copy(configuration = it)) },
    )

    IntelliJTextField(
        value = settings.targetPath ?: "",
        onValueChange = { onSettingsChange(settings.copy(targetPath = it.ifBlank { null })) },
        label = "Solution or project:",
        placeholder = "Workspace root if empty",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.targetFramework.orEmpty(),
        onValueChange = { onSettingsChange(settings.copy(targetFramework = it.trim().ifBlank { null })) },
        label = "Target framework",
        placeholder = "net10.0 or net11.0",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.filter ?: "",
        onValueChange = { onSettingsChange(settings.copy(filter = it.ifBlank { null })) },
        label = "Test filter:",
        placeholder = "FullyQualifiedName~Namespace",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.arguments.joinToString(" "),
        onValueChange = { onSettingsChange(settings.copy(arguments = parseArguments(it))) },
        label = "Arguments:",
        placeholder = "--logger trx",
        modifier = Modifier.fillMaxWidth(),
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = settings.noBuild,
            onCheckedChange = { onSettingsChange(settings.copy(noBuild = it)) },
            colors =
                CheckboxDefaults.colors(
                    checkedColor = LocalIntelliJColors.current.accent,
                    uncheckedColor = LocalIntelliJColors.current.textSecondary,
                ),
        )
        Spacer(modifier = Modifier.width(Spacing.xs.dp))
        Text(
            text = "Skip build",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
        )
    }

    IntelliJTextField(
        value = settings.workingDirectory ?: "",
        onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
        label = "Working directory:",
        placeholder = "Project root by default",
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DotNetDebugSettingsEditor(
    settings: ConfigurationSettings.DotNetDebug,
    onSettingsChange: (ConfigurationSettings.DotNetDebug) -> Unit,
) {
    DotNetConfigurationSelector(
        configuration = settings.configuration,
        onConfigurationChange = { onSettingsChange(settings.copy(configuration = it)) },
    )

    IntelliJTextField(
        value = settings.projectPath ?: "",
        onValueChange = { onSettingsChange(settings.copy(projectPath = it.ifBlank { null })) },
        label = "Project:",
        placeholder = "Used to infer bin/Debug/<tfm>/<project>.dll",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.programPath ?: "",
        onValueChange = { onSettingsChange(settings.copy(programPath = it.ifBlank { null })) },
        label = "Program:",
        placeholder = "Optional DLL or executable path",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.targetFramework ?: "",
        onValueChange = { onSettingsChange(settings.copy(targetFramework = it.ifBlank { null })) },
        label = "Target framework:",
        placeholder = "Inferred from project when empty",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.assemblyName ?: "",
        onValueChange = { onSettingsChange(settings.copy(assemblyName = it.ifBlank { null })) },
        label = "Assembly name:",
        placeholder = "Project filename by default",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.programArguments.joinToString(" "),
        onValueChange = { onSettingsChange(settings.copy(programArguments = parseArguments(it))) },
        label = "Program arguments:",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.launchProfile ?: "",
        onValueChange = { onSettingsChange(settings.copy(launchProfile = it.trim().ifBlank { null })) },
        label = "Launch profile:",
        placeholder = "Profile from Properties/launchSettings.json (env, URLs, args)",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.attachProcessId?.toString() ?: "",
        onValueChange = { text -> onSettingsChange(settings.copy(attachProcessId = text.trim().toIntOrNull())) },
        label = "Attach to PID:",
        placeholder = "Optional process ID of an already running .NET process",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.console,
        onValueChange = { onSettingsChange(settings.copy(console = it)) },
        label = "Console:",
        placeholder = "internalConsole, integratedTerminal or externalTerminal",
        modifier = Modifier.fillMaxWidth(),
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = settings.buildBeforeDebug,
            onCheckedChange = { onSettingsChange(settings.copy(buildBeforeDebug = it)) },
            colors =
                CheckboxDefaults.colors(
                    checkedColor = LocalIntelliJColors.current.accent,
                ),
        )
        Text(
            "Build missing output before debugging",
            color = LocalIntelliJColors.current.textPrimary,
        )
    }

    IntelliJTextField(
        value = settings.adapterCommand,
        onValueChange = { onSettingsChange(settings.copy(adapterCommand = it.ifBlank { "netcoredbg" })) },
        label = "Adapter command:",
        placeholder = "netcoredbg",
        modifier = Modifier.fillMaxWidth(),
    )

    IntelliJTextField(
        value = settings.adapterArguments.joinToString(" "),
        onValueChange = { onSettingsChange(settings.copy(adapterArguments = parseArguments(it))) },
        label = "Adapter arguments:",
        placeholder = "--interpreter=vscode",
        modifier = Modifier.fillMaxWidth(),
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = settings.stopAtEntry,
            onCheckedChange = { onSettingsChange(settings.copy(stopAtEntry = it)) },
            colors =
                CheckboxDefaults.colors(
                    checkedColor = LocalIntelliJColors.current.accent,
                    uncheckedColor = LocalIntelliJColors.current.textSecondary,
                ),
        )
        Spacer(modifier = Modifier.width(Spacing.xs.dp))
        Text(
            text = "Stop at entry",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
        )
    }

    IntelliJTextField(
        value = settings.workingDirectory ?: "",
        onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
        label = "Working directory:",
        placeholder = "Project root by default",
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DotNetConfigurationSelector(
    configuration: DotNetConfigurationType,
    onConfigurationChange: (DotNetConfigurationType) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    var anchorHeightPx by remember { mutableStateOf(0) }
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        IntelliJButton(
            text = "Configuration: ${configuration.displayName}",
            onClick = { expanded = true },
            modifier = Modifier.width(180.dp),
        )
        PopupChromeMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offsetY = anchorHeightPx,
        ) {
            DotNetConfigurationType.entries.forEach { type ->
                PopupListRow(selected = false, onClick = {
                    onConfigurationChange(type)
                    expanded = false
                }) {
                    Text(type.displayName, color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun DotNetCommonOptions(
    noRestore: Boolean,
    onNoRestoreChange: (Boolean) -> Unit,
    workingDirectory: String?,
    onWorkingDirectoryChange: (String?) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = noRestore,
            onCheckedChange = onNoRestoreChange,
            colors =
                CheckboxDefaults.colors(
                    checkedColor = LocalIntelliJColors.current.accent,
                    uncheckedColor = LocalIntelliJColors.current.textSecondary,
                ),
        )
        Spacer(modifier = Modifier.width(Spacing.xs.dp))
        Text(
            text = "Skip restore",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
        )
    }

    IntelliJTextField(
        value = workingDirectory ?: "",
        onValueChange = { onWorkingDirectoryChange(it.ifBlank { null }) },
        label = "Working directory:",
        placeholder = "Project root by default",
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DialogFooter(
    onCancel: () -> Unit,
    onApply: () -> Unit,
    onOk: () -> Unit,
    canApply: Boolean,
    canAccept: Boolean,
    status: String?,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(LocalIntelliJColors.current.toolWindowBackground)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        Text(
            text = status.orEmpty(),
            fontSize = 12.sp,
            color = LocalIntelliJColors.current.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IntelliJButton(
            text = "Cancel",
            onClick = onCancel,
            modifier = Modifier.width(80.dp),
        )

        Spacer(modifier = Modifier.width(Spacing.sm.dp))

        IntelliJButton(
            text = "Apply",
            onClick = onApply,
            enabled = canApply,
            modifier = Modifier.width(80.dp),
        )

        Spacer(modifier = Modifier.width(Spacing.sm.dp))

        IntelliJButton(
            text = "OK",
            onClick = onOk,
            enabled = canAccept,
            style = ButtonStyle.PRIMARY,
            modifier = Modifier.width(80.dp),
        )
    }
}

private fun ConfigurationType.toIcon(): ImageVector =
    when (this) {
        ConfigurationType.GRADLE -> Icons.Default.Build
        ConfigurationType.CMAKE_BUILD -> Icons.Default.Build
        ConfigurationType.MESON_BUILD -> Icons.Default.Build
        ConfigurationType.MESON_RUN -> Icons.Default.PlayArrow
        ConfigurationType.PYTHON -> Icons.Default.PlayArrow
        ConfigurationType.POETRY -> Icons.Default.Build
        ConfigurationType.UV -> Icons.Default.Build
        ConfigurationType.CARGO_BUILD -> Icons.Filled.Build
        ConfigurationType.CARGO_RUN -> Icons.Filled.PlayArrow
        ConfigurationType.CARGO_TEST -> Icons.Filled.PlayArrow
        ConfigurationType.CARGO_CLIPPY -> Icons.Filled.Build
        ConfigurationType.GO_BUILD -> Icons.Filled.Build
        ConfigurationType.GO_RUN -> Icons.Filled.PlayArrow
        ConfigurationType.GO_TEST -> Icons.Filled.PlayArrow
        ConfigurationType.GO_DEBUG -> Icons.Default.BugReport
        ConfigurationType.NODE_RUN -> Icons.Filled.PlayArrow
        ConfigurationType.NODE_BUILD -> Icons.Filled.Build
        ConfigurationType.NODE_TEST -> Icons.Filled.PlayArrow
        ConfigurationType.JAVA_RUN -> Icons.Filled.PlayArrow
        ConfigurationType.JAVA_DEBUG -> Icons.Default.BugReport
        ConfigurationType.JAVA_TEST -> Icons.Filled.PlayArrow
        ConfigurationType.DOTNET_BUILD -> Icons.Default.Build
        ConfigurationType.DOTNET_RUN -> Icons.Default.PlayArrow
        ConfigurationType.DOTNET_TEST -> Icons.Default.PlayArrow
        ConfigurationType.DOTNET_DEBUG -> Icons.Default.BugReport
        ConfigurationType.APPLICATION -> Icons.Default.PlayArrow
        ConfigurationType.SHELL_SCRIPT -> Icons.Default.Terminal
        ConfigurationType.COMPOUND -> Icons.Default.PlayArrow
        ConfigurationType.TOMCAT_LOCAL -> Icons.Default.Build
        ConfigurationType.TOMCAT_REMOTE -> Icons.Default.Build
        ConfigurationType.SPRING_BOOT -> Icons.Default.PlayArrow
        ConfigurationType.DOCKER_BUILD -> Icons.Default.Build
        ConfigurationType.DOCKER_RUN -> Icons.Default.PlayArrow
        ConfigurationType.DOCKER_COMPOSE -> Icons.Default.PlayArrow
    }

private val configurationCreationTypes =
    listOf(
        ConfigurationType.CMAKE_BUILD,
        ConfigurationType.APPLICATION,
        ConfigurationType.PYTHON,
        ConfigurationType.CARGO_RUN,
        ConfigurationType.CARGO_BUILD,
        ConfigurationType.CARGO_TEST,
        ConfigurationType.CARGO_CLIPPY,
        ConfigurationType.GO_RUN,
        ConfigurationType.GO_BUILD,
        ConfigurationType.GO_TEST,
        ConfigurationType.GO_DEBUG,
        ConfigurationType.NODE_RUN,
        ConfigurationType.NODE_BUILD,
        ConfigurationType.NODE_TEST,
        ConfigurationType.JAVA_RUN,
        ConfigurationType.JAVA_DEBUG,
        ConfigurationType.JAVA_TEST,
        ConfigurationType.DOTNET_RUN,
        ConfigurationType.DOTNET_DEBUG,
        ConfigurationType.DOTNET_BUILD,
        ConfigurationType.DOTNET_TEST,
        ConfigurationType.GRADLE,
        ConfigurationType.MESON_BUILD,
        ConfigurationType.MESON_RUN,
        ConfigurationType.POETRY,
        ConfigurationType.UV,
        ConfigurationType.SHELL_SCRIPT,
        ConfigurationType.COMPOUND,
        ConfigurationType.TOMCAT_LOCAL,
        ConfigurationType.TOMCAT_REMOTE,
    )

private fun parseArguments(value: String): List<String> =
    value
        .split(" ")
        .filter { it.isNotBlank() }

/**
 * Editor for the four Cargo configuration types ([ConfigurationSettings.CargoBuild],
 * [ConfigurationSettings.CargoRun], [ConfigurationSettings.CargoTest],
 * [ConfigurationSettings.CargoClippy]); renders the fields relevant to each.
 */
@Composable
private fun CargoSettingsEditor(
    settings: ConfigurationSettings,
    onSettingsChange: (ConfigurationSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        when (settings) {
            is ConfigurationSettings.CargoBuild -> {
                IntelliJCheckbox(
                    checked = settings.checkOnly,
                    onCheckedChange = { onSettingsChange(settings.copy(checkOnly = it)) },
                    label = "Check only (cargo check)",
                )
                IntelliJDropdown(
                    selectedItem = settings.profile,
                    items = CargoProfileType.entries.toList(),
                    onItemSelected = { profile -> onSettingsChange(settings.copy(profile = profile)) },
                    label = "Profile",
                    itemToString = { it.displayName },
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJTextField(
                    value = settings.target ?: "",
                    onValueChange = { onSettingsChange(settings.copy(target = it.ifBlank { null })) },
                    label = "Target triple:",
                    placeholder = "Host target by default",
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJCheckbox(
                    checked = settings.workspace,
                    onCheckedChange = { onSettingsChange(settings.copy(workspace = it, packageName = null)) },
                    label = "All workspace members",
                )
                IntelliJTextField(
                    value = settings.packageName ?: "",
                    enabled = !settings.workspace,
                    onValueChange = { onSettingsChange(settings.copy(packageName = it.ifBlank { null })) },
                    label = "Package:",
                    placeholder = "Cargo default members",
                    modifier = Modifier.fillMaxWidth(),
                )
                QuotedArguments(settings.features, null, "Features:") {
                    onSettingsChange(settings.copy(features = it))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
                    IntelliJCheckbox(
                        checked = settings.allFeatures,
                        onCheckedChange = { onSettingsChange(settings.copy(allFeatures = it)) },
                        label = "All features",
                    )
                    IntelliJCheckbox(
                        checked = settings.noDefaultFeatures,
                        onCheckedChange = { onSettingsChange(settings.copy(noDefaultFeatures = it)) },
                        label = "No default features",
                    )
                }
            }

            is ConfigurationSettings.CargoRun -> {
                IntelliJDropdown(
                    selectedItem = settings.profile,
                    items = CargoProfileType.entries.toList(),
                    onItemSelected = { profile -> onSettingsChange(settings.copy(profile = profile)) },
                    label = "Profile",
                    itemToString = { it.displayName },
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJTextField(
                    value = settings.packageName.orEmpty(),
                    onValueChange = { onSettingsChange(settings.copy(packageName = it.ifBlank { null })) },
                    label = "Package:",
                    placeholder = "Default workspace member",
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJTextField(
                    value = settings.bin ?: "",
                    onValueChange = { onSettingsChange(settings.copy(bin = it.ifBlank { null })) },
                    label = "Binary:",
                    placeholder = "Default binary by default",
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJTextField(
                    value = settings.example ?: "",
                    onValueChange = { onSettingsChange(settings.copy(example = it.ifBlank { null })) },
                    label = "Example:",
                    error = settings.cargoProblem,
                    placeholder = "Run an example instead of a binary",
                    modifier = Modifier.fillMaxWidth(),
                )
                QuotedArguments(settings.programArguments, null, "Program arguments:") {
                    onSettingsChange(settings.copy(programArguments = it))
                }
                QuotedArguments(settings.features, null, "Features:") {
                    onSettingsChange(settings.copy(features = it))
                }
            }

            is ConfigurationSettings.CargoTest -> {
                IntelliJTextField(
                    value = settings.testName ?: "",
                    onValueChange = { onSettingsChange(settings.copy(testName = it.ifBlank { null })) },
                    label = "Test name:",
                    placeholder = "All tests by default",
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJDropdown(
                    selectedItem = settings.profile,
                    items = CargoProfileType.entries.toList(),
                    onItemSelected = { profile -> onSettingsChange(settings.copy(profile = profile)) },
                    label = "Profile",
                    itemToString = { it.displayName },
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJCheckbox(
                    checked = settings.workspace,
                    onCheckedChange = { onSettingsChange(settings.copy(workspace = it, packageName = null)) },
                    label = "All workspace members",
                )
                IntelliJTextField(
                    value = settings.packageName ?: "",
                    enabled = !settings.workspace,
                    onValueChange = { onSettingsChange(settings.copy(packageName = it.ifBlank { null })) },
                    label = "Package:",
                    placeholder = "Cargo default members",
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJTextField(
                    value = settings.bin.orEmpty(),
                    onValueChange = { onSettingsChange(settings.copy(bin = it.ifBlank { null })) },
                    label = "Binary test target:",
                    placeholder = "Unit tests in one binary",
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJTextField(
                    value = settings.integrationTest.orEmpty(),
                    onValueChange = { onSettingsChange(settings.copy(integrationTest = it.ifBlank { null })) },
                    label = "Integration test target:",
                    error = settings.cargoProblem,
                    placeholder = "Name of a test under tests/",
                    modifier = Modifier.fillMaxWidth(),
                )
                QuotedArguments(settings.features, null, "Features:") {
                    onSettingsChange(settings.copy(features = it))
                }
                QuotedArguments(settings.testArguments, null, "Test arguments:") {
                    onSettingsChange(settings.copy(testArguments = it))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
                    IntelliJCheckbox(
                        checked = settings.lib,
                        onCheckedChange = { onSettingsChange(settings.copy(lib = it)) },
                        label = "Library tests only",
                    )
                    IntelliJCheckbox(
                        checked = settings.doc,
                        onCheckedChange = { onSettingsChange(settings.copy(doc = it)) },
                        label = "Doc tests only",
                    )
                    IntelliJCheckbox(
                        checked = settings.nocapture,
                        onCheckedChange = { onSettingsChange(settings.copy(nocapture = it)) },
                        label = "Show output",
                    )
                }
            }

            is ConfigurationSettings.CargoClippy -> {
                QuotedArguments(settings.features, null, "Features:") {
                    onSettingsChange(settings.copy(features = it))
                }
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJCheckbox(
                        checked = settings.fix,
                        onCheckedChange = { onSettingsChange(settings.copy(fix = it)) },
                        label = "Automatically apply suggestions",
                    )
                    IntelliJCheckbox(
                        checked = settings.allTargets,
                        onCheckedChange = { onSettingsChange(settings.copy(allTargets = it)) },
                        label = "Check all targets",
                    )
                    IntelliJCheckbox(
                        checked = settings.denyWarnings,
                        onCheckedChange = { onSettingsChange(settings.copy(denyWarnings = it)) },
                        label = "Treat warnings as errors",
                    )
                }
                IntelliJCheckbox(
                    checked = settings.workspace,
                    onCheckedChange = { onSettingsChange(settings.copy(workspace = it, packageName = null)) },
                    label = "All workspace members",
                )
                IntelliJTextField(
                    value = settings.packageName ?: "",
                    enabled = !settings.workspace,
                    onValueChange = { onSettingsChange(settings.copy(packageName = it.ifBlank { null })) },
                    label = "Package:",
                    placeholder = "Cargo default members",
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            else -> {
                // Non-Cargo settings never reach this editor.
            }
        }

        IntelliJTextField(
            value = settings.cargoWorkingDirectory() ?: "",
            onValueChange = { onSettingsChange(settings.withCargoWorkingDirectory(it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Reads the `workingDirectory` of any Cargo settings variant. */
private fun ConfigurationSettings.cargoWorkingDirectory(): String? =
    when (this) {
        is ConfigurationSettings.CargoBuild -> workingDirectory
        is ConfigurationSettings.CargoRun -> workingDirectory
        is ConfigurationSettings.CargoTest -> workingDirectory
        is ConfigurationSettings.CargoClippy -> workingDirectory
        else -> null
    }

/** Copies [value] into the `workingDirectory` of any Cargo settings variant. */
private fun ConfigurationSettings.withCargoWorkingDirectory(value: String?): ConfigurationSettings =
    when (this) {
        is ConfigurationSettings.CargoBuild -> copy(workingDirectory = value)
        is ConfigurationSettings.CargoRun -> copy(workingDirectory = value)
        is ConfigurationSettings.CargoTest -> copy(workingDirectory = value)
        is ConfigurationSettings.CargoClippy -> copy(workingDirectory = value)
        else -> this
    }

/**
 * Editor for Spring Boot run configurations: main class, profiles, JVM and
 * program arguments, working directory, and the remote-debug triple. The
 * dev-server variant edits the wrapped [ConfigurationSettings.SpringBootSettings].
 */
@Composable
private fun SpringBootSettingsEditor(
    settings: su.kidoz.jetaprog.configuration.SpringBootSettings,
    onSettingsChange: (su.kidoz.jetaprog.configuration.SpringBootSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = settings.mainClass,
            onValueChange = { onSettingsChange(settings.copy(mainClass = it)) },
            label = "Main class:",
            placeholder = "com.example.demo.DemoApplication",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.modulePath,
            onValueChange = { onSettingsChange(settings.copy(modulePath = it)) },
            label = "Module classpath:",
            placeholder = "Module root by default",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.activeProfiles.joinToString(" "),
            onValueChange = { onSettingsChange(settings.copy(activeProfiles = parseArguments(it))) },
            label = "Active profiles:",
            placeholder = "dev local",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.vmOptions,
            onValueChange = { onSettingsChange(settings.copy(vmOptions = it)) },
            label = "VM options:",
            placeholder = "-Xmx2g",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.programArguments,
            onValueChange = { onSettingsChange(settings.copy(programArguments = it)) },
            label = "Program arguments:",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.workingDirectory ?: "",
            onValueChange = { onSettingsChange(settings.copy(workingDirectory = it.ifBlank { null })) },
            label = "Working directory:",
            placeholder = "Project root by default",
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJCheckbox(
                checked = settings.enableDebug,
                onCheckedChange = { onSettingsChange(settings.copy(enableDebug = it)) },
                label = "Enable debug agent",
            )
            if (settings.enableDebug) {
                IntelliJTextField(
                    value = settings.debugPort.toString(),
                    onValueChange = { value ->
                        value.toIntOrNull()?.let { port -> onSettingsChange(settings.copy(debugPort = port)) }
                    },
                    label = "Debug port:",
                    modifier = Modifier.width(110.dp),
                )
                IntelliJCheckbox(
                    checked = settings.debugSuspend,
                    onCheckedChange = { onSettingsChange(settings.copy(debugSuspend = it)) },
                    label = "Suspend on start",
                )
            }
        }
    }
}

/**
 * Editor for CMake build configurations: build directory, configuration type,
 * and targets. The build directory must contain a CMake cache (configured once
 * via `cmake -S . -B <dir>`); `cmake --build` then compiles it.
 */
@Composable
private fun CMakeBuildSettingsEditor(
    settings: ConfigurationSettings.CMakeBuild,
    onSettingsChange: (ConfigurationSettings.CMakeBuild) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJDropdown(
            selectedItem = settings.buildType,
            items = listOf("Debug", "Release", "RelWithDebInfo", "MinSizeRel"),
            onItemSelected = { onSettingsChange(settings.copy(buildType = it)) },
            label = "Build type",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.buildDirectory,
            onValueChange = { onSettingsChange(settings.copy(buildDirectory = it.ifBlank { "build" })) },
            label = "Build directory:",
            placeholder = "build",
            modifier = Modifier.fillMaxWidth(),
        )

        IntelliJTextField(
            value = settings.targets.joinToString(" "),
            onValueChange = { onSettingsChange(settings.copy(targets = parseArguments(it))) },
            label = "Targets:",
            placeholder = "All targets by default",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
