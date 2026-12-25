package su.kidoz.jetaprog.app.ui

import androidx.compose.ui.platform.UriHandler
import su.kidoz.jetaprog.app.image.isImageFile
import java.io.File
import java.net.URI

private val lineSuffix = Regex(""":([1-9]\d*)(?::[1-9]\d*)?$""")
private val lineFragment = Regex("""L([1-9]\d*)(?:C\d+)?(?:-L?\d+(?:C\d+)?)?""")

/** Only browser and email links leave the IDE. Resolve local links before opening them in an editor. */
internal class ProjectUriHandler(
    private val external: UriHandler,
    private val root: File? = null,
    private val document: () -> File? = { null },
    private val open: (File) -> Unit = {},
    private val blocked: () -> Unit = {},
    private val openLocation: ((File, Int?) -> Unit)? = null,
) : UriHandler {
    /** Agent replies refer to their own checkout, independently of the active editor tab. */
    fun forAgent(
        workspace: String,
        onOpen: (File, Int?) -> Unit,
    ): ProjectUriHandler =
        ProjectUriHandler(
            external,
            root = workspace.takeIf { it.isNotBlank() }?.let(::File),
            blocked = blocked,
            openLocation = onOpen,
        )

    override fun openUri(uri: String) {
        val raw = uri.trim()
        // A root-level filename with a line suffix otherwise parses as a URI scheme.
        val relative =
            openLocation != null && '/' !in raw && '.' in raw.substringBefore(':') &&
                lineSuffix.containsMatchIn(raw)
        val target = runCatching { URI(if (relative) "./$raw" else raw) }.getOrNull() ?: return blocked()
        when (target.scheme?.lowercase()) {
            "http", "https" -> if (!target.host.isNullOrBlank()) external.openUri(target.toASCIIString()) else blocked()
            "mailto" -> if (target.isOpaque) external.openUri(target.toASCIIString()) else blocked()
            null, "file" -> openLocal(target)
            else -> blocked()
        }
    }

    /** Resolve passive preview images without opening a link or contacting an external host. */
    fun previewImage(source: String): File? =
        runCatching {
            val uri = URI(source.replace(" ", "%20"))
            if (uri.scheme != null || uri.rawAuthority != null) return null
            val project = root?.toPath()?.toRealPath() ?: return null
            val file = local(uri, uri.path)?.toPath()?.toRealPath() ?: return null
            file.toFile().takeIf { file.startsWith(project) && isImageFile(it.name) }
        }.getOrNull()

    private fun openLocal(uri: URI) {
        val path = uri.path ?: return blocked()
        val suffix = if (openLocation != null) lineSuffix.find(path) else null
        val name = path.substring(0, suffix?.range?.first ?: path.length)
        val file = runCatching { local(uri, name) }.getOrNull() ?: return blocked()
        if (openLocation == null) return open(file)
        val fragment = uri.fragment?.let(lineFragment::matchEntire)
        openLocation(file, (fragment ?: suffix)?.groupValues?.get(1)?.toIntOrNull())
    }

    private fun local(
        uri: URI,
        path: String,
    ): File? {
        val project = root?.canonicalFile ?: return null
        if (uri.rawAuthority != null || path.isBlank() || path.startsWith("//") || '\\' in path) return null
        val file =
            if (uri.scheme != null || (openLocation != null && path.startsWith('/'))) {
                File(URI("file", null, path, null))
            } else {
                if (path.startsWith('/') || ':' in path) return null
                val base = document()?.canonicalFile?.takeIf { it.startsWith(project) }?.parentFile ?: project
                base.resolve(path)
            }
        return file.canonicalFile.takeIf { it.startsWith(project) && it.isFile }
    }
}
