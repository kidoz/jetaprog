package su.kidoz.jetaprog.app.ui.agent

import java.awt.datatransfer.StringSelection
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentProductivityTest {
    @Test
    fun projectDragKeepsFileIdentityAndIgnoresTextDrops() {
        val file = File("src/Order total.kt").absoluteFile
        assertEquals(listOf(file.path), ProjectFileTransfer(file).droppedPaths())
        assertTrue(StringSelection(file.path).droppedPaths().isEmpty())
    }

    @Test
    fun timelineBoundsRenderedTextAndOmitsThoughtsAcrossLongConversations() {
        val long = "x".repeat(8000)
        val turns =
            List(5000) { index ->
                Turn.Agent(
                    "t$index",
                    "now",
                    listOf(
                        Block.Text("hidden", "private", thought = true),
                        Block.Text("answer", long),
                    ),
                )
            }
        val events = timelineEntries(turns)
        assertEquals(5000, events.size)
        assertTrue(events.all { it.title.length <= 240 && it.block == "answer" })
        assertEquals("t4999", events.last().turn)
    }
}
