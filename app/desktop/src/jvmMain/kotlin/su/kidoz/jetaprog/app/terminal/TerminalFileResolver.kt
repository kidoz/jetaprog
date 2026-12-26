package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal data class TerminalFileMatches(
    val paths: List<Path>,
    val complete: Boolean = true,
)

/** No filesystem access during grid updates. Only explicit activation can walk the project. */
internal class TerminalFileResolver(
    private val project: String,
    private val launchDirectory: String,
    private val shellIntegration: Boolean,
) {
    suspend fun resolve(
        hit: TerminalFileHit,
        selected: Path? = null,
    ): TerminalFileMatches =
        withContext(Dispatchers.IO) {
            val empty = TerminalFileMatches(emptyList())
            try {
                val root = Path.of(project).toAbsolutePath().normalize()
                val realRoot = root.toRealPath()
                val reported = hit.directory?.let { localPath(it) ?: return@withContext empty }
                val path = localPath(hit.path) ?: return@withContext empty
                if (selected == null && hit.search) {
                    val result = search(realRoot, path.toString())
                    return@withContext result.copy(paths = result.paths.map { root.resolve(realRoot.relativize(it)) })
                }
                val candidates =
                    when {
                        selected != null -> {
                            listOf(selected)
                        }

                        path.isAbsolute -> {
                            listOf(path)
                        }

                        else -> {
                            val cwd = reported?.takeIf { shellIntegration } ?: localPath(launchDirectory)
                            listOfNotNull(cwd?.takeIf { it.isAbsolute }?.resolve(path), root.resolve(path))
                        }
                    }
                TerminalFileMatches(candidates.mapNotNull { it.projectFile(root, realRoot) }.distinct())
            } catch (_: IOException) {
                empty
            } catch (_: SecurityException) {
                empty
            } catch (_: InvalidPathException) {
                empty
            }
        }

    private fun Path.projectFile(
        root: Path,
        realRoot: Path,
    ): Path? {
        val candidate = normalize()
        if (!candidate.startsWith(root) && !candidate.startsWith(realRoot)) return null
        val real =
            try {
                candidate.toRealPath()
            } catch (_: IOException) {
                return null
            }
        if (!real.startsWith(realRoot) || !Files.isRegularFile(real)) return null
        return root.resolve(realRoot.relativize(real))
    }

    private suspend fun search(
        root: Path,
        name: String,
    ): TerminalFileMatches {
        val context = kotlin.coroutines.coroutineContext
        val matches = mutableListOf<Path>()
        var complete = true
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(
                    dir: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    context.ensureActive()
                    if (dir != root &&
                        dir.fileName.toString() in ignoredDirectories
                    ) {
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    context.ensureActive()
                    if (attrs.isRegularFile && file.fileName.toString() == name) {
                        matches.add(file)
                        if (matches.size >= MAX_MATCHES) {
                            complete = false
                            return FileVisitResult.TERMINATE
                        }
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(
                    file: Path,
                    exc: IOException,
                ): FileVisitResult {
                    complete = false
                    return FileVisitResult.CONTINUE
                }
            },
        )
        return TerminalFileMatches(matches.sorted(), complete)
    }

    private companion object {
        const val MAX_MATCHES = 100
        val ignoredDirectories = ScanExclusions.EXCLUDED_DIRECTORY_NAMES + setOf("__pycache__", ".venv", "venv")
    }
}

private val machineName by lazy { runCatching { InetAddress.getLocalHost().hostName }.getOrNull() }
private val windowsDrive = Regex("""^[a-zA-Z]:/""")

internal fun localPath(value: String): Path? {
    val uri = value.startsWith("file:", ignoreCase = true)
    var path =
        if (uri) {
            val parsed = runCatching { URI(value) }.getOrNull() ?: return null
            val host = parsed.rawAuthority
            if (!host.isNullOrEmpty() && !host.equals("localhost", true) && !host.equals(machineName, true)) return null
            if (parsed.isOpaque || parsed.query != null || parsed.fragment != null) return null
            parsed.path ?: return null
        } else {
            value
        }
    path = path.replace('\\', '/')
    if (uri && windowsDrive.containsMatchIn(path.removePrefix("/"))) path = path.removePrefix("/")
    if (path.startsWith("//") || path.any { it.isISOControl() }) return null
    if (windowsDrive.containsMatchIn(path) && File.separatorChar != '\\') return null
    if (':' in windowsDrive.replaceFirst(path, "")) return null
    if (File.separatorChar == '\\' && path.startsWith('/')) return null
    return Path.of(path).takeIf { !uri || it.isAbsolute }
}
