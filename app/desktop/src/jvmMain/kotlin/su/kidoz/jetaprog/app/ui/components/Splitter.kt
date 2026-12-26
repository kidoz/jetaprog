package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.project.state.PanelLayout
import java.awt.Cursor
import kotlin.math.roundToInt

/**
 * Draggable handle that splits two horizontally-stacked siblings (left/right).
 *
 * The handle has a wide hit area for usability ([Dimensions.splitterHandleHitArea])
 * but draws only a 1 dp visible divider centered inside it. Drag deltas are
 * emitted in dp; the parent owns the resulting width and is responsible for
 * clamping to a sensible range.
 *
 * Cursor changes to the platform horizontal-resize cursor while hovered.
 */
@Composable
public fun VerticalDragHandle(
    onDelta: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val state =
        rememberDraggableState { deltaPx ->
            val deltaDp = with(density) { deltaPx.toDp() }
            onDelta(deltaDp)
        }
    Box(
        modifier =
            modifier
                .fillMaxHeight()
                .width(Dimensions.splitterHandleHitArea.dp)
                .pointerHoverIcon(HorizontalResizeCursor)
                .draggable(state, Orientation.Horizontal),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .width(Dimensions.splitterThickness.dp)
                    .background(LocalIntelliJColors.current.divider),
        )
    }
}

/**
 * Draggable handle that splits two vertically-stacked siblings (top/bottom).
 *
 * Mirror of [VerticalDragHandle] for vertical resize. Drag deltas are in dp.
 */
@Composable
public fun HorizontalDragHandle(
    onDelta: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val state =
        rememberDraggableState { deltaPx ->
            val deltaDp = with(density) { deltaPx.toDp() }
            onDelta(deltaDp)
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(Dimensions.splitterHandleHitArea.dp)
                .pointerHoverIcon(VerticalResizeCursor)
                .draggable(state, Orientation.Vertical),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.splitterThickness.dp)
                    .background(LocalIntelliJColors.current.divider),
        )
    }
}

/**
 * Clamp a dp value to the inclusive range [[min]; [max]].
 */
public fun Dp.coerceInDp(
    min: Dp,
    max: Dp,
): Dp =
    if (this < min) {
        min
    } else if (this > max) {
        max
    } else {
        this
    }

private val HorizontalResizeCursor: PointerIcon = PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR))
private val VerticalResizeCursor: PointerIcon = PointerIcon(Cursor(Cursor.N_RESIZE_CURSOR))

/** Mouse drag, double-click reset and keyboard adjustment share the same size limits. */
@Composable
internal fun Modifier.workspaceResize(
    sidebar: Boolean,
    onDelta: (Dp) -> Unit,
    onReset: () -> Unit,
    description: String? = null,
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val reset by rememberUpdatedState(onReset)
    val color = LocalIntelliJColors.current.accent
    val highlight =
        when {
            focused -> Modifier.background(color.copy(alpha = 0.8f))
            hovered -> Modifier.background(color.copy(alpha = 0.45f))
            else -> Modifier
        }
    return this
        .then(highlight)
        .semantics {
            contentDescription = description ?: if (sidebar) "Resize sidebar" else "Resize bottom panel"
            onClick(label = "Reset size") {
                reset()
                true
            }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { reset() }) }
        .hoverable(interactions)
        .onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (it.key) {
                if (sidebar) Key.DirectionLeft else Key.DirectionUp -> onDelta(-Spacing.lg.dp)
                if (sidebar) Key.DirectionRight else Key.DirectionDown -> onDelta(Spacing.lg.dp)
                Key.Enter -> reset()
                else -> return@onPreviewKeyEvent false
            }
            true
        }.focusable(interactionSource = interactions)
}

/** Measure the panel at the current drag position without recomposing its contents on every delta. */
internal fun Modifier.workspacePanelSize(
    sidebar: Boolean,
    size: () -> Dp,
): Modifier =
    layout { measurable, constraints ->
        val pixels = size().roundToPx()
        val fixed =
            if (sidebar) {
                val width = constraints.constrainWidth(pixels)
                constraints.copy(minWidth = width, maxWidth = width)
            } else {
                val height = constraints.constrainHeight(pixels)
                constraints.copy(minHeight = height, maxHeight = height)
            }
        val panel = measurable.measure(fixed)
        layout(panel.width, panel.height) { panel.placeRelative(0, 0) }
    }

/** Sidebar size belongs to the project. Temporary window constraints never replace the user's preference. */
@Composable
internal fun ResizableSidebar(
    panelLayout: MutableStateFlow<PanelLayout>,
    narrowWorkspace: Boolean,
    maxWidth: Dp,
    content: @Composable (Modifier) -> Unit,
) {
    val minWidth = Dimensions.toolWindowMinWidth.dp
    // Keep fractional movements even when several events arrive in one frame.
    var preferred by remember(panelLayout, narrowWorkspace) { mutableStateOf(panelLayout.value.projectPanelWidth.dp) }
    // A preset may resize an already visible sidebar. Ignore echoes of our own rounded drag events.
    LaunchedEffect(panelLayout, narrowWorkspace) {
        if (!narrowWorkspace) {
            panelLayout.collect { saved ->
                if (preferred.value.roundToInt() != saved.projectPanelWidth) preferred = saved.projectPanelWidth.dp
            }
        }
    }
    val setWidth: (Dp) -> Unit = { width ->
        preferred = width
        if (!narrowWorkspace) {
            panelLayout.update { it.copy(projectPanelWidth = width.value.roundToInt()) }
        }
    }
    val resize: (Dp) -> Unit = { delta ->
        val shown = preferred.coerceIn(minWidth, maxWidth)
        val next = (shown + delta).coerceIn(minWidth, maxWidth)
        if (next != shown) setWidth(next)
    }
    content(Modifier.workspacePanelSize(sidebar = true) { preferred.coerceIn(minWidth, maxWidth) }.fillMaxHeight())
    VerticalDragHandle(
        onDelta = resize,
        modifier =
            Modifier.workspaceResize(
                sidebar = true,
                onDelta = resize,
                onReset = { setWidth(PanelLayout().projectPanelWidth.dp) },
            ),
    )
}

/** A narrow tool temporarily owns the content area. Never squeeze an editable document behind it. */
@Composable
internal fun WorkspaceSidebar(
    compact: Boolean,
    layout: MutableStateFlow<PanelLayout>,
    limit: Dp,
    onReturn: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    if (compact) {
        Column(Modifier.fillMaxSize()) {
            IntelliJButton("Back to editor", onClick = onReturn, modifier = Modifier.fillMaxWidth())
            content(Modifier.weight(1f).fillMaxWidth())
        }
    } else {
        ResizableSidebar(layout, false, limit, content)
    }
}
