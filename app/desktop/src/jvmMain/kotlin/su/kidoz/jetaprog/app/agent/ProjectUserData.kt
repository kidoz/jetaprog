package su.kidoz.jetaprog.app.agent

import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.security.MessageDigest

/** User-managed data has a separate namespace for each canonical project root. */
internal fun projectUserData(projectPath: String): File {
    val root = File(projectPath).canonicalPath
    val key = MessageDigest.getInstance("SHA-256").digest(root.encodeToByteArray()).toHexString()
    return File(JvmSettingsStorage().getPath(SettingsScope.IDE)).resolveSibling("projects/$key")
}

/** Keep the virtual filesystem used by in-memory hosts, restrict real local files. */
internal fun FileSystem.forUserData(): FileSystem =
    if (this is JvmFileSystem) JvmFileSystem(privateStorage = true) else this
