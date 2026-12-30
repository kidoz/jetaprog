@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File

/** In-window drags never export a file or rely on a platform drag session. */
internal class AgentFileDrag {
    var target: ComposerDropZone? = null
}

internal val LocalAgentFileDrag = staticCompositionLocalOf<AgentFileDrag?> { null }

internal class ComposerDropZone(
    val highlight: (Boolean) -> Unit,
    val attach: (String) -> Unit,
) {
    var bounds = Rect.Zero
    private var cancelRelease: (() -> Unit)? = null

    fun cancelPendingRelease() {
        cancelRelease?.invoke()
        cancelRelease = null
    }

    // Compose can synthesize an up at the origin while AWT is still dragging.
    // Listen only on the originating canvas, until its release or the next press.
    fun awaitRelease(
        press: MouseEvent,
        start: Offset,
        scale: Float,
        path: String,
    ) {
        cancelPendingRelease()
        val listener =
            object : MouseAdapter() {
                override fun mousePressed(event: MouseEvent) = cancelPendingRelease()

                override fun mouseReleased(event: MouseEvent) {
                    cancelPendingRelease()
                    val delta = Offset((event.x - press.x) * scale, (event.y - press.y) * scale)
                    if (event.button == MouseEvent.BUTTON1 && bounds.contains(start + delta)) attach(path)
                }
            }
        press.component.addMouseListener(listener)
        cancelRelease = { press.component.removeMouseListener(listener) }
    }
}

@Composable
internal fun Modifier.projectFileDrag(file: File): Modifier {
    val drag = LocalAgentFileDrag.current ?: return this
    val origin = remember(file) { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { origin.value = it }.pointerInput(file, drag) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val zone = drag.target ?: return@awaitEachGesture
            val press = currentEvent.awtEventOrNull
            var moved = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val source = origin.value?.takeIf { it.isAttached } ?: break
                    if (zone !== drag.target || change.isConsumed) break
                    if (event.type == PointerEventType.Release && event.buttons.isPrimaryPressed && press != null) {
                        change.consume()
                        zone.awaitRelease(press, source.localToWindow(down.position), density, file.path)
                        break
                    }
                    // A desktop pointer may reach the destination in a single coalesced event.
                    moved = moved || (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                    if (moved) {
                        change.consume()
                        val inside = zone.bounds.contains(source.localToWindow(change.position))
                        zone.highlight(inside)
                        if (inside && event.type == PointerEventType.Release) zone.attach(file.path)
                    }
                    if (event.type == PointerEventType.Release) break
                }
            } finally {
                if (moved) zone.highlight(false)
            }
        }
    }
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
    val drag = LocalAgentFileDrag.current
    val zone =
        remember(owner, record) {
            ComposerDropZone(highlight) { path -> send(AgentIntent.AttachPaths(listOf(path), record)) }
        }
    DisposableEffect(drag, zone) {
        drag?.target = zone
        onDispose {
            zone.cancelPendingRelease()
            if (drag?.target === zone) drag.target = null
        }
    }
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
    return onGloballyPositioned { zone.bounds = it.boundsInWindow() }.dragAndDropTarget(
        shouldStartDragAndDrop = { it.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) },
        target = target,
    )
}
