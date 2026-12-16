package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import java.awt.event.KeyEvent as AwtKeyEvent

/** The workspace supplies the same history to source and Markdown editors. */
internal fun interface EditorHistory {
    suspend fun perform(
        document: DocumentUri?,
        intent: EditorIntent,
    ): EditorState?
}

internal val LocalEditorHistory = staticCompositionLocalOf<EditorHistory?> { null }

/** Keep edits after Undo or Redo in order until the field has received the restored snapshot. */
internal class EditorKeyQueue(
    private val scope: CoroutineScope,
) {
    private class Command(
        val paste: Boolean,
        val run: suspend () -> Unit,
    )

    // Focus callbacks and the main dispatcher can run on different threads. Protect the
    // pending commands and worker ownership together, never a suspending editor operation.
    private val lock = Any()
    private val actions = ArrayDeque<Command>()
    private var worker: Job? = null
    private var readingPaste = false
    val waiting: Boolean get() = synchronized(lock) { worker != null }

    fun history(restore: suspend () -> Boolean) {
        enqueue {
            // Previously submitted text and caret intents must reach the model first.
            yield()
            if (!restore()) finish(currentCoroutineContext().job)
        }
    }

    /** Cancel a delayed paste and dependent keys, preserving earlier commands such as Undo. */
    fun focusLost() {
        val cancelled =
            synchronized(lock) {
                if (!readingPaste) {
                    val firstPaste = actions.indexOfFirst { it.paste }
                    if (firstPaste >= 0) repeat(actions.size - firstPaste) { actions.removeLast() }
                    return
                }
                detach()
            }
        cancelled?.cancel()
    }

    fun enqueue(
        paste: Boolean = false,
        action: suspend () -> Unit,
    ) {
        val pending =
            synchronized(lock) {
                actions.addLast(Command(paste, action))
                if (worker != null) return
                val job = scope.launch(Dispatchers.Main, start = CoroutineStart.LAZY) { drain() }
                worker = job
                job
            }
        pending.start()
    }

    private suspend fun drain() {
        val context = currentCoroutineContext()
        try {
            while (context.isActive) {
                val command =
                    synchronized(lock) {
                        if (worker !== context.job) return
                        val next = actions.removeFirstOrNull()
                        if (next == null) {
                            // Release ownership before a new command can be appended.
                            detach()
                            return
                        }
                        readingPaste = next.paste
                        next
                    }
                command.run()
            }
        } finally {
            finish(context.job)
        }
    }

    private fun finish(job: Job) {
        synchronized(lock) {
            if (worker === job) detach()
        }
    }

    /** Called with the lock held. Cancellation happens after releasing the lock. */
    private fun detach(): Job? {
        val previous = worker
        worker = null
        readingPaste = false
        actions.clear()
        return previous
    }

    fun edit(action: () -> Unit) {
        if (waiting) enqueue { action() } else action()
    }

    fun dispose() {
        synchronized(lock) { detach() }?.cancel()
    }
}

/** Only committed desktop characters. Composition and control events belong to the text field. */
internal fun KeyEvent.typedCharacter(): Char? {
    val event = awtEventOrNull ?: return null
    if (event.id != AwtKeyEvent.KEY_TYPED) return null
    val char = event.keyChar
    if (char.isISOControl() || char == AwtKeyEvent.CHAR_UNDEFINED) return null
    return char.takeUnless { Character.UnicodeBlock.of(it) == Character.UnicodeBlock.SPECIALS }
}

internal fun TextFieldValue.insertCharacter(char: Char): TextFieldValue =
    TextFieldValue(text.replaceRange(selection.min, selection.max, char.toString()), TextRange(selection.min + 1))

internal fun TextFieldValue.afterCrLf(): Boolean = selection.collapsed && text.startsWith("\r\n", selection.end - 2)

/** Delete at the current local caret if the field's last composed value is already stale. */
internal fun TextFieldValue.backspace(): TextFieldValue {
    val end = selection.max
    val start =
        when {
            !selection.collapsed -> selection.min
            end == 0 -> return this
            afterCrLf() -> end - 2
            else -> text.offsetByCodePoints(end, -1)
        }
    return TextFieldValue(text.removeRange(start, end), TextRange(start))
}

internal fun TextFieldValue.beforeCrLf(): Boolean = selection.collapsed && text.startsWith("\r\n", selection.end)

internal fun TextFieldValue.deleteForward(): TextFieldValue {
    val start = selection.min
    val end =
        when {
            !selection.collapsed -> selection.max
            start == text.length -> return this
            beforeCrLf() -> start + 2
            else -> text.offsetByCodePoints(start, 1)
        }
    return TextFieldValue(text.removeRange(start, end), TextRange(start))
}

/** Replay just the IME replacement, never the older document that accompanied it. */
internal fun TextFieldValue.replacementFrom(previous: TextFieldValue): ((TextFieldValue) -> TextFieldValue)? {
    val range = previous.composition ?: previous.selection
    val tail = previous.text.length - range.max
    val end = text.length - tail

    fun outside(offsets: TextRange): Boolean = offsets.min < range.min || offsets.max > end
    if (outside(selection) || composition?.let(::outside) == true ||
        !text.regionMatches(0, previous.text, 0, range.min) ||
        !text.regionMatches(end, previous.text, range.max, tail)
    ) {
        return null
    }
    val inserted = text.substring(range.min, end)
    return { current ->
        val target = current.composition ?: current.selection
        val shift = target.min - range.min

        fun move(offsets: TextRange): TextRange = TextRange(offsets.start + shift, offsets.end + shift)
        TextFieldValue(
            current.text.replaceRange(target.min, target.max, inserted),
            move(selection),
            composition?.let(::move),
        )
    }
}
