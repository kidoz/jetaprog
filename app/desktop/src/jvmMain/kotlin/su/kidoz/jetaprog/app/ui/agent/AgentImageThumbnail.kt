package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.decodeImageThumbnail

// Limit concurrent full-resolution decode buffers across the composer and inspector.
private val thumbnailDispatcher = Dispatchers.Default.limitedParallelism(1)

/** A replaced attachment starts with its own placeholder, even when it occupies the same slot. */
@Composable
internal fun rememberImageThumbnail(base64Data: String): ImageBitmap? =
    key(base64Data) {
        produceState<ImageBitmap?>(null) {
            value = withContext(thumbnailDispatcher) { decodeImageThumbnail(base64Data) }
        }.value
    }
