package su.kidoz.jetaprog.settings.window

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.settings.storage.JvmIdeHome
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private val logger = KotlinLogging.logger {}

/**
 * The restorable geometry of the IDE's main window, in screen coordinates.
 *
 * The bounds describe the window while it floats (neither maximized nor fullscreen), in the
 * same units Compose's `WindowState` uses on the desktop. They are plain numbers so the
 * settings module stays independent of any UI toolkit.
 *
 * @property x Left edge of the floating window in virtual-screen coordinates.
 * @property y Top edge of the floating window in virtual-screen coordinates.
 * @property width Width of the floating window.
 * @property height Height of the floating window.
 * @property maximized Whether the window should open maximized.
 */
@Serializable
public data class WindowBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val maximized: Boolean = false,
)

/**
 * IDE-scoped persistence for the main window's size and position.
 *
 * Backed by a single JSON file (`config/window-state.json`) under the IDE home, next to the
 * recent-projects list. Window geometry belongs to the machine it was used on, so it is kept
 * apart from the user-level [su.kidoz.jetaprog.settings.model.AllSettings], which are meant to
 * travel between machines.
 *
 * @param file The JSON file to read and write.
 */
public class WindowStateStore(
    private val file: File = File(JvmIdeHome.current(), STORE_PATH),
) {
    private val mutex = Mutex()
    private val json =
        Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

    /** The bounds this run loaded or wrote last. Guarded by [mutex] once the app is running. */
    private var persisted: WindowBounds? = null

    /**
     * Reads the stored bounds.
     *
     * Blocks on purpose: the caller needs the result before the window's first frame is
     * composed. Returns null when nothing usable is stored.
     */
    public fun load(): WindowBounds? {
        val stored =
            runCatching {
                if (file.exists()) json.decodeFromString<WindowBounds>(file.readText()) else null
            }.onFailure { error ->
                logger.warn(error) {
                    "Failed to read the window state from ${file.path}; opening with the default placement"
                }
            }.getOrNull()
        persisted = stored
        return stored
    }

    /**
     * Stores [bounds], replacing the file atomically so an interrupted write cannot leave a
     * truncated file behind.
     *
     * Storing bounds that are already on disk does nothing.
     */
    public suspend fun save(bounds: WindowBounds): Result<Unit> =
        mutex.withLock {
            if (bounds == persisted) {
                return@withLock Result.success(Unit)
            }
            withContext(Dispatchers.IO) { runCatching { write(bounds) } }
                .onSuccess { persisted = bounds }
                .onFailure { error -> logger.warn(error) { "Failed to store the window state in ${file.path}" } }
        }

    private fun write(bounds: WindowBounds) {
        file.parentFile?.mkdirs()
        val temporaryFile = File(file.parentFile, "${file.name}.tmp")
        temporaryFile.writeText(json.encodeToString(bounds))
        try {
            Files.move(
                temporaryFile.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                temporaryFile.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private companion object {
        const val STORE_PATH = "config/window-state.json"
    }
}
