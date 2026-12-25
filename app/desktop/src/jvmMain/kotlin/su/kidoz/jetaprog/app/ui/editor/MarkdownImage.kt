package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.image.ImagePreview
import su.kidoz.jetaprog.app.image.loadImagePreview
import su.kidoz.jetaprog.app.ui.ProjectUriHandler
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

internal data class PreviewImageSpec(
    val source: String,
    val alt: String,
    val width: Int? = null,
    val centered: Boolean = false,
)

private val paragraph = Regex("""<p\b([^>]*)>([\s\S]*)</p>""", RegexOption.IGNORE_CASE)
private val image = Regex("""<img\s+([^<>]+)>""", RegexOption.IGNORE_CASE)
private val attribute = Regex("""([\w-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")

private fun attributes(source: String): Map<String, String> =
    attribute.findAll(source).associate {
        it.groupValues[1].lowercase() to (it.groups[2] ?: it.groups[3] ?: it.groups[4])!!.value
    }

/** Only a standalone image, optionally wrapped in a paragraph. Never interpret arbitrary HTML. */
internal fun htmlImage(html: String): PreviewImageSpec? {
    val wrapper = paragraph.matchEntire(html)
    val tag = image.matchEntire(wrapper?.groupValues?.get(2)?.trim() ?: html) ?: return null
    val values = attributes(tag.groupValues[1])
    val source = values["src"]?.takeIf { it.isNotBlank() } ?: return null
    val alignment = wrapper?.let { attributes(it.groupValues[1])["align"] } ?: values["align"]
    return PreviewImageSpec(
        source = source,
        alt = values["alt"]?.takeIf { it.isNotBlank() } ?: "Image",
        width = values["width"]?.toIntOrNull()?.takeIf { it > 0 },
        centered = alignment.equals("center", ignoreCase = true),
    )
}

@Composable
internal fun PreviewImage(
    spec: PreviewImageSpec,
    handler: ProjectUriHandler,
) {
    key(handler, spec.source) {
        var preview by remember { mutableStateOf<ImagePreview?>(null) }
        LaunchedEffect(Unit) {
            try {
                val file = withContext(Dispatchers.IO) { handler.previewImage(spec.source) } ?: return@LaunchedEffect
                loadImagePreview(file.toPath()).use {
                    preview = it
                    awaitCancellation()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Incomplete paths and unreadable files keep their alt text while editing.
            }
        }
        Box(
            Modifier.fillMaxWidth(),
            contentAlignment = if (spec.centered) Alignment.Center else Alignment.CenterStart,
        ) {
            val current = preview
            if (current == null) {
                Text(spec.alt, color = LocalIntelliJColors.current.textSecondary)
            } else {
                Image(
                    bitmap = current.bitmap,
                    contentDescription = spec.alt,
                    modifier =
                        Modifier
                            .sizeIn(maxWidth = (spec.width ?: current.bitmap.width).dp, maxHeight = 4096.dp)
                            .aspectRatio(current.bitmap.width.toFloat() / current.bitmap.height),
                )
            }
        }
    }
}
