package su.kidoz.jetaprog.app.ui

import androidx.compose.ui.platform.UriHandler
import java.io.File
import java.net.URI

/** Only browser and email links leave the IDE. Resolve local links before opening them in an editor. */
internal class ProjectUriHandler(
    private val external: UriHandler,
    private val root: File? = null,
    private val document: () -> File? = { null },
    private val open: (File) -> Unit = {},
    private val blocked: () -> Unit = {},
) : UriHandler {
    override fun openUri(uri: String) {
        val target = runCatching { URI(uri.trim()) }.getOrNull() ?: return blocked()
        when (target.scheme?.lowercase()) {
            "http", "https" -> if (!target.host.isNullOrBlank()) external.openUri(target.toASCIIString()) else blocked()
            "mailto" -> if (target.isOpaque) external.openUri(target.toASCIIString()) else blocked()
            null, "file" -> runCatching { local(target) }.getOrNull()?.let(open) ?: blocked()
            else -> blocked()
        }
    }

    private fun local(uri: URI): File? {
        val project = root?.canonicalFile ?: return null
        val path = uri.path ?: return null
        if (uri.rawAuthority != null || path.isBlank() || path.startsWith("//") || '\\' in path) return null
        val file =
            if (uri.scheme == null) {
                if (path.startsWith('/') || ':' in path) return null
                val base = document()?.canonicalFile?.takeIf { it.startsWith(project) }?.parentFile ?: project
                base.resolve(path)
            } else {
                File(URI("file", null, path, null))
            }
        return file.canonicalFile.takeIf { it.startsWith(project) && it.isFile }
    }
}
