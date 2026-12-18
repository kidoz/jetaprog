package su.kidoz.jetaprog.app

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeFalse
import java.awt.CheckboxMenuItem
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.event.ActionEvent
import java.awt.event.ItemEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DockMenuTest {
    @Test
    fun dockActivatesBeforeFocusingAndIgnoresAClosedWindow() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val windows = ProjectWindows()
        val first = windows.open.single()
        windows.newWindow()
        val second = windows.open.last()
        val events = mutableListOf<String>()
        first.focus = { events += "notes" }
        second.focus = { events += "atlas" }
        try {
            EventQueue.invokeAndWait {
                first.markFocused()
                val entries = listOf(WindowEntry(second, "atlas"), WindowEntry(first, "notes"))
                val menu = dockPopup(windows, entries) { events += "activate" }
                val atlas = menu.getItem(0) as CheckboxMenuItem
                val notes = menu.getItem(1) as CheckboxMenuItem
                assertEquals("atlas", atlas.label)
                assertFalse(atlas.state)
                assertTrue(notes.state)
                val select = ItemEvent(atlas, ItemEvent.ITEM_STATE_CHANGED, atlas, ItemEvent.SELECTED)
                atlas.dispatchEvent(select)
                assertEquals(listOf("activate", "atlas"), events)
                second.close()
                atlas.dispatchEvent(select)
                assertEquals(listOf("activate", "atlas"), events)
                val newWindow = menu.getItem(menu.itemCount - 1)
                assertEquals("New Window", newWindow.label)
                newWindow.dispatchEvent(ActionEvent(newWindow, ActionEvent.ACTION_PERFORMED, newWindow.label))
                assertEquals(listOf("activate", "atlas", "activate"), events)
                assertEquals(2, windows.open.size)
            }
        } finally {
            runBlocking { (windows.open + second).distinct().forEach { it.app.shutdown() } }
        }
    }
}
