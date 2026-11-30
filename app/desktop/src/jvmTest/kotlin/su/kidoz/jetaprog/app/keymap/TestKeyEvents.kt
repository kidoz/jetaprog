package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType

/** A key-down event for [key] with the given modifiers held. */
@OptIn(InternalComposeUiApi::class)
internal fun keyDown(
    key: Key,
    isCtrlPressed: Boolean = false,
    isMetaPressed: Boolean = false,
    isAltPressed: Boolean = false,
    isShiftPressed: Boolean = false,
): KeyEvent =
    KeyEvent(
        key,
        KeyEventType.KeyDown,
        isCtrlPressed = isCtrlPressed,
        isMetaPressed = isMetaPressed,
        isAltPressed = isAltPressed,
        isShiftPressed = isShiftPressed,
    )

/** The key-up event that follows [keyDown] with the same modifiers. */
@OptIn(InternalComposeUiApi::class)
internal fun keyUp(
    key: Key,
    isCtrlPressed: Boolean = false,
    isMetaPressed: Boolean = false,
    isAltPressed: Boolean = false,
    isShiftPressed: Boolean = false,
): KeyEvent =
    KeyEvent(
        key,
        KeyEventType.KeyUp,
        isCtrlPressed = isCtrlPressed,
        isMetaPressed = isMetaPressed,
        isAltPressed = isAltPressed,
        isShiftPressed = isShiftPressed,
    )
