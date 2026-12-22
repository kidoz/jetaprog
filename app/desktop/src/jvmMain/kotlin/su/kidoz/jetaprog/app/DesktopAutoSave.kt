package su.kidoz.jetaprog.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import java.awt.AWTEvent
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.InputEvent
import java.awt.event.WindowEvent
import kotlin.time.Duration.Companion.seconds

private const val FOCUS_SETTLE_MS = 100L

/** One input stream for all IDE windows, including dialogs and tool windows. */
@Composable
internal fun DesktopAutoSave(windows: ProjectWindows) {
    val scope = rememberCoroutineScope()
    val activity = remember { MutableStateFlow(0L) }
    DisposableEffect(windows) {
        val focus =
            ApplicationFocus(scope, { KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow != null }) {
                windows.open.mapNotNull { it.app.session.value }.forEach { it.editorViewModel.requestAutoSave() }
            }
        val listener =
            AWTEventListener { event ->
                if (event is InputEvent || event is WindowEvent) activity.value = System.nanoTime()
                if (event is WindowEvent) {
                    focus.changed(event.id == WindowEvent.WINDOW_LOST_FOCUS && event.oppositeWindow == null)
                }
            }
        val toolkit = Toolkit.getDefaultToolkit()
        toolkit.addAWTEventListener(
            listener,
            AWTEvent.KEY_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK or
                AWTEvent.MOUSE_WHEEL_EVENT_MASK or AWTEvent.WINDOW_FOCUS_EVENT_MASK,
        )
        onDispose {
            focus.changed(leaving = false)
            toolkit.removeAWTEventListener(listener)
        }
    }

    windows.open.forEach { window ->
        key(window) {
            val session by window.app.session.collectAsState()
            val editor = session?.editorViewModel
            LaunchedEffect(editor) { editor?.observeIdleSaves(activity) }
        }
    }
}

/** Ignore transient focus loss when an owned dialog or another project window takes focus. */
internal class ApplicationFocus(
    private val scope: CoroutineScope,
    private val hasFocusedWindow: () -> Boolean,
    private val onDeactivate: () -> Unit,
) {
    private var pending: Job? = null

    fun changed(leaving: Boolean) {
        pending?.cancel()
        if (leaving) {
            pending =
                scope.launch {
                    delay(FOCUS_SETTLE_MS)
                    if (!hasFocusedWindow()) onDeactivate()
                }
        }
    }
}

/** Only dirty editors with idle saving enabled need to track the desktop activity clock. */
internal suspend fun EditorViewModel.observeIdleSaves(activity: StateFlow<Long>) {
    val interval =
        settings.map {
            val editor = it.editor
            if (editor.autoSave && editor.autoSaveOnIdle) editor.autoSaveIdleSeconds.coerceIn(1, 300) else null
        }
    val dirty = state.map { it.hasUnsavedChanges }.distinctUntilChanged()
    interval.distinctUntilChanged().collectLatest { timeout ->
        if (timeout != null) {
            dirty.collectLatest { modified ->
                if (modified) {
                    activity.collectLatest {
                        delay(timeout.seconds)
                        requestAutoSave(idle = true)
                    }
                }
            }
        }
    }
}
