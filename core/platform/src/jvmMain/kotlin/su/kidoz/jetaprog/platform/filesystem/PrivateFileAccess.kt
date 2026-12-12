package su.kidoz.jetaprog.platform.filesystem

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions

/** Restrict a directory or empty staging file before it receives private content. */
internal fun restrictToOwner(path: Path) {
    if (Files.isSymbolicLink(path)) throw IOException("Private storage must not be a symbolic link")
    val posix = Files.getFileAttributeView(path, PosixFileAttributeView::class.java, LinkOption.NOFOLLOW_LINKS)
    if (posix != null) {
        val mode = if (Files.isDirectory(path)) "rwx------" else "rw-------"
        posix.setPermissions(PosixFilePermissions.fromString(mode))
        return
    }
    val view =
        Files.getFileAttributeView(path, AclFileAttributeView::class.java, LinkOption.NOFOLLOW_LINKS)
            ?: throw IOException("This filesystem cannot protect private data")
    val access =
        AclEntry
            .newBuilder()
            .setType(AclEntryType.ALLOW)
            .setPrincipal(view.owner)
            .setPermissions(AclEntryPermission.entries.toSet())
            .build()
    view.acl = listOf(access)
}
