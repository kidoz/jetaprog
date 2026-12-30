package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import su.kidoz.jetaprog.app.agent.AgentCheckout
import java.awt.Canvas
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.event.MouseEvent
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class ProjectFileTransfer(
    private val file: File,
) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.javaFileListFlavor

    override fun getTransferData(flavor: DataFlavor): Any {
        if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
        return listOf(file)
    }
}

class AgentProductivityTest {
    @Test
    fun worktreeTabsShowTheFolderNameForWindowsAndUnixCheckouts() {
        for (root in listOf("C:\\users\\dev\\orders\\", "/home/dev/orders/", "/Users/dev/orders")) {
            val tree = AgentCheckoutSummary(AgentCheckout.WORKTREE, "Worktree", path = root)
            assertEquals("orders", agentSessionTabLabel(tree))
            assertEquals("src/App.kt", relativeCheckoutPath(root, root.trimEnd('/', '\\') + "/src/App.kt"))
        }
    }

    @Test
    fun projectDragKeepsFileIdentityAndIgnoresTextDrops() {
        val file = File("src/Order total.kt").absoluteFile
        assertEquals(listOf(file.path), ProjectFileTransfer(file).droppedPaths())
        assertTrue(StringSelection(file.path).droppedPaths().isEmpty())
    }

    @Test
    fun nativeReleaseUsesWindowScaleAndCancelsWhenTheTargetCloses() {
        val canvas = Canvas()
        val paths = mutableListOf<String>()
        val zone = ComposerDropZone({}, paths::add)
        zone.bounds = Rect(500f, 600f, 800f, 900f)
        val press = MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, 0, 0, 50, 80, 1, false, MouseEvent.BUTTON1)

        fun release(x: Int) {
            val up = MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, 1, 0, x, 350, 1, false, MouseEvent.BUTTON1)
            canvas.mouseListeners.forEach { it.mouseReleased(up) }
            assertTrue(canvas.mouseListeners.isEmpty())
        }
        val origin = Offset(100f, 160f)
        zone.awaitRelease(press, origin, 2f, "outside")
        release(60)
        zone.awaitRelease(press, origin, 2f, "closed")
        zone.cancelPendingRelease()
        release(300)
        zone.awaitRelease(press, origin, 2f, "superseded")
        canvas.mouseListeners.forEach { it.mousePressed(press) }
        release(300)
        zone.awaitRelease(press, origin, 2f, "Order total.kt")
        release(300)
        assertEquals(listOf("Order total.kt"), paths)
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
