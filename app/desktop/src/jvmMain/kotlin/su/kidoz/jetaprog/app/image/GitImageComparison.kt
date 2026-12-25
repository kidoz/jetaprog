package su.kidoz.jetaprog.app.image

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.vcs.VcsChangeType
import su.kidoz.jetaprog.vcs.VcsSystem
import java.nio.file.Files
import java.nio.file.Path

internal data class ImageSide(
    val label: String,
    val path: String,
    val blob: String?,
)

internal data class ImageComparison(
    val root: String,
    val sides: List<ImageSide>,
)

internal fun VcsState.imageComparison(): ImageComparison? {
    if (system != VcsSystem.GIT || repositoryPath.isBlank()) return null
    val change = selected
    val file = selectedCommitFile
    val path = change?.path ?: file?.path ?: return null
    if (!isImageFile(path)) return null
    val type = change?.type ?: file?.type ?: return null
    val original = change?.originalPath ?: file?.originalPath ?: path
    val hash = selectedCommit?.takeIf { change == null }?.hash
    val before =
        when {
            hash != null -> ImageSide("${hash.take(8)}^", original, "$hash^:$original")
            change?.staged == true -> ImageSide("HEAD", original, "HEAD:$original")
            else -> ImageSide("Index", original, ":$original")
        }
    val after =
        when {
            hash != null -> ImageSide(hash.take(8), path, "$hash:$path")
            change?.staged == true -> ImageSide("Index", path, ":$path")
            else -> ImageSide("Working tree", path, null)
        }
    return ImageComparison(
        repositoryPath,
        buildList {
            if (type != VcsChangeType.ADDED && type != VcsChangeType.UNTRACKED) add(before)
            if (type != VcsChangeType.DELETED) add(after)
        },
    )
}

private const val GIT_IMAGE_TIMEOUT_MS = 10000L
private val imageDiffReader = Dispatchers.IO.limitedParallelism(1)

/** The caller owns all returned native bitmaps. Release partially decoded pairs on cancellation. */
internal suspend fun ImageComparison.load(): List<ImagePreview> {
    val loaded = mutableListOf<ImagePreview>()
    try {
        withContext(imageDiffReader) {
            var bytesLeft = MAX_BYTES
            var pixelsLeft = MAX_PIXELS
            val directory = Path.of(root).toRealPath()
            for (side in sides) {
                val bytes =
                    if (side.blob == null) {
                        val file = directory.resolve(side.path).toRealPath()
                        check(file.startsWith(directory) && Files.isRegularFile(file)) { "Image outside repository." }
                        Files.newInputStream(file).use { it.readNBytes(bytesLeft + 1) }
                    } else {
                        readBlob(directory, side.blob, bytesLeft)
                    }
                check(bytes.size <= bytesLeft) { "Combined image size exceeds 32 MiB." }
                val image = decodeImage(bytes, pixelBudget = pixelsLeft)
                loaded += image
                bytesLeft -= bytes.size
                pixelsLeft -= image.width.toLong() * image.height
            }
        }
        return loaded
    } catch (failure: Throwable) {
        loaded.forEach(ImagePreview::close)
        throw failure
    }
}

/** Text process output cannot preserve a binary Git blob. Bound both the stream and child lifetime. */
private suspend fun readBlob(
    directory: Path,
    blob: String,
    limit: Int,
): ByteArray =
    coroutineScope {
        val process =
            ProcessBuilder("git", "--no-optional-locks", "cat-file", "blob", blob)
                .directory(directory.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .apply { environment()["GIT_NO_LAZY_FETCH"] = "1" }
                .start()
        val timeout =
            launch(Dispatchers.IO) {
                try {
                    delay(GIT_IMAGE_TIMEOUT_MS)
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                }
            }
        try {
            process.outputStream.close()
            val bytes = process.inputStream.use { it.readNBytes(limit + 1) }
            check(bytes.size <= limit) { "Combined image size exceeds 32 MiB." }
            check(process.waitFor() == 0) { "Image revision unavailable." }
            bytes
        } finally {
            timeout.cancel()
            if (process.isAlive) process.destroyForcibly()
        }
    }
