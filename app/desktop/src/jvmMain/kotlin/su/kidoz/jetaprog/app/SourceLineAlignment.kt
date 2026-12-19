package su.kidoz.jetaprog.app

import su.kidoz.jetaprog.app.agent.computeReviewHunks

// The shared hunk calculator uses an LCS table. Cap both the table and the number of row arrays.
private const val MAX_REGION_LINES = 1024
private const val MAX_REGION_CELLS = 262144
private const val CHECK_INTERVAL = 512

/** Bounded source alignment shared by disk comparison and editor marker tracking. Indices are zero-based. */
internal abstract class SourceLineAlignment(
    protected val left: List<String>,
    protected val right: List<String>,
    protected val checkActive: () -> Unit = {},
) {
    fun align() = align(0, left.size, 0, right.size, useAnchors = true)

    protected abstract fun context(
        i: Int,
        j: Int,
    )

    protected abstract fun changes(
        i: Int,
        a: Int,
        j: Int,
        b: Int,
    )

    private fun align(
        from: Int,
        until: Int,
        otherFrom: Int,
        otherUntil: Int,
        useAnchors: Boolean,
    ) {
        checkActive()
        var i = from
        var j = otherFrom
        while (i < until && j < otherUntil && left[i] == right[j]) context(i++, j++)
        var a = until
        var b = otherUntil
        while (a > i && b > j && left[a - 1] == right[b - 1]) {
            a--
            b--
        }

        val n = a - i
        val m = b - j
        when {
            n == 0 || m == 0 -> {
                changes(i, a, j, b)
            }

            maxOf(n, m) <= MAX_REGION_LINES && n * m <= MAX_REGION_CELLS -> {
                val hunks = computeReviewHunks(left.subList(i, a), right.subList(j, b))
                val start = i
                for (hunk in hunks) {
                    while (i < start + hunk.oldStart - 1) context(i++, j++)
                    changes(i, i + hunk.oldCount, j, j + hunk.newCount)
                    i += hunk.oldCount
                    j += hunk.newCount
                }
                while (i < a) context(i++, j++)
            }

            useAnchors -> {
                for ((x, y) in anchors(i, a, j, b)) {
                    align(i, x, j, y, useAnchors = false)
                    context(x, y)
                    i = x + 1
                    j = y + 1
                }
                align(i, a, j, b, useAnchors = false)
            }

            // Large rewrites without reliable anchors stay in source order without a quadratic allocation.
            else -> {
                changes(i, a, j, b)
            }
        }
        while (a < until) context(a++, b++)
    }

    /** Patience diff anchors are the longest ordered subsequence of lines unique on both sides. */
    private fun anchors(
        i: Int,
        a: Int,
        j: Int,
        b: Int,
    ): List<Pair<Int, Int>> {
        fun unique(
            lines: List<String>,
            start: Int,
            end: Int,
        ): Map<String, Int> {
            val positions = HashMap<String, Int>()
            for (index in start until end) {
                if (index % CHECK_INTERVAL == 0) checkActive()
                val line = lines[index]
                positions[line] = if (line in positions) -1 else index
            }
            return positions
        }
        val old = unique(left, i, a)
        val new = unique(right, j, b)
        val tails = ArrayList<Int>()
        val indices = ArrayList<Int>()
        val previous = IntArray(a - i)
        for (x in i until a) {
            if (x % CHECK_INTERVAL == 0) checkActive()
            if (old[left[x]] != x) continue
            val y = new[left[x]]?.takeIf { it >= 0 } ?: continue
            val slot = -tails.binarySearch(y) - 1
            previous[x - i] = indices.getOrNull(slot - 1) ?: -1
            if (slot == tails.size) {
                tails += y
                indices += x
            } else {
                tails[slot] = y
                indices[slot] = x
            }
        }
        val result = ArrayList<Pair<Int, Int>>(indices.size)
        var x = indices.lastOrNull() ?: return emptyList()
        while (x >= 0) {
            result += x to new.getValue(left[x])
            x = previous[x - i]
        }
        result.reverse()
        return result
    }
}
