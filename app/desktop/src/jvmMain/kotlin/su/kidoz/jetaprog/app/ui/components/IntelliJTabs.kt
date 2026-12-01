package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.vcs.GitChangeType

/**
 * Modern flat-styled editor tabs with IntelliJ-inspired design.
 *
 * Features:
 * - 32dp height for better click targets
 * - Active tab: rounded background with accent underline
 * - Better close button visibility on hover
 * - Smoother visual transitions
 * - A right-click on a tab opens its context menu: Close, Close Others, Close All and
 *   Copy Path. An action the host does not wire has no row.
 *
 * @param onTabClose Closes the tab at the given index.
 * @param onTabCloseOthers Closes every tab but the one at the given index. Unsaved tabs
 * go through the editor's unsaved-changes prompt.
 * @param onTabCloseAll Closes every tab, unsaved ones through the same prompt.
 * @param onTabCopyPath Copies the absolute path of the tab's file.
 * @param gitStatuses Optional repository-relative path to Git change type map for tab name coloring.
 * @param projectRoot Optional project root path used to resolve repository-relative paths for [gitStatuses].
 */
@Composable
@Suppress("LongParameterList")
public fun IntelliJEditorTabs(
    tabs: List<EditorTab>,
    activeTabIndex: Int,
    onTabClick: (Int) -> Unit,
    onTabClose: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onTabCloseOthers: ((Int) -> Unit)? = null,
    onTabCloseAll: (() -> Unit)? = null,
    onTabCopyPath: ((String) -> Unit)? = null,
    gitStatuses: Map<String, GitChangeType> = emptyMap(),
    projectRoot: String? = null,
) {
    val normalizedRoot = remember(projectRoot) { projectRoot?.trimEnd('/', '\\')?.replace('\\', '/') }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(Dimensions.tabHeight.dp)
                .background(LocalIntelliJColors.current.surface)
                .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, tab ->
            val tabGitStatus =
                if (gitStatuses.isEmpty() || normalizedRoot == null) {
                    null
                } else {
                    tab.filePath
                        ?.replace('\\', '/')
                        ?.takeIf { it.startsWith("$normalizedRoot/") }
                        ?.removePrefix("$normalizedRoot/")
                        ?.let { gitStatuses[it] }
                }
            ContextMenuArea(
                // Built when the menu opens, so the rows act on the tab as it is now.
                items = {
                    tabContextMenuItems(
                        path = tab.filePath,
                        onClose = { onTabClose(index) },
                        onCloseOthers = onTabCloseOthers?.let { action -> { action(index) } },
                        onCloseAll = onTabCloseAll,
                        onCopyPath = onTabCopyPath,
                    )
                },
            ) {
                IntelliJTab(
                    tab = tab,
                    isActive = index == activeTabIndex,
                    gitStatus = tabGitStatus,
                    onClick = { onTabClick(index) },
                    onClose = { onTabClose(index) },
                )
            }
        }
    }
}

/**
 * The rows of a tab's context menu; an action without a handler has none.
 *
 * @param path The tab's absolute file path, or null for a document that was never
 * saved, whose Copy Path is then shown disabled.
 */
internal fun tabContextMenuItems(
    path: String?,
    onClose: () -> Unit,
    onCloseOthers: (() -> Unit)?,
    onCloseAll: (() -> Unit)?,
    onCopyPath: ((String) -> Unit)?,
): List<ContextMenuItem> =
    listOfNotNull(
        IdeContextMenuItem("Close", onClose),
        onCloseOthers?.let { IdeContextMenuItem("Close Others", it) },
        onCloseAll?.let { IdeContextMenuItem("Close All", it) },
        onCopyPath?.let { copy ->
            if (path == null) {
                IdeContextMenuItem("Copy Path", onClick = {}, enabled = false)
            } else {
                IdeContextMenuItem("Copy Path", onClick = { copy(path) })
            }
        },
    )

/** The absolute path of the tab's file, or null for a document without one. */
private val EditorTab.filePath: String?
    get() = uri.value.takeIf { it.startsWith(FILE_URI_PREFIX) }?.removePrefix(FILE_URI_PREFIX)

private const val FILE_URI_PREFIX = "file://"

@Composable
private fun IntelliJTab(
    tab: EditorTab,
    isActive: Boolean,
    gitStatus: GitChangeType?,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val backgroundColor =
        when {
            isActive -> palette.tabBackgroundSelected
            isHovered -> palette.tabBackgroundHover
            else -> Color.Transparent
        }

    val textColor =
        when (gitStatus) {
            GitChangeType.ADDED -> palette.success
            GitChangeType.MODIFIED -> palette.info
            GitChangeType.DELETED -> palette.error
            GitChangeType.RENAMED, GitChangeType.COPIED -> palette.warning
            GitChangeType.UNTRACKED -> palette.vcsUntracked
            GitChangeType.CONFLICTED -> palette.error
            else -> if (isActive || isHovered) palette.textPrimary else palette.textSecondary
        }

    Box(
        modifier =
            Modifier
                .height(Dimensions.tabHeight.dp)
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.xxs.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Tab content with rounded background
        Row(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                    .background(backgroundColor)
                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            // File icon
            FileIcon(
                fileName = tab.name,
                modifier = Modifier.size(16.dp),
            )

            // File name
            Text(
                text = tab.name,
                color = textColor,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Dirty indicator or close button
            Box(
                modifier = Modifier.size(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    tab.isDirty && !isHovered -> {
                        // Dirty indicator (dot)
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(LocalIntelliJColors.current.accent),
                        )
                    }

                    isHovered || isActive -> {
                        // Close button
                        CloseButton(onClick = onClose)
                    }
                }
            }
        }

        // Active tab underline
        if (isActive) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = Spacing.xs.dp)
                        .fillMaxWidth()
                        .height(2.dp)
                        .clip(RoundedCornerShape(topStart = 1.dp, topEnd = 1.dp))
                        .background(LocalIntelliJColors.current.tabUnderline),
            )
        }
    }
}

@Composable
private fun CloseButton(onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier =
            Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(
                    if (isHovered) LocalIntelliJColors.current.error.copy(alpha = 0.15f) else Color.Transparent,
                ).hoverable(interactionSource)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Close",
            tint = if (isHovered) LocalIntelliJColors.current.error else LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(12.dp),
        )
    }
}

/**
 * File icon based on file extension.
 */
@Composable
public fun FileIcon(
    fileName: String,
    modifier: Modifier = Modifier,
) {
    val extension = fileName.substringAfterLast('.', "").lowercase()
    val color = getFileIconColor(extension)

    // Simple colored square as icon placeholder
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(color.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = extension.take(2).uppercase(),
            color = color,
            fontSize = 7.sp,
        )
    }
}

/**
 * Returns the icon color for a file extension.
 */
@Composable
private fun getFileIconColor(extension: String): Color =
    when (extension) {
        "kt", "kts" -> LocalIntelliJColors.current.iconKotlin
        "java" -> LocalIntelliJColors.current.iconJava
        "rs" -> LocalIntelliJColors.current.iconRust
        "cpp", "cc", "cxx", "c", "h", "hpp" -> LocalIntelliJColors.current.iconCpp
        "vala", "vapi" -> LocalIntelliJColors.current.iconVala
        "xml", "html", "htm" -> LocalIntelliJColors.current.fileIconMarkup
        "json" -> LocalIntelliJColors.current.fileIconData
        "md", "markdown" -> LocalIntelliJColors.current.fileIconMarkdown
        "gradle", "gradle.kts" -> LocalIntelliJColors.current.fileIconGradle
        "yaml", "yml" -> LocalIntelliJColors.current.fileIconMarkup
        "toml" -> LocalIntelliJColors.current.fileIconToml
        "py" -> LocalIntelliJColors.current.iconPython
        "js", "jsx" -> LocalIntelliJColors.current.fileIconJavascript
        "ts", "tsx" -> LocalIntelliJColors.current.fileIconTypescript
        else -> LocalIntelliJColors.current.iconFile
    }
