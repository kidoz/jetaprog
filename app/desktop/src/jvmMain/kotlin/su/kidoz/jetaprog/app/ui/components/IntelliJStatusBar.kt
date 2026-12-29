package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorTab

/**
 * Modern flat-styled status bar.
 *
 * Features:
 * - 24dp height for better proportions
 * - More spacing between items
 * - Rounded segment backgrounds on hover
 * - Subtle dividers
 */
@Composable
@Suppress("LongParameterList")
public fun IntelliJStatusBar(
    modifier: Modifier = Modifier,
    gitBranch: String? = null,
    isDirty: Boolean = false,
    changeCount: Int? = null,
    branchSelector: (@Composable () -> Unit)? = null,
    errorCount: Int = 0,
    warningCount: Int = 0,
    lineInfo: String? = null,
    indentInfo: String? = null,
    encodingInfo: String? = null,
    lineEnding: String? = null,
    languageInfo: String? = null,
    activityInfo: String? = null,
    isBuilding: Boolean = false,
    buildStatus: BuildStatus? = null,
    gradleSyncStatus: String? = null,
    isGradleSyncing: Boolean = false,
    hasGradleSyncError: Boolean = false,
    onBranchClick: (() -> Unit)? = null,
    onEncodingClick: (() -> Unit)? = null,
    onLanguageClick: (() -> Unit)? = null,
    onProblemsClick: (() -> Unit)? = null,
    onBuildClick: (() -> Unit)? = null,
    onRemoteClick: (() -> Unit)? = null,
    languageSelector: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val full = maxWidth >= Dimensions.fullStatusWidth.dp
        val medium = maxWidth >= Dimensions.settingsTreeBreakpoint.dp
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.statusBarHeight.dp)
                    .background(LocalIntelliJColors.current.statusBarBackground),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // ---- Left group: build status · branch · change review ----
            Row(
                modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onRemoteClick != null) {
                    StatusBarItem(text = "SSH · Local copy", onClick = onRemoteClick)
                }
                if (isBuilding) {
                    StatusBarItem(
                        icon = Icons.Default.Sync,
                        text = "Building…",
                        onClick = onBuildClick,
                        iconColor = LocalIntelliJColors.current.info,
                    )
                } else {
                    buildStatus?.let { status ->
                        StatusBarItem(
                            icon = if (status.success) Icons.Default.CheckCircle else Icons.Default.Error,
                            onClick = onBuildClick,
                            text = if (status.success) "Build successful" else "Build failed",
                            iconColor =
                                if (status.success) {
                                    LocalIntelliJColors.current.success
                                } else {
                                    LocalIntelliJColors.current.error
                                },
                        )
                    }
                }

                gradleSyncStatus?.let { status ->
                    StatusBarItem(
                        icon =
                            when {
                                isGradleSyncing -> Icons.Default.Sync
                                hasGradleSyncError -> Icons.Default.Error
                                else -> Icons.Default.CheckCircle
                            },
                        text = status,
                        iconColor =
                            when {
                                hasGradleSyncError -> LocalIntelliJColors.current.error
                                isGradleSyncing -> LocalIntelliJColors.current.info
                                else -> LocalIntelliJColors.current.success
                            },
                    )
                }

                if (branchSelector == null) {
                    gitBranch?.let { branch ->
                        StatusBarItem(
                            icon = Icons.Default.AccountTree,
                            text = branch,
                            iconColor = LocalIntelliJColors.current.success,
                            onClick = onBranchClick,
                        )
                    }
                }
                if (isDirty) {
                    StatusBarItem(
                        text =
                            when (changeCount) {
                                null -> "Changes"
                                1 -> "1 change"
                                else -> "$changeCount changes"
                            },
                        onClick = onBranchClick,
                    )
                }
                branchSelector?.invoke()
            }

            // ---- Center group: problems ----
            if (errorCount > 0 || warningCount > 0) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusBarItem(
                        icon = Icons.Default.Warning,
                        text = warningCount.toString(),
                        modifier = Modifier.semantics { contentDescription = "Warnings, $warningCount" },
                        onClick = onProblemsClick,
                        iconColor = LocalIntelliJColors.current.warning,
                    )
                    StatusBarItem(
                        icon = Icons.Default.Error,
                        text = errorCount.toString(),
                        modifier = Modifier.semantics { contentDescription = "Errors, $errorCount" },
                        onClick = onProblemsClick,
                        iconColor = LocalIntelliJColors.current.error,
                    )
                }
            }

            // ---- Right group: caret pos · indent · encoding · EOL · language · memory ----
            Row(
                modifier = Modifier.padding(horizontal = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                lineInfo?.let { info ->
                    StatusBarItem(text = info)
                }
                if (medium) {
                    indentInfo?.let {
                        StatusBarDivider()
                        StatusBarItem(text = it)
                    }
                    encodingInfo?.let {
                        StatusBarDivider()
                        StatusBarItem(text = it, onClick = onEncodingClick)
                    }
                }
                lineEnding?.let {
                    StatusBarDivider()
                    StatusBarItem(text = it)
                }
                if (medium) {
                    activityInfo?.let {
                        StatusBarDivider()
                        StatusBarItem(
                            text = it,
                            modifier =
                                Modifier.semantics {
                                    contentDescription =
                                        if (it.startsWith("Indexing ")) it else "Language server activity: $it"
                                },
                        )
                    }
                }
                if (languageInfo != null && (medium || languageSelector != null)) {
                    StatusBarDivider()
                    if (languageSelector != null) {
                        languageSelector()
                    } else {
                        StatusBarItem(
                            text = languageInfo,
                            onClick = onLanguageClick,
                            modifier = Modifier.widthIn(max = Dimensions.toolbarBranchWidth.dp),
                        )
                    }
                }
                if (full) MemoryChip()
            }
        }
    }
}

@Composable
internal fun PlLanguageSelector(
    tab: EditorTab,
    language: LanguageId,
    onChange: (LanguageId?) -> Unit,
) {
    var expanded by remember(tab.uri) { mutableStateOf(false) }
    Box {
        StatusBarItem(text = language.displayName, onClick = { expanded = true })
        PopupChromeMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            alignment = Alignment.BottomEnd,
            offsetY = with(LocalDensity.current) { -Dimensions.statusBarHeight.dp.roundToPx() },
        ) {
            for (option in listOf(null, LanguageId.PERL, LanguageId.DOTPROLOG)) {
                PopupListRow(
                    selected = option == tab.languageOverride,
                    onClick = {
                        expanded = false
                        onChange(option)
                    },
                ) {
                    Text(option?.displayName ?: "Auto-detect", color = LocalIntelliJColors.current.textPrimary)
                }
            }
        }
    }
}

/**
 * Live JVM heap usage chip. Refreshes periodically and triggers a garbage
 * collection (and immediate refresh) when clicked, mirroring IntelliJ's
 * click-to-GC memory widget.
 */
@Composable
private fun MemoryChip() {
    var label by remember { mutableStateOf(memoryLabel()) }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    LaunchedEffect(Unit) {
        while (true) {
            label = memoryLabel()
            kotlinx.coroutines.delay(MEMORY_REFRESH_MS)
        }
    }

    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(
                    if (isHovered) {
                        LocalIntelliJColors.current.statusBarHover
                    } else {
                        LocalIntelliJColors.current.inputBackground
                    },
                ).hoverable(interactionSource)
                .clickable {
                    System.gc()
                    label = memoryLabel()
                }.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Memory,
            contentDescription = "Memory usage (click to run garbage collection)",
            tint = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(13.dp),
        )
        Text(text = label, color = LocalIntelliJColors.current.statusBarForeground, fontSize = 12.sp)
    }
}

private const val MEMORY_REFRESH_MS = 2_000L
private const val BYTES_PER_MB = 1024L * 1024L

/** Formats current heap usage as `used / max M`. */
private fun memoryLabel(): String {
    val runtime = Runtime.getRuntime()
    val used = (runtime.totalMemory() - runtime.freeMemory()) / BYTES_PER_MB
    val max = runtime.maxMemory() / BYTES_PER_MB
    return "$used / ${max}M"
}

@Composable
private fun StatusBarItem(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconColor: Color = LocalIntelliJColors.current.textSecondary,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .then(if (onClick != null) Modifier.focusOutline().clickable(onClick = onClick) else Modifier)
                .padding(horizontal = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = text,
            color = LocalIntelliJColors.current.statusBarForeground,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatusBarDivider() {
    Box(
        modifier =
            Modifier
                .width(1.dp)
                .height(12.dp)
                .background(LocalIntelliJColors.current.statusBarDivider),
    )
}

/**
 * Build status information.
 */
public data class BuildStatus(
    val success: Boolean,
    val message: String = "",
)
