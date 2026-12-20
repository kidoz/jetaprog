package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.keymap.KeymapFile
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Path

/** Keeps the reviewed snapshot and overwrite prompt together for both preset and selection exports. */
internal class KeymapTransfer(
    private val scope: CoroutineScope,
    private val file: KeymapFile,
    private val selectionOnly: Boolean = false,
) {
    var busy by mutableStateOf(false)
        private set
    var replace by mutableStateOf<Path?>(null)
        private set
    private var error by mutableStateOf<String?>(null)
    private var exported by mutableStateOf<String?>(null)

    fun importFile(
        chooseFile: (String?) -> Path?,
        onImport: (KeymapFile, List<String>) -> Unit,
    ) {
        val path = chooseFile(null) ?: return
        transfer(path) { notices ->
            val imported = withContext(Dispatchers.IO) { KeymapFile.read(path, notices::add) }
            onImport(imported, notices)
        }
    }

    fun export(
        extension: String,
        chooseFile: (String?) -> Path?,
    ) {
        val path = chooseFile("${file.name}.$extension") ?: return
        write(path, overwrite = false)
    }

    private fun write(
        path: Path,
        overwrite: Boolean,
    ) {
        transfer(path) { notices ->
            withContext(Dispatchers.IO) {
                file.write(path, replace = overwrite, selectionOnly = selectionOnly, warn = notices::add)
            }
            exported = (listOf("Exported ${path.fileName}") + notices).joinToString(" · ")
        }
    }

    private fun transfer(
        path: Path,
        operation: suspend (MutableList<String>) -> Unit,
    ) {
        replace = null
        error = null
        exported = null
        busy = true
        scope.launch {
            try {
                operation(mutableListOf())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: FileAlreadyExistsException) {
                replace = path
            } catch (failure: Exception) {
                error = failure.message ?: "Could not read or write this keymap."
            } finally {
                busy = false
            }
        }
    }

    fun cancelReplacement() {
        replace = null
    }

    @Composable
    fun ConfirmReplacement() {
        val path = replace ?: return
        ConfirmAction("Replace “${path.fileName}”?", "Replace", ::cancelReplacement) {
            write(path, overwrite = true)
        }
    }

    @Composable
    fun Feedback() {
        val colors = LocalIntelliJColors.current
        error?.let { Text(it, color = colors.error, fontSize = 12.sp, maxLines = 2) }
        exported?.let { Text(it, color = colors.textSecondary, fontSize = 12.sp) }
    }
}
