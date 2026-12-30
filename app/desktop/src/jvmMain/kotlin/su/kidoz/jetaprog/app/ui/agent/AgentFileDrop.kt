@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.draganddrop.awtTransferable
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File

internal class ProjectFileTransfer(
    private val file: File,
) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.javaFileListFlavor

    override fun getTransferData(flavor: DataFlavor): Any {
        if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
        return listOf(file)
    }
}

internal fun Modifier.projectFileDrag(file: File): Modifier =
    dragAndDropSource {
        DragAndDropTransferData(
            transferable = DragAndDropTransferable(ProjectFileTransfer(file)),
            supportedActions = listOf(DragAndDropTransferAction.Copy),
        )
    }

internal fun Transferable.droppedPaths(): List<String> =
    runCatching {
        (getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)
            .orEmpty()
            .filterIsInstance<File>()
            .filter { it.isAbsolute }
            .map { it.path }
    }.getOrDefault(emptyList())

@Composable
internal fun Modifier.agentFileDrop(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    highlight: (Boolean) -> Unit,
): Modifier {
    val send by rememberUpdatedState(dispatch)
    val record = state.activeRecordId
    val owner = state.workspacePath
    val target =
        remember(record, owner) {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) = highlight(true)

                override fun onExited(event: DragAndDropEvent) = highlight(false)

                override fun onEnded(event: DragAndDropEvent) = highlight(false)

                override fun onDrop(event: DragAndDropEvent): Boolean {
                    highlight(false)
                    val paths = event.awtTransferable.droppedPaths()
                    if (paths.isEmpty()) return false
                    send(AgentIntent.AttachPaths(paths, record))
                    return true
                }
            }
        }
    return dragAndDropTarget(
        shouldStartDragAndDrop = { it.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) },
        target = target,
    )
}
