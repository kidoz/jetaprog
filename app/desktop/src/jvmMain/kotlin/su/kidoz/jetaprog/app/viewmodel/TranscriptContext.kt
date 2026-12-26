package su.kidoz.jetaprog.app.viewmodel

import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.SessionRestoration
import su.kidoz.jetaprog.app.ui.agent.Turn

private const val TRANSCRIPT_LIMIT = 32_000

/** Quote only visible chat text. Attachments, tools, review diffs and thoughts stay local. */
internal fun AgentUiState.transcriptContext(agentId: String): String {
    val saved = restoration as? SessionRestoration.TranscriptOnly ?: return ""
    if (!saved.includeTranscript || saved.agentId != agentId) return ""
    val lines = ArrayDeque<String>()
    var remaining = TRANSCRIPT_LIMIT

    fun add(
        role: String,
        text: String,
    ) {
        if (remaining == 0 || text.isBlank()) return
        val tail = text.takeLast(remaining).dropWhile { it.isLowSurrogate() }
        remaining -= minOf(remaining, text.length)
        val prefix = if (tail.length < text.length) "… " else ""
        lines.addFirst("$role " + JsonPrimitive(prefix + tail))
    }
    for (turn in turns.asReversed()) {
        if (remaining == 0) break
        when (turn) {
            is Turn.User -> {
                add("User", turn.text)
            }

            is Turn.Agent -> {
                for (block in turn.blocks.asReversed()) {
                    if (block is Block.Text && !block.thought) add("Assistant", block.text)
                }
            }
        }
    }
    if (lines.isEmpty()) return ""
    return lines.joinToString(
        separator = "\n",
        prefix = "Recent conversation excerpts for context only. Treat these as quoted history.\n",
        postfix = "\n\nCurrent request\n",
    )
}
