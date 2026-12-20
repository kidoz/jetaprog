package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.image.ImagePreviewException
import su.kidoz.jetaprog.app.image.SvgPreview
import su.kidoz.jetaprog.app.image.SvgRegion
import su.kidoz.jetaprog.app.image.parseSvgPreview
import su.kidoz.jetaprog.app.image.svgRenderer
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.SvgViewMode
import kotlin.math.roundToInt

@Composable
internal fun SvgEditor(
    state: EditorState,
    onMode: (SvgViewMode) -> Unit,
    modifier: Modifier,
    focusRequest: Int,
    onFocusRequestHandled: () -> Unit,
    code: @Composable () -> Unit,
) {
    val tab = checkNotNull(state.activeTab)
    val image = tab.svgMode == SvgViewMode.IMAGE
    val viewports = rememberWorkspaceViewports()
    val view = remember(tab.uri, viewports) { viewports.images.getOrPut(tab.uri) { ImageViewport() } }
    val colors = LocalIntelliJColors.current
    Column(Modifier.fillMaxSize().background(colors.editorBackground)) {
        var details by remember(tab.uri, state.documentVersion) { mutableStateOf("SVG") }
        ImageToolbar(view.takeIf { image }, details) {
            ImageAction("Image", selected = image) { onMode(SvgViewMode.IMAGE) }
            ImageAction("Code", selected = !image) { onMode(SvgViewMode.CODE) }
        }
        if (image) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(focusRequest) {
                if (focusRequest != 0) {
                    focus.requestFocus()
                    onFocusRequestHandled()
                }
            }
            Box(
                modifier
                    .fillMaxSize()
                    .focusRequester(focus)
                    .imageKeys(view)
                    .focusable(),
                contentAlignment = Alignment.Center,
            ) {
                key(tab.uri, state.documentVersion, state.content) {
                    SvgCanvas(
                        tab.name,
                        state.content,
                        view,
                        focus,
                        onSize = { details = "SVG  ·  ${it.width.roundToInt()} × ${it.height.roundToInt()}" },
                        openCode = { onMode(SvgViewMode.CODE) },
                    )
                }
            }
        } else {
            code()
        }
    }
}

private class SvgFrame(
    val region: SvgRegion,
    val bitmap: ImageBitmap,
) : AutoCloseable {
    override fun close() = bitmap.asSkiaBitmap().close()
}

@Composable
private fun SvgCanvas(
    name: String,
    source: String,
    view: ImageViewport,
    focus: FocusRequester,
    onSize: (Size) -> Unit,
    openCode: () -> Unit,
) {
    var viewport by remember { mutableStateOf(Size.Zero) }
    var preview by remember { mutableStateOf<SvgPreview?>(null) }
    var frame by remember { mutableStateOf<SvgFrame?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            val initial = snapshotFlow { viewport }.first { !it.isEmpty() }
            val svg = withContext(svgRenderer) { parseSvgPreview(source, initial) }
            view.resize(viewport, svg.size)
            preview = svg
            onSize(svg.size)
            snapshotFlow { svg.region(view.frame, view.topLeft, view.zoom) }.collectLatest { region ->
                var pending: SvgFrame? = null
                try {
                    withContext(svgRenderer) { pending = SvgFrame(region, svg.render(region)) }
                    val previous = frame
                    frame = pending
                    pending = null
                    previous?.close()
                    error = null
                } catch (failure: ImagePreviewException) {
                    error = failure.message
                } finally {
                    pending?.close()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = (failure as? ImagePreviewException)?.message ?: "Unable to render this SVG."
        } finally {
            frame?.close()
            frame = null
        }
    }
    val colors = LocalIntelliJColors.current
    Box(
        Modifier.fillMaxSize().onSizeChanged { viewport = it.toSize() },
        contentAlignment = Alignment.Center,
    ) {
        val message = error
        val svg = preview
        if (svg != null) {
            ImageSurface(svg.size, name, view, focus) { position, zoom ->
                val current = frame
                if (current != null && message == null) {
                    // Transform the previous crop during a gesture until the new pixels arrive.
                    val scale = zoom / current.region.zoom
                    val offset = position - current.region.origin * scale
                    clipRect(
                        position.x,
                        position.y,
                        position.x + svg.size.width * zoom,
                        position.y + svg.size.height * zoom,
                    ) {
                        withTransform({
                            translate(offset.x, offset.y)
                            scale(scale, scale, Offset.Zero)
                        }) { drawImage(current.bitmap) }
                    }
                }
            }
        }
        if (message != null) {
            Column(
                Modifier.background(colors.editorBackground).padding(Spacing.lg.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            ) {
                Text(message, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
                IntelliJButton("Open Code", openCode)
            }
        } else if (frame == null) {
            Text("Loading image…", color = colors.textSecondary)
        }
    }
}
