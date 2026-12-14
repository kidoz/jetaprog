package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.parseMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.AgentConversationView
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

// Include nearby turns to fill the first viewport even with short messages near the end.
private const val OPENING_TURNS = 24

internal fun AgentConversationView.anchorIn(turns: List<Turn>): Int {
    if (followOutput) return turns.lastIndex.coerceAtLeast(0)
    return turns.indexOfFirst { it.id == turnId }.takeIf { it >= 0 }
        ?: index.coerceIn(0, turns.lastIndex.coerceAtLeast(0))
}

internal fun openingMarkdown(
    turns: List<Turn>,
    view: AgentConversationView,
): List<String> {
    val anchor = view.anchorIn(turns)
    val end = minOf(turns.size, anchor + OPENING_TURNS)
    return turns
        .subList((end - OPENING_TURNS).coerceAtLeast(0), end)
        .asSequence()
        .filterIsInstance<Turn.Agent>()
        .flatMap { it.blocks }
        .filterIsInstance<Block.Text>()
        .filterNot { it.thought }
        .map { it.text }
        .distinct()
        .toList()
}

/** Parsed opening transcript, scoped to one mounted conversation and never persisted. */
internal val LocalRestoredMarkdown = staticCompositionLocalOf<Map<String, State>> { emptyMap() }

/**
 * Parses Markdown near the saved anchor off the UI thread. Other turns parse on demand.
 * Empty asynchronous Markdown placeholders otherwise clamp and overwrite the saved anchor.
 * Later streaming content keeps the normal incremental rendering path.
 */
@Composable
internal fun RestoredConversationContent(
    state: AgentUiState,
    content: @Composable () -> Unit,
) {
    key(state.workspacePath, state.activeRecordId) {
        val texts =
            remember {
                val view = state.taskNavigation.tasks[state.activeRecordId]?.view
                if (view == null) emptyList() else openingMarkdown(state.turns, view)
            }
        val parsed by produceState<Map<String, State>?>(if (texts.isEmpty()) emptyMap() else null) {
            value =
                withContext(Dispatchers.Default) {
                    texts.associateWith {
                        ensureActive()
                        parseMarkdown(it)
                    }
                }
        }
        val ready = parsed
        if (ready == null) {
            Text("Restoring reading position…", color = LocalIntelliJColors.current.textSecondary)
        } else {
            CompositionLocalProvider(LocalRestoredMarkdown provides ready, content = content)
        }
    }
}
