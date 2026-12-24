package su.kidoz.jetaprog.app.ui.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.launchProblem
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration

/**
 * Run configuration selector dropdown with run/stop buttons.
 *
 * Styled to match IntelliJ IDEA's run configuration widget in the toolbar.
 */
@Composable
public fun RunConfigurationSelector(
    state: ConfigurationState,
    onSelect: (ConfigurationId) -> Unit,
    onRun: () -> Unit,
    onDebug: () -> Unit,
    onStop: () -> Unit,
    onEditConfigurations: () -> Unit,
    onCreateRecommended: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    shortcut: (String) -> String? = { null },
) {
    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        // Configuration dropdown
        ConfigurationDropdown(
            compact = compact,
            activeConfiguration = state.activeConfiguration,
            configurations = state.configurations,
            expanded = expanded,
            onExpandedChange = { expanded = it },
            onSelect = { id ->
                onSelect(id)
                expanded = false
            },
            onEditConfigurations = {
                onEditConfigurations()
                expanded = false
            },
            onCreateRecommended = {
                onCreateRecommended()
                expanded = false
            },
        )

        val selected = state.activeConfiguration
        val busy =
            state.isRunning &&
                !(
                    state.runningServers.isNotEmpty() && selected?.allowParallelRun == true &&
                        selected.type in setOf(ConfigurationType.TOMCAT_LOCAL, ConfigurationType.TOMCAT_REMOTE) &&
                        selected.id !in state.runningServers
                )
        val reason =
            when {
                busy -> "A process is running"
                state.activeConfiguration == null -> "No run configuration selected. Choose a target in Set up Run…"
                else -> state.activeConfiguration?.launchProblem
            }
        // Run button
        ToolbarButton(
            icon = Icons.Default.PlayArrow,
            contentDescription = "Run",
            shortcut = shortcut(RunActions.RUN),
            reason = reason,
            enabled = state.activeConfiguration?.let { it.launchProblem == null } == true && !busy,
            onClick = onRun,
            tint = LocalIntelliJColors.current.success,
        )

        // Debug button
        ToolbarButton(
            icon = Icons.Default.BugReport,
            contentDescription = "Start debugging",
            shortcut = shortcut(RunActions.DEBUG),
            reason = reason,
            enabled = state.activeConfiguration?.let { it.launchProblem == null } == true && !busy,
            onClick = onDebug,
            tint = LocalIntelliJColors.current.accent,
        )

        // Stop button
        ToolbarButton(
            icon = Icons.Default.Stop,
            contentDescription = "Stop",
            shortcut = shortcut(RunActions.STOP),
            reason = if (state.isRunning) null else "No process is running",
            enabled = state.isRunning,
            onClick = onStop,
            tint = LocalIntelliJColors.current.error,
        )
    }
}

@Composable
private fun ConfigurationDropdown(
    compact: Boolean,
    activeConfiguration: RunConfiguration?,
    configurations: List<RunConfiguration>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (ConfigurationId) -> Unit,
    onEditConfigurations: () -> Unit,
    onCreateRecommended: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    var anchorHeightPx by remember { mutableStateOf(0) }
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        // Dropdown trigger — transparent background, highlight on hover only
        Row(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        if (isHovered || expanded) {
                            LocalIntelliJColors.current.buttonBackgroundHover
                        } else {
                            Color.Transparent
                        },
                    ).hoverable(interactionSource)
                    .focusOutline()
                    .clickable { onExpandedChange(!expanded) }
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)
                    .widthIn(
                        max = if (compact) Dimensions.compactRunSelectorWidth.dp else Dimensions.runSelectorWidth.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Configuration icon
            Icon(
                imageVector = activeConfiguration?.type?.toIcon() ?: Icons.Default.Settings,
                contentDescription = null,
                tint =
                    if (activeConfiguration !=
                        null
                    ) {
                        LocalIntelliJColors.current.textSecondary
                    } else {
                        LocalIntelliJColors.current.textLink
                    },
                modifier = Modifier.size(16.dp),
            )

            Spacer(modifier = Modifier.width(Spacing.xs.dp))

            // Configuration name
            Text(
                text = activeConfiguration?.displayName() ?: if (compact) "Set up…" else "Set up Run…",
                color =
                    if (activeConfiguration != null) {
                        LocalIntelliJColors.current.textPrimary
                    } else {
                        LocalIntelliJColors.current.textLink
                    },
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            // Dropdown arrow
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = null,
                tint = LocalIntelliJColors.current.textSecondary,
                modifier = Modifier.size(16.dp),
            )
        }

        // Dropdown menu — fixed width, flat list
        if (expanded) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, anchorHeightPx),
                onDismissRequest = { onExpandedChange(false) },
                properties = PopupProperties(focusable = true),
            ) {
                Column(
                    modifier =
                        Modifier
                            .width(250.dp)
                            .popupChrome(Dimensions.cornerRadius.dp)
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = Spacing.xs.dp),
                ) {
                    // Split into permanent and temporary configs
                    val permanent = configurations.filter { !it.isTemporary }
                    val temporary = configurations.filter { it.isTemporary }

                    // Permanent configurations — flat list with type icon
                    permanent.forEach { config ->
                        ConfigurationMenuItem(
                            configuration = config,
                            isSelected = config.id == activeConfiguration?.id,
                            onClick = { onSelect(config.id) },
                        )
                    }

                    // Divider between permanent and temporary
                    if (permanent.isNotEmpty() && temporary.isNotEmpty()) {
                        HorizontalDivider(color = LocalIntelliJColors.current.border)
                    }

                    // Temporary configurations
                    temporary.forEach { config ->
                        ConfigurationMenuItem(
                            configuration = config,
                            isSelected = config.id == activeConfiguration?.id,
                            onClick = { onSelect(config.id) },
                        )
                    }

                    if (configurations.isNotEmpty()) {
                        HorizontalDivider(color = LocalIntelliJColors.current.border)
                    }

                    // "Add Recommended" — subtle link style
                    ActionMenuItem(
                        icon = Icons.Default.Add,
                        text = "Review recommended target…",
                        textColor = LocalIntelliJColors.current.textLink,
                        onClick = onCreateRecommended,
                    )

                    HorizontalDivider(color = LocalIntelliJColors.current.border)

                    // "Edit Configurations..." — bottom action
                    ActionMenuItem(
                        icon = Icons.Default.Settings,
                        text = "Edit Configurations...",
                        textColor = LocalIntelliJColors.current.textPrimary,
                        onClick = onEditConfigurations,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigurationMenuItem(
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
                        else -> Color.Transparent
                    },
                ).hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = configuration.type.toIcon(),
            contentDescription = null,
            tint = if (isSelected) LocalIntelliJColors.current.accent else LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(16.dp),
        )

        Spacer(modifier = Modifier.width(Spacing.sm.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = configuration.displayName(),
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 13.sp,
                fontStyle = if (configuration.isTemporary) FontStyle.Italic else FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Subtitle — show detail based on configuration type
            val subtitle = configuration.subtitle()
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Temporary indicator badge
        if (configuration.isTemporary) {
            Text(
                text = "temp",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 9.sp,
            )
        }
    }
}

/**
 * Bottom action menu item (Edit Configurations, Add Recommended).
 */
@Composable
private fun ActionMenuItem(
    icon: ImageVector,
    text: String,
    textColor: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    if (isHovered) LocalIntelliJColors.current.buttonBackgroundHover else Color.Transparent,
                ).hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(Spacing.sm.dp))
        Text(
            text = text,
            color = textColor,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun ToolbarButton(
    icon: ImageVector,
    contentDescription: String,
    reason: String?,
    shortcut: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = LocalIntelliJColors.current.textPrimary,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val hint = reason?.let { "$contentDescription · $it" } ?: contentDescription
    ToolWindowTooltip(listOfNotNull(hint, shortcut).joinToString("  ")) {
        Box(
            modifier =
                Modifier
                    .size(28.dp)
                    .semantics { if (reason != null) stateDescription = reason }
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        if (isHovered && enabled) {
                            LocalIntelliJColors.current.buttonBackgroundHover
                        } else {
                            Color.Transparent
                        },
                    ).hoverable(interactionSource)
                    .focusOutline()
                    .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun RunConfiguration.displayName(): String = if (launchProblem != null) "$name (unavailable)" else name

private fun RunConfiguration.subtitle(): String? =
    when (val s = settings) {
        is ConfigurationSettings.Gradle -> {
            s.taskPath
        }

        is ConfigurationSettings.MesonBuild -> {
            s.target ?: s.buildDirectory
        }

        is ConfigurationSettings.MesonRun -> {
            s.executable
        }

        is ConfigurationSettings.Python -> {
            s.module ?: s.scriptPath.substringAfterLast('/')
        }

        is ConfigurationSettings.Poetry -> {
            "poetry ${s.command.value}"
        }

        is ConfigurationSettings.Uv -> {
            "uv ${s.command.value}"
        }

        is ConfigurationSettings.CargoBuild -> {
            if (s.checkOnly) "check" else s.packageName ?: s.profile.displayName
        }

        is ConfigurationSettings.CargoRun -> {
            s.bin ?: s.example ?: s.packageName ?: s.profile.displayName
        }

        is ConfigurationSettings.CargoTest -> {
            s.testName ?: s.integrationTest ?: s.bin ?: s.packageName ?: "all tests"
        }

        is ConfigurationSettings.CargoClippy -> {
            if (s.fix) "fix" else null
        }

        is ConfigurationSettings.Go -> {
            "go ${s.command.value} ${s.packagePattern}"
        }

        is ConfigurationSettings.GoDebug -> {
            "dlv ${s.mode.value} ${s.program}"
        }

        is ConfigurationSettings.Node -> {
            "${s.packageManager.executable} run ${s.script}"
        }

        is ConfigurationSettings.Java -> {
            "${s.buildTool.displayName} ${s.task}"
        }

        is ConfigurationSettings.DotNetBuild -> {
            s.targetPath?.substringAfterLast('/') ?: s.configuration.displayName
        }

        is ConfigurationSettings.DotNetRun -> {
            s.projectPath?.substringAfterLast('/') ?: s.configuration.displayName
        }

        is ConfigurationSettings.DotNetTest -> {
            s.filter ?: s.targetPath?.substringAfterLast('/') ?: "all tests"
        }

        is ConfigurationSettings.DotNetDebug -> {
            s.programPath?.substringAfterLast('/')
                ?: s.projectPath?.substringAfterLast('/')
        }

        is ConfigurationSettings.Application -> {
            s.executablePath.substringAfterLast('/')
        }

        is ConfigurationSettings.ShellScript -> {
            s.script.substringAfterLast('/').take(SUBTITLE_MAX_LENGTH)
        }

        is ConfigurationSettings.Compound -> {
            "${s.configurationIds.size} configuration(s)"
        }

        else -> {
            null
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

private const val SUBTITLE_MAX_LENGTH = 40
