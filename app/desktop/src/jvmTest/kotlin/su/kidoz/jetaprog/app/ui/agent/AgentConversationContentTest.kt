package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentConversationView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class AgentConversationContentTest {
    private val turns =
        List(1_000) { index ->
            Turn.Agent(
                "turn-$index",
                "",
                listOf(
                    Block.Text("thought-$index", "internal", thought = true),
                    Block.Text("message-$index", "message $index"),
                ),
            )
        }

    @Test
    fun savedPositionUsesIdentityAndOnlyPreparesNearbyReplies() {
        val anchor = AgentConversationView("turn-700", 2, 30, false)
        val texts = openingMarkdown(turns, anchor)
        assertEquals("message 700", texts.first())
        assertTrue(texts.size <= 24)
        assertTrue(texts.all { it.startsWith("message ") })
    }

    @Test
    fun followingStartsAtTheTailAndDeletedAnchorsUseTheSavedIndex() {
        val view = AgentConversationView("missing", 80, 0, false)
        assertEquals("message 80", openingMarkdown(turns, view).first())
        assertEquals("message 999", openingMarkdown(turns, view.copy(followOutput = true)).last())
        assertTrue(openingMarkdown(emptyList(), view).isEmpty())
    }
}
