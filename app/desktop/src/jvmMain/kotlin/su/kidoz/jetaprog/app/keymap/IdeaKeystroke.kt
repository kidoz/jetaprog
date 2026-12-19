package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key

// IntelliJ uses Swing key names, including for punctuation and the navigation keys.
private val ideaKeyNames =
    ASSIGNABLE_KEYS.associateWith { key ->
        when (key) {
            Key.Escape -> "ESCAPE"
            Key.Backspace -> "BACK_SPACE"
            Key.Spacebar -> "SPACE"
            Key.Slash -> "SLASH"
            Key.Period -> "PERIOD"
            Key.Semicolon -> "SEMICOLON"
            Key.Apostrophe -> "QUOTE"
            Key.LeftBracket -> "OPEN_BRACKET"
            Key.RightBracket -> "CLOSE_BRACKET"
            Key.Minus -> "MINUS"
            Key.Equals -> "EQUALS"
            Key.Backslash -> "BACK_SLASH"
            Key.Grave -> "BACK_QUOTE"
            Key.Comma -> "COMMA"
            Key.DirectionUp -> "UP"
            Key.DirectionDown -> "DOWN"
            Key.DirectionLeft -> "LEFT"
            Key.DirectionRight -> "RIGHT"
            else -> KeyboardShortcut(key).toDisplayString().uppercase().replace(' ', '_')
        }
    }

private val keysByName = ideaKeyNames.entries.associate { it.value to it.key }
private val whitespace = Regex("\\s+")

internal fun KeyboardShortcut.ideaStroke(): String =
    buildString {
        if (ctrl) append("control ")
        if (alt) append("alt ")
        if (shift) append("shift ")
        if (meta) append("meta ")
        append(ideaKeyNames.getValue(key))
    }

internal fun parseIdeaStroke(value: String): KeyboardShortcut? {
    val tokens = value.trim().uppercase().split(whitespace)
    val key = keysByName[tokens.last()] ?: return null
    var ctrl = false
    var meta = false
    var shift = false
    var alt = false
    for (token in tokens.dropLast(1)) {
        when (token) {
            "CTRL", "CONTROL" -> ctrl = true
            "META", "CMD", "COMMAND" -> meta = true
            "ALT", "OPTION" -> alt = true
            "SHIFT" -> shift = true
            "PRESSED" -> Unit
            else -> return null
        }
    }
    return KeyboardShortcut(key, ctrl, shift, alt, meta)
}
