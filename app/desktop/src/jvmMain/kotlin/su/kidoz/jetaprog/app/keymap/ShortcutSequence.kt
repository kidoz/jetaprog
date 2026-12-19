package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The window previews each event once. Shell and focused components then read the same result. */
internal class ShortcutSequence {
    data class Pending(
        val first: KeyboardShortcut,
        val started: Long,
    )

    private val waiting = MutableStateFlow<Pending?>(null)
    val pending = waiting.asStateFlow()
    private var held: Key? = null
    private var completed: Pair<KeyEvent, String>? = null

    fun reset() {
        waiting.value = null
        held = null
        completed = null
    }

    fun completedAction(event: KeyEvent): String? = completed?.takeIf { it.first == event }?.second

    /** Consume prefixes, repeats and cancelled sequences. Let a completed press reach its handler. */
    fun preview(
        event: KeyEvent,
        bindings: ResolvedKeymap,
        now: Long = System.nanoTime(),
    ): Boolean {
        completed = null
        if (event.type == KeyEventType.KeyUp) {
            if (held == event.key) held = null
            return false
        }
        // AWT may also send a typed character after a consumed key down.
        if (event.type != KeyEventType.KeyDown) return held != null
        if (held == event.key) return true
        val prefix = waiting.value
        if (prefix != null && now - prefix.started >= TIMEOUT_MS * 1_000_000L) waiting.value = null
        if (event.key in modifiers) return waiting.value != null
        held = null
        val stroke = event.stroke()
        val first = waiting.value?.first
        if (first != null) {
            waiting.value = null
            held = event.key
            if (event.key == Key.Escape) return true
            val action = bindings.owner(first.copy(second = stroke)) ?: return true
            completed = event to action
            return false
        }
        if (!bindings.isPrefix(stroke)) return false
        waiting.value = Pending(stroke, now)
        held = event.key
        return true
    }

    companion object {
        const val TIMEOUT_MS = 2000L
        private val modifiers =
            setOf(
                Key.CtrlLeft,
                Key.CtrlRight,
                Key.ShiftLeft,
                Key.ShiftRight,
                Key.AltLeft,
                Key.AltRight,
                Key.MetaLeft,
                Key.MetaRight,
            )
    }
}
