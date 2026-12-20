package su.kidoz.jetaprog.app.terminal

import java.nio.ByteBuffer
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal fun kittyCommand(
    header: String,
    data: String = "",
) = "\u001b_G$header;$data\u001b\\"

internal fun codexUpload(
    bytes: ByteArray,
    id: Int = 49408,
    columns: Int = 6,
    rows: Int = 3,
): String {
    val chunks = Base64.getEncoder().encodeToString(bytes).chunked(4096)
    return chunks
        .mapIndexed { index, chunk ->
            val more = if (index < chunks.lastIndex) 1 else 0
            val header = if (index == 0) "a=T,t=d,f=100,c=$columns,r=$rows,q=2,i=$id,m=$more,C=1" else "m=$more,q=2"
            kittyCommand(header, chunk)
        }.joinToString("")
}

class TerminalGraphicsTest {
    private val icon = checkNotNull(javaClass.getResourceAsStream("/icon.png")).use { it.readBytes() }
    private val terminal = TerminalEmulator(columns = 20, rows = 6, maxScrollbackLines = 2)

    @Test
    fun codexTransferKeepsCursorTextAndBlankRowsAcrossSplitTerminators() {
        val raw = codexUpload(icon)
        terminal.accept("label\u001b[2;4H")
        raw.dropLast(1).chunked(201).forEach { assertTrue(terminal.accept(it).images.isEmpty()) }
        val snapshot = terminal.accept(raw.takeLast(1))
        val image = snapshot.images.single()
        assertContentEquals(icon, image.image.bytes)
        assertEquals(1L, image.line)
        assertEquals(3, image.column)
        assertEquals(6, image.columns)
        assertEquals(3, image.rows)
        assertEquals(1, snapshot.cursorRow)
        assertEquals(3, snapshot.cursorColumn)
        assertEquals(listOf("label", "", "", ""), snapshot.lines)
        assertTrue(terminal.drainResponses().isEmpty())
    }

    @Test
    fun queryRepliesAreOrderedAndQuietOrUnsupportedTransportsAreIgnored() {
        val query = "i=31,s=1,v=1,a=q,t=d,f=24"
        val probe = kittyCommand(query, "AAAA")
        (probe + "\u001b[c").forEach { terminal.accept(it.toString()) }
        assertEquals(listOf(kittyCommand("i=31", "OK"), "\u001b[?1;2c"), terminal.drainResponses())
        terminal.accept(kittyCommand("$query,q=2", "AAAA"))
        for (transport in listOf("f", "t", "s")) {
            terminal.accept(probe.replace("t=d", "t=$transport"))
            assertTrue(terminal.accept(codexUpload(icon).replace("t=d", "t=$transport")).images.isEmpty())
        }
        assertTrue(terminal.drainResponses().isEmpty())
    }

    @Test
    fun moveReusesPixelsWhileDeleteAndReplacementInvalidateThem() {
        val upload = codexUpload(icon)
        val old = terminal.accept(upload).images.single()
        val place = kittyCommand("a=p,i=49408,c=4,r=2,C=1,q=2")
        assertTrue(terminal.accept(kittyCommand("a=d,d=i,i=49408,q=2")).images.isEmpty())
        val moved = terminal.accept("\u001b[3;5H$place").images.single()
        assertSame(old.image, moved.image)
        assertEquals(2L, moved.line)
        assertEquals(4, moved.column)
        val replacement = terminal.accept(upload).images.single()
        assertNotSame(old.image, replacement.image)
        assertTrue(terminal.accept(kittyCommand("a=d,d=I,i=49408,q=2") + place).images.isEmpty())
    }

    @Test
    fun alternateScreenResizeScrollAndHistoryEvictionRespectImageLifetime() {
        val upload = codexUpload(icon, rows = 2)
        val old = terminal.accept(upload).images.single()
        assertTrue(terminal.accept("\u001b[?1049h").images.isEmpty())
        terminal.accept(upload)
        assertTrue(terminal.accept("\u001b[2J").images.isEmpty())
        assertEquals(old, terminal.accept("\u001b[?1049l").images.single())
        assertEquals(old, terminal.resize(24, 4).images.single())
        assertEquals(old, terminal.accept("\u001b[4H\n\n\n").images.single())
        assertTrue(terminal.accept("\n").images.isEmpty())
        terminal.accept(upload)
        assertTrue(terminal.clear().images.isEmpty())
    }

    @Test
    fun invalidChunkOversizedRasterAndInterruptedUploadDoNotLeakOrPoisonNextFrame() {
        val raw = codexUpload(icon)
        val start = raw.substringBefore("\u001b\\") + "\u001b\\"
        val tail = raw.drop(start.length)
        val tooLarge = icon.copyOf().also { ByteBuffer.wrap(it).putInt(16, 32768) }
        for (bad in listOf("?", "A".repeat(4097), "A".repeat(17000))) {
            assertTrue(terminal.accept(start + kittyCommand("m=1", bad) + tail).images.isEmpty())
        }
        assertTrue(terminal.accept(codexUpload(tooLarge)).images.isEmpty())
        assertTrue(terminal.accept(start + kittyCommand("a=d,d=A") + tail).images.isEmpty())
        assertTrue(terminal.accept(raw.replace("c=6", "c=2147483647")).images.isEmpty())
        assertEquals("ok", terminal.accept("ok").lines.single())
        assertEquals(1, terminal.accept(raw).images.size)
    }

    @Test
    fun partialImageScrollKeepsTheOriginalAnchorUntilTheLastRowLeaves() {
        val upload = codexUpload(icon)
        terminal.accept("\u001b[?1049h$upload\u001b[6H")
        val partial = terminal.accept("\n\n").images.single()
        assertEquals(-2L, partial.line)
        assertTrue(terminal.accept("\n").images.isEmpty())
    }

    @Test
    fun excessiveChunksCannotKeepAppendingToAnUnfinishedTransfer() {
        val start = codexUpload(icon).substringBefore("\u001b\\") + "\u001b\\"
        terminal.accept(start)
        val chunk = kittyCommand("m=1", "AAAA")
        terminal.accept(chunk.repeat(4096))
        assertTrue(terminal.accept(kittyCommand("m=0", "AAAA")).images.isEmpty())
    }

    @Test
    fun pixelBudgetEvictsOldestUploadAndKeepsPriorSnapshotsImmutable() {
        val previous = terminal.accept(codexUpload(icon, id = 1))
        repeat(8) { terminal.accept(codexUpload(icon, id = it + 2)) }
        val images = terminal.snapshot().images
        assertEquals(8, images.size)
        assertTrue(images.none { it.image === previous.images.single().image })
    }
}
