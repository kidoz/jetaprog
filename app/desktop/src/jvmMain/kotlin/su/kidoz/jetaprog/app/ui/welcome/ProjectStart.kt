package su.kidoz.jetaprog.app.ui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.io.File

private data class StartAction(
    val label: String,
    val detail: String,
    val icon: ImageVector,
    val intent: WelcomeIntent,
)

private val actions =
    listOf(
        StartAction(
            "New Project",
            "Choose a language and build tool to create a project.",
            Icons.Filled.Add,
            WelcomeIntent.NewProject,
        ),
        StartAction(
            "Open",
            "Select an existing project folder on this computer.",
            Icons.Filled.FolderOpen,
            WelcomeIntent.OpenProject,
        ),
        StartAction(
            "Clone Repository",
            "Download a Git repository and open it locally.",
            Icons.Filled.AccountTree,
            WelcomeIntent.Clone,
        ),
        StartAction(
            "Remote Workspaces",
            "Connect over SSH and open a local working copy.",
            Icons.Filled.Cloud,
            WelcomeIntent.Remote,
        ),
    )

@Composable
internal fun FirstProjectPane(
    modifier: Modifier,
    onIntent: (WelcomeIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val first = remember { FocusRequester() }
    LaunchedEffect(first) { first.requestFocus() }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.xl.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text("Welcome to JetaProg", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Projects you open will appear here.",
            color = colors.textSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = Spacing.md.dp),
        )
        actions.forEachIndexed { index, action ->
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Row(
                Modifier
                    .widthIn(max = Dimensions.dialogNewProjectWidth.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                    .background(if (hovered) colors.welcomeRecentRowHover else colors.surface)
                    .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                    .focusOutline()
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                    ) { onIntent(action.intent) }
                    .padding(Spacing.lg.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(action.icon, null, tint = colors.accent, modifier = Modifier.size(Dimensions.iconLg.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                    Text(action.label, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(action.detail, color = colors.textSecondary, fontSize = 12.sp)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.textSecondary)
            }
        }
    }
}

@Composable
internal fun ProjectOpeningPane(
    attempt: ProjectOpening,
    accentIndex: Int?,
    onIntent: (WelcomeIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val name = File(attempt.path).name.ifEmpty { attempt.path }
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(Spacing.lg.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = Dimensions.dialogMinWidth.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surface)
                .border(Dimensions.dividerThickness.dp, colors.border, shape)
                .padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            ) {
                if (accentIndex != null) {
                    ProjectTile(name, accentIndex)
                } else {
                    Icon(
                        Icons.Filled.FolderOpen,
                        null,
                        Modifier.size(Dimensions.brandIconSize.dp),
                        tint = colors.iconFolder,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp)) {
                    Text(
                        if (attempt.failure == null) "Opening $name…" else "Could not open $name",
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    SelectionContainer {
                        Text(
                            attempt.path,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            maxLines = if (attempt.failure == null) 2 else Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (attempt.failure == null) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(Dimensions.activeRule.dp),
                    color = colors.accent,
                    trackColor = colors.surfaceContainer,
                )
                // Keep short opens quiet. Only the detail label waits, never the editor.
                var showDetail by remember(attempt.path) { mutableStateOf(false) }
                LaunchedEffect(attempt.path) {
                    delay(OPENING_DETAIL_DELAY_MS)
                    showDetail = true
                }
                Text(
                    if (showDetail) attempt.stage.description() else "Preparing project…",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            } else {
                ProjectOpeningFailure(attempt.path, attempt.failure, onIntent)
            }
        }
    }
}

private const val OPENING_DETAIL_DELAY_MS = 350L

private fun ProjectOpeningStage.description(): String =
    when (this) {
        ProjectOpeningStage.CHECKING_FOLDER -> "Checking project folder…"
        ProjectOpeningStage.PREPARING_PROJECT -> "Preparing project…"
        ProjectOpeningStage.RESTORING_SESSIONS -> "Restoring agent sessions…"
        ProjectOpeningStage.LOADING_PLUGINS -> "Loading project plugins…"
        ProjectOpeningStage.RESTORING_WORKSPACE -> "Restoring workspace…"
        ProjectOpeningStage.FINISHING -> "Connecting project services…"
    }

@Composable
private fun ProjectOpeningFailure(
    path: String,
    failure: String,
    onIntent: (WelcomeIntent) -> Unit,
) {
    SelectionContainer { Text(failure, color = LocalIntelliJColors.current.error, fontSize = 13.sp) }
    val retry = remember { FocusRequester() }
    LaunchedEffect(retry) { retry.requestFocus() }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJButton("Retry", {
            onIntent(WelcomeIntent.Open(path))
        }, Modifier.focusRequester(retry), style = ButtonStyle.PRIMARY)
        IntelliJButton("Open another folder", { onIntent(WelcomeIntent.OpenProject) })
        IntelliJButton("Back to projects", { onIntent(WelcomeIntent.OpeningChanged(null)) })
    }
}

@Composable
internal fun CompactProjectActions(onIntent: (WelcomeIntent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var offset by remember { mutableIntStateOf(0) }
    val colors = LocalIntelliJColors.current
    Box(Modifier.onSizeChanged { offset = it.height }) {
        Icon(
            Icons.Filled.MoreVert,
            "Project actions",
            tint = colors.textPrimary,
            modifier =
                Modifier
                    .size(Dimensions.inputHeight.dp)
                    .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                    .background(colors.buttonBackground)
                    .focusOutline()
                    .clickable(role = Role.Button) { open = true }
                    .padding(Spacing.sm.dp),
        )
        PopupChromeMenu(
            expanded = open,
            onDismissRequest = { open = false },
            offsetY = offset,
            alignment = Alignment.TopEnd,
        ) {
            actions.forEach { action ->
                PopupListRow(selected = false, onClick = {
                    open = false
                    onIntent(action.intent)
                }) {
                    Text(action.label, color = colors.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}
