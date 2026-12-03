package su.kidoz.jetaprog.app.agent

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers IDE-owned hunk computation and the snapshot line helpers used for per-hunk review. */
class AgentFileHunksTest {
    @Test
    fun computesReplaceInsertAndDeleteHunksWithAccurateHeaders() {
        val old = listOf("a", "b", "c", "d", "e")
        val new = listOf("a", "B", "c", "d", "e", "f")
        val hunks = computeReviewHunks(old, new)

        assertEquals(2, hunks.size)
        // A count of one is omitted, matching git's unified-diff convention.
        assertEquals("@@ -2 +2 @@", hunks[0].header)
        assertEquals(listOf("b"), hunks[0].oldLines)
        assertEquals(listOf("B"), hunks[0].newLines)
        assertEquals("@@ -6,0 +6 @@", hunks[1].header)
        assertTrue(hunks[1].oldLines.isEmpty())
        assertEquals(listOf("f"), hunks[1].newLines)
    }

    @Test
    fun handlesEmptyIdenticalAndFullyRewrittenInputs() {
        assertTrue(computeReviewHunks(emptyList(), emptyList()).isEmpty())
        assertTrue(computeReviewHunks(listOf("x"), listOf("x")).isEmpty())

        val created = computeReviewHunks(emptyList(), listOf("p", "q"))
        assertEquals(1, created.size)
        assertEquals("@@ -1,0 +1,2 @@", created[0].header)

        val deleted = computeReviewHunks(listOf("p", "q"), emptyList())
        assertEquals(1, deleted.size)
        assertEquals(listOf("p", "q"), deleted[0].oldLines)
        assertTrue(deleted[0].newLines.isEmpty())
    }

    @Test
    fun separatesHunksOnlyAcrossUnchangedGaps() {
        val old = listOf("keep", "drop", "keep2", "drop2", "keep3")
        val new = listOf("keep", "add", "keep2", "add2", "keep3")
        val hunks = computeReviewHunks(old, new)

        assertEquals(2, hunks.size)
        assertEquals(listOf("drop"), hunks[0].oldLines)
        assertEquals(listOf("add"), hunks[0].newLines)
        assertEquals(listOf("drop2"), hunks[1].oldLines)
        assertEquals(listOf("add2"), hunks[1].newLines)
    }

    /** The core safety invariant: applying every hunk to the old content reproduces the new content. */
    @Test
    fun replayingAllHunksReproducesNewContentOnRandomizedInputs() {
        val random = Random(20261203)
        val alphabet = listOf("x", "y", "z", "w")
        repeat(2_000) { iteration ->
            val old = List(random.nextInt(0, 12)) { alphabet[random.nextInt(alphabet.size)] }
            val new = List(random.nextInt(0, 12)) { alphabet[random.nextInt(alphabet.size)] }
            val hunks = computeReviewHunks(old, new)

            // Hunks are ordered, non-overlapping, and address valid ranges of the old content.
            var previousOldEnd = 0
            hunks.forEach { hunk ->
                assertTrue(hunk.oldStart - 1 >= previousOldEnd, "overlapping hunk at iteration $iteration: $hunk")
                assertTrue(hunk.oldStart - 1 + hunk.oldCount <= old.size, "old range out of bounds: $hunk")
                assertTrue(hunk.newStart - 1 + hunk.newCount <= new.size, "new range out of bounds: $hunk")
                assertEquals(hunk.oldCount, hunk.oldLines.size, "oldLines must match oldCount")
                assertEquals(hunk.newCount, hunk.newLines.size, "newLines must match newCount")
                assertEquals(old.subList(hunk.oldStart - 1, hunk.oldStart - 1 + hunk.oldCount), hunk.oldLines)
                assertEquals(new.subList(hunk.newStart - 1, hunk.newStart - 1 + hunk.newCount), hunk.newLines)
                previousOldEnd = hunk.oldStart - 1 + hunk.oldCount
            }

            // Replay: fold each hunk into the old content, applying from the end so indices stay valid.
            var replayed = old
            hunks.reversed().forEach { hunk ->
                val replaced: List<String> =
                    assertNotNull(
                        replaceHunkLines(
                            lines = replayed,
                            start = hunk.oldStart - 1,
                            count = hunk.oldCount,
                            expectedCount = hunk.oldCount,
                            replacement = hunk.newLines,
                        ),
                        "replay failed at iteration $iteration",
                    )
                replayed = replaced
            }
            assertEquals(new, replayed, "replay mismatch at iteration $iteration for old=$old new=$new")
        }
    }

    @Test
    fun replaceHunkLinesRejectsStaleRanges() {
        val lines = listOf("a", "b", "c")
        assertEquals(listOf("a", "X", "Y", "c"), replaceHunkLines(lines, 1, 1, 1, listOf("X", "Y")))
        assertEquals(listOf("X"), replaceHunkLines(lines, 0, 3, 3, listOf("X")))
        assertNull(replaceHunkLines(lines, 1, 2, 1, listOf("X")))
        assertNull(replaceHunkLines(lines, 2, 2, 2, listOf("X")))
        assertNull(replaceHunkLines(lines, -1, 1, 1, listOf("X")))
    }

    @Test
    fun snapshotLineHelpersPreserveTrailingNewlineConvention() {
        assertEquals(listOf("a", "b"), snapshotLines("a\nb\n"))
        assertEquals(listOf("a", "b"), snapshotLines("a\nb"))
        assertEquals(emptyList(), snapshotLines(""))
        assertEquals(listOf("a", "", "b"), snapshotLines("a\n\nb\n"))

        assertEquals("a\nb\n", joinSnapshotLines(listOf("a", "b"), "x\ny\n"))
        assertEquals("a\nb", joinSnapshotLines(listOf("a", "b"), "xy"))
        assertEquals("", joinSnapshotLines(emptyList(), "gone\n"))
    }

    private fun <T> assertNotNull(
        value: T?,
        message: String,
    ): T {
        assertTrue(value != null, message)
        return value
    }
}
