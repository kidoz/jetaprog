package su.kidoz.jetaprog.plugins.support

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LibraryDocument
import java.nio.file.Files
import java.nio.file.Path

/** Never turn arbitrary file URIs, including linked project sources, into library snapshots. */
internal fun isRoslynLibrary(uri: String): Boolean =
    uri.startsWith("file://") && "/MetadataAsSource/" in uri && uri.endsWith(".cs", ignoreCase = true) &&
        libraryPath(uri, "MetadataAsSource") != null

private fun libraryPath(
    uri: String,
    folder: String,
): Path? =
    runCatching {
        if (!uri.startsWith("file://")) return null
        val file = Path.of(uri.filePath()).toRealPath()
        val root = Path.of(System.getProperty("java.io.tmpdir")).toRealPath().resolve(folder)
        file.takeIf { it.startsWith(root) && it.toString().endsWith(".cs", true) && Files.isRegularFile(it) }
    }.getOrNull()

internal suspend fun readCSharpLibrary(document: LibraryDocument): String? =
    withContext(Dispatchers.IO) {
        val folder = if (document.owner == "ilspy") "jetaprog-decompiled" else "MetadataAsSource"
        val file = libraryPath(document.uri, folder) ?: return@withContext null
        val limit = 4 * 1024 * 1024
        Files.newInputStream(file).use { stream ->
            stream
                .readNBytes(limit + 1)
                .takeIf { it.size <= limit }
                ?.decodeToString()
                ?.removePrefix("\uFEFF")
        }
    }
