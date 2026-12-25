package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.skia.EncodedOrigin
import su.kidoz.jetaprog.app.image.ImagePreview
import su.kidoz.jetaprog.app.image.ImagePreviewException
import su.kidoz.jetaprog.app.image.loadImagePreview
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.EditorTab
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.text.NumberFormat
import kotlin.math.pow
import kotlin.math.roundToInt

private const val ZOOM_STEP = 1.25f

@Composable
internal fun ImageViewer(
    tab: EditorTab,
    viewports: WorkspaceViewports,
    modifier: Modifier = Modifier,
    focusRequest: Int = 0,
    onFocusRequestHandled: () -> Unit = {},
) {
    val colors = LocalIntelliJColors.current
    val viewport = remember(tab.uri, viewports) { viewports.images.getOrPut(tab.uri) { ImageViewport() } }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusRequest) {
        if (focusRequest != 0) {
            focus.requestFocus()
            onFocusRequestHandled()
        }
    }
    Box(
        modifier
            .background(colors.editorBackground)
            .focusRequester(focus)
            .imageKeys(viewport)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        var retry by remember(tab.uri) { mutableIntStateOf(0) }
        key(tab.uri, tab.imageRevision, retry) {
            var preview by remember { mutableStateOf<ImagePreview?>(null) }
            var error by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                try {
                    loadImagePreview(Path.of(tab.uri.value.filePath())).use {
                        preview = it
                        awaitCancellation()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error =
                        when (failure) {
                            is ImagePreviewException -> failure.message
                            is NoSuchFileException -> "Image no longer exists on disk."
                            is IOException, is SecurityException -> "Could not read the image file."
                            else -> "Image data is damaged or unsupported."
                        }
                }
            }
            val image = preview
            val message = error
            when {
                image != null -> {
                    Column(Modifier.fillMaxSize()) {
                        val bytes = remember(image.bytes) { NumberFormat.getIntegerInstance().format(image.bytes) }
                        ImageToolbar(viewport, "${image.format}  ·  ${image.width} × ${image.height}  ·  $bytes bytes")
                        ImageCanvas(image, tab.name, viewport, focus)
                    }
                }

                message != null -> {
                    Column(
                        Modifier.padding(Spacing.lg.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                    ) {
                        Text(message, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        IntelliJButton("Retry", onClick = { retry++ })
                    }
                }

                else -> {
                    Text("Loading image…", color = colors.textSecondary)
                }
            }
        }
    }
}

internal fun Modifier.imageKeys(view: ImageViewport): Modifier =
    onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
            return@onKeyEvent false
        }
        val step = Spacing.xxl.toFloat()
        when (event.key) {
            Key.Equals, Key.Plus -> view.zoomBy(ZOOM_STEP)
            Key.Minus -> view.zoomBy(1 / ZOOM_STEP)
            Key.Zero -> view.reset(actualSize = true)
            Key.F -> view.reset(actualSize = false)
            Key.DirectionLeft -> view.move(Offset(step, 0f))
            Key.DirectionRight -> view.move(Offset(-step, 0f))
            Key.DirectionUp -> view.move(Offset(0f, step))
            Key.DirectionDown -> view.move(Offset(0f, -step))
            else -> return@onKeyEvent false
        }
        true
    }

@Composable
internal fun ImageToolbar(
    view: ImageViewport?,
    details: String,
    modes: @Composable () -> Unit = {},
) {
    val colors = LocalIntelliJColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.toolWindowHeader)
            .horizontalScroll(rememberScrollState())
            .height(Dimensions.mainToolbarHeightFilled.dp)
            .padding(horizontal = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes()
        if (view == null) return@Row
        ImageAction("Zoom out", Icons.Default.ZoomOut) { view.zoomBy(1 / ZOOM_STEP) }
        Text(
            "${(view.zoom * 100).roundToInt().coerceAtLeast(1)}%",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
        )
        ImageAction("Zoom in", Icons.Default.ZoomIn) { view.zoomBy(ZOOM_STEP) }
        ImageAction("Fit", selected = view.fitting) { view.reset(actualSize = false) }
        ImageAction("1:1", selected = !view.fitting && view.zoom == 1f) { view.reset(actualSize = true) }
        IntelliJCheckbox(view.checkerboard, { view.checkerboard = it }, label = "Checkerboard")
        Text(
            details,
            modifier = Modifier.padding(start = Spacing.md.dp),
            color = colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun ImageAction(
    label: String,
    icon: ImageVector? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val hint =
        when (label) {
            "Fit" -> "Fit to window (F)"
            "1:1" -> "Actual size (0)"
            else -> label
        }
    ToolWindowTooltip(hint) {
        Box(
            Modifier
                .height(Dimensions.chipHeight.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(if (selected) colors.accentSubtle else Color.Transparent)
                .semantics { this.selected = selected }
                .focusOutline()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (icon == null) {
                Text(label, color = colors.textPrimary, style = MaterialTheme.typography.labelMedium)
            } else {
                Icon(icon, label, Modifier.size(Dimensions.iconLg.dp), tint = colors.textPrimary)
            }
        }
    }
}

@Composable
internal fun ImageCanvas(
    image: ImagePreview,
    name: String,
    view: ImageViewport,
    focus: FocusRequester,
) {
    val source = Size(image.width.toFloat(), image.height.toFloat())
    ImageSurface(source, name, view, focus) { position, zoom ->
        val width = image.width * zoom
        val height = image.height * zoom
        withTransform({
            translate(position.x + width / 2, position.y + height / 2)
            scale(zoom, zoom, Offset.Zero)
            orient(image.origin)
            translate(-image.bitmap.width / 2f, -image.bitmap.height / 2f)
        }) {
            drawImage(
                image.bitmap,
                dstSize = IntSize(image.bitmap.width, image.bitmap.height),
                filterQuality = if (zoom >= 1f) FilterQuality.None else FilterQuality.Low,
            )
        }
    }
}

@Composable
internal fun ImageSurface(
    source: Size,
    name: String,
    view: ImageViewport,
    focus: FocusRequester,
    draw: DrawScope.(Offset, Float) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Canvas(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .semantics { contentDescription = name }
            .onSizeChanged { view.resize(it.toSize(), source) }
            .pointerInput(view) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.first()
                        if (event.type == PointerEventType.Press) focus.requestFocus()
                        if (event.type == PointerEventType.Scroll && change.scrollDelta.y != 0f) {
                            view.zoomBy(ZOOM_STEP.pow(-change.scrollDelta.y.coerceIn(-4f, 4f)), change.position)
                            change.consume()
                        }
                    }
                }
            }.pointerInput(view) {
                detectDragGestures { change, delta ->
                    change.consume()
                    view.move(delta)
                }
            },
    ) {
        val zoom = view.zoom
        val position = view.topLeft
        if (view.checkerboard) {
            val right = position.x + source.width * zoom
            val bottom = position.y + source.height * zoom
            clipRect(position.x, position.y, right, bottom) {
                checkerboard(colors.surface, colors.border)
            }
        }
        draw(position, zoom)
    }
}

private fun DrawScope.checkerboard(
    base: Color,
    alternate: Color,
) {
    drawRect(base)
    val cell =
        Spacing.md.dp
            .toPx()
            .roundToInt()
            .coerceAtLeast(1)
    val tile = Size(cell.toFloat(), cell.toFloat())
    for (y in 0..size.height.toInt() step cell) {
        val start = (y / cell % 2) * cell
        for (x in start..size.width.toInt() step cell * 2) {
            drawRect(alternate, Offset(x.toFloat(), y.toFloat()), tile)
        }
    }
}

/** Rotate or mirror around the center of the raw bitmap, including transposed EXIF orientations. */
private fun DrawTransform.orient(origin: EncodedOrigin) {
    when (origin) {
        EncodedOrigin.TOP_RIGHT -> {
            scale(-1f, 1f, Offset.Zero)
        }

        EncodedOrigin.BOTTOM_RIGHT -> {
            rotate(180f, Offset.Zero)
        }

        EncodedOrigin.BOTTOM_LEFT -> {
            scale(1f, -1f, Offset.Zero)
        }

        EncodedOrigin.LEFT_TOP -> {
            rotate(90f, Offset.Zero)
            scale(1f, -1f, Offset.Zero)
        }

        EncodedOrigin.RIGHT_TOP -> {
            rotate(90f, Offset.Zero)
        }

        EncodedOrigin.RIGHT_BOTTOM -> {
            rotate(90f, Offset.Zero)
            scale(-1f, 1f, Offset.Zero)
        }

        EncodedOrigin.LEFT_BOTTOM -> {
            rotate(-90f, Offset.Zero)
        }

        else -> {
            return
        }
    }
}
