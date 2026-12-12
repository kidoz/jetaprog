package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ToolWindowPath
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity

/** Display metadata shared by compiler and editor diagnostics. The original item drives navigation. */
internal data class DiagnosticEntry<T>(
    val item: T,
    val severity: DiagnosticSeverity,
    val path: String,
    val position: TextPosition,
    val message: String,
    val source: String? = null,
)

/** A single scrollable list with severity filters and an optional build log. */
@Composable
internal fun <T> DiagnosticList(
    entries: List<DiagnosticEntry<T>>,
    onOpen: (T) -> Unit,
    modifier: Modifier = Modifier,
    output: (@Composable () -> Unit)? = null,
) {
    var filter by remember { mutableStateOf<DiagnosticSeverity?>(null) }
    var log by remember { mutableStateOf(false) }
    val counts = remember(entries) { entries.groupingBy { it.severity }.eachCount() }
    val selected = filter?.takeIf { it in counts }
    val visible =
        remember(entries, selected) {
            if (selected == null) {
                entries.sortedBy { it.severity.ordinal }
            } else {
                entries.filter { it.severity == selected }
            }
        }
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(LocalIntelliJColors.current.toolWindowHeader)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            if (output != null) {
                FilterTab("Output", log) { log = true }
            }
            FilterTab("All ${entries.size}", !log && selected == null) {
                log = false
                filter = null
            }
            DiagnosticSeverity.entries.forEach { severity ->
                counts[severity]?.let { count ->
                    FilterTab("${severity.label()} $count", !log && selected == severity, severity) {
                        log = false
                        filter = severity
                    }
                }
            }
        }
        if (log && output != null) {
            output()
        } else {
            key(selected) {
                DiagnosticRows(visible, onOpen)
            }
        }
    }
}

private fun DiagnosticSeverity.label(): String =
    when (this) {
        DiagnosticSeverity.ERROR -> "Errors"
        DiagnosticSeverity.WARNING -> "Warnings"
        DiagnosticSeverity.INFORMATION -> "Info"
        DiagnosticSeverity.HINT -> "Hints"
    }

@Composable
private fun SeverityIcon(severity: DiagnosticSeverity) {
    val colors = LocalIntelliJColors.current
    val (icon, tint) =
        when (severity) {
            DiagnosticSeverity.ERROR -> Icons.Default.Error to colors.error
            DiagnosticSeverity.WARNING -> Icons.Default.Warning to colors.warning
            DiagnosticSeverity.INFORMATION -> Icons.Default.Info to colors.info
            DiagnosticSeverity.HINT -> Icons.Default.Lightbulb to colors.textSecondary
        }
    Icon(icon, severity.name.lowercase(), modifier = Modifier.size(Dimensions.iconSm.dp), tint = tint)
}

@Composable
private fun FilterTab(
    label: String,
    selected: Boolean,
    severity: DiagnosticSeverity? = null,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val background =
        when {
            selected -> colors.accentSubtle
            hovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }
    Row(
        modifier =
            Modifier
                .height(Dimensions.compactActionSize.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(background)
                .hoverable(interactions)
                .focusOutline()
                .selectable(selected, role = Role.Tab, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        severity?.let { SeverityIcon(it) }
        Text(label, color = if (selected) colors.textPrimary else colors.textSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun <T> DiagnosticRows(
    entries: List<DiagnosticEntry<T>>,
    onOpen: (T) -> Unit,
) {
    val state = rememberLazyListState()
    val focus = LocalFocusManager.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < Dimensions.compactNavigationBreakpoint.dp
        val showSource = maxWidth >= Dimensions.settingsTreeBreakpoint.dp
        LazyColumn(
            state = state,
            modifier =
                Modifier.fillMaxSize().onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (it.key) {
                        Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                        Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                        else -> false
                    }
                },
        ) {
            items(entries) { entry ->
                DiagnosticRow(entry, compact, showSource) { onOpen(entry.item) }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun DiagnosticRow(
    entry: DiagnosticEntry<*>,
    compact: Boolean,
    showSource: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val background =
        when {
            focused -> colors.treeSelectionBackground
            hovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }
    val path = entry.path.replace('\\', '/')
    val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
    val position = "${entry.position.line + 1}:${entry.position.column + 1}"
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(background)
                .hoverable(interactions)
                .onFocusChanged { focused = it.isFocused }
                .focusOutline()
                .clickable(role = Role.Button, onClickLabel = "Open source", onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SeverityIcon(entry.severity)
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                ToolWindowPath(
                    path,
                    parent,
                    colors.textSecondary,
                    12.sp,
                    modifier = if (compact) Modifier.weight(1f) else Modifier.width(Dimensions.diagnosticFileWidth.dp),
                )
                Text(
                    position,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    modifier = Modifier.widthIn(min = Dimensions.diagnosticPositionWidth.dp),
                )
                if (!compact) {
                    Text(entry.message, modifier = Modifier.weight(1f), color = colors.textPrimary, fontSize = 12.sp)
                }
                if (showSource && entry.source != null) {
                    Text(
                        entry.source,
                        modifier = Modifier.widthIn(max = Dimensions.toolWindowMinWidth.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = colors.textMuted,
                        fontSize = 11.sp,
                    )
                }
            }
            if (compact) Text(entry.message, color = colors.textPrimary, fontSize = 12.sp)
        }
    }
}
