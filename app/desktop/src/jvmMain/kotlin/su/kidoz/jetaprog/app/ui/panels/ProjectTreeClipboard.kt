package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.asAwtTransferable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File

/** Use the native file list so other desktop applications can paste the same selection. */
internal class ProjectFileList(
    private val files: List<File>,
) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.javaFileListFlavor

    override fun getTransferData(flavor: DataFlavor): List<File> {
        if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
        return files
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun Clipboard.copyProjectFiles(
    files: List<File>,
    onMessage: (String) -> Unit,
) {
    if (files.isEmpty()) return
    try {
        setClipEntry(ClipEntry(ProjectFileList(files)))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        onMessage("Could not copy files to the clipboard. ${error.message}")
    }
}

/** Plain clipboard text is never interpreted as a filesystem path. */
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun Clipboard.projectFiles(onMessage: (String) -> Unit): List<File> =
    try {
        val source = getClipEntry()?.asAwtTransferable
        val files =
            withContext(Dispatchers.IO) {
                val flavor = DataFlavor.javaFileListFlavor
                if (source == null || !source.isDataFlavorSupported(flavor)) return@withContext emptyList()
                val entries = source.getTransferData(flavor) as? List<*>
                entries.orEmpty().filterIsInstance<File>().distinct()
            }
        if (files.isEmpty()) onMessage("Copy files or folders before pasting into the project.")
        files
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        onMessage("Could not read files from the clipboard. ${error.message}")
        emptyList()
    }
