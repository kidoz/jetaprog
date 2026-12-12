package su.kidoz.jetaprog.common

import java.io.File
import java.net.URI
import java.nio.file.Path

/** Encodes the path without consulting the filesystem or resolving links. */
public actual fun fileUri(path: String): String {
    val absolute =
        Path
            .of(path)
            .toAbsolutePath()
            .normalize()
            .toString()
            .replace(File.separatorChar, '/')
    val rooted = if (absolute.startsWith('/')) absolute else "/$absolute"
    return URI("file", "", rooted, null).toASCIIString()
}

/** Decode exactly once, including escaped percent signs. */
public actual fun String.filePath(): String {
    if (!startsWith("file:")) return this
    return Path.of(URI(this)).normalize().toString()
}
