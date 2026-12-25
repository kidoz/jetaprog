package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import su.kidoz.jetaprog.app.image.ImageComparison
import su.kidoz.jetaprog.app.image.ImagePreview
import su.kidoz.jetaprog.app.image.load
import su.kidoz.jetaprog.app.ui.editor.ImageCanvas
import su.kidoz.jetaprog.app.ui.editor.ImageControls
import su.kidoz.jetaprog.app.ui.editor.ImageToolbar
import su.kidoz.jetaprog.app.ui.editor.ImageViewport
import su.kidoz.jetaprog.app.ui.editor.imageKeys
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ImageDiff(
    target: ImageComparison,
    revision: Long,
    stacked: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val views =
        remember(target) {
            val controls = ImageControls()
            target.sides.map { ImageViewport(controls) }
        }
    key(target, revision) {
        var images by remember { mutableStateOf<List<ImagePreview>>(emptyList()) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            try {
                images = target.load()
                awaitCancellation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = "Binary file · " + (failure.message ?: "Image preview unavailable.")
            } finally {
                images.forEach(ImagePreview::close)
            }
        }
        if (images.isEmpty()) {
            Text(error ?: "Loading images…", color = colors.textSecondary, modifier = Modifier.padding(Spacing.md.dp))
        } else {
            Column(Modifier.fillMaxSize().background(colors.editorBackground)) {
                ImageToolbar(views.first(), "Shared zoom")
                BoxWithConstraints(Modifier.weight(1f)) {
                    val pane: @Composable (Int, Modifier) -> Unit = { i, modifier ->
                        val image = images[i]
                        val focus = remember { FocusRequester() }
                        val label = target.sides[i].label
                        Column(modifier.focusRequester(focus).imageKeys(views[i]).focusable()) {
                            Text(
                                "$label · ${image.width} × ${image.height} · ${image.bytes} bytes",
                                color = colors.textPrimary,
                                modifier = Modifier.padding(Spacing.sm.dp),
                            )
                            ImageCanvas(image, label + " · " + target.sides[i].path, views[i], focus)
                        }
                    }
                    if (stacked || maxWidth < Dimensions.popupSearchWidth.dp) {
                        Column(Modifier.fillMaxSize()) { images.indices.forEach { pane(it, Modifier.weight(1f)) } }
                    } else {
                        Row(Modifier.fillMaxSize()) { images.indices.forEach { pane(it, Modifier.weight(1f)) } }
                    }
                }
            }
        }
    }
}
