package su.kidoz.jetaprog.editor.syntax

import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer.CachedLine

private const val BLOCK_SIZE = 256

/** Relative offsets let a later block survive changes in both length and token count. */
private class TokenBlock(
    val lines: List<CachedLine>,
) {
    val starts = IntArray(lines.size)
    val ends = IntArray(lines.size)
    val length: Int
    val ordered: Boolean

    init {
        var offset = 0
        var count = 0
        var sorted = true
        lines.forEachIndexed { index, line ->
            sorted = sorted && line.ordered
            starts[index] = offset
            offset += line.text.length + 1
            count += line.tokens.size
            ends[index] = count
        }
        length = offset
        ordered = sorted
    }
}

/**
 * Immutable snapshot. Only the blocks touched by re-lexing and their small directory
 * are copied on an in-line edit. No block references the tokenizer or a previous snapshot.
 */
internal class IndexedTokens private constructor(
    private val blocks: List<TokenBlock>,
) : AbstractList<Token>() {
    private val starts = IntArray(blocks.size)
    private val ends = IntArray(blocks.size)
    val ordered: Boolean
    override val size: Int get() = ends.lastOrNull() ?: 0

    val lines: List<CachedLine> =
        object : AbstractList<CachedLine>() {
            override val size = if (blocks.isEmpty()) 0 else blocks.lastIndex * BLOCK_SIZE + blocks.last().lines.size

            override fun get(index: Int): CachedLine = blocks[index / BLOCK_SIZE].lines[index % BLOCK_SIZE]
        }

    init {
        var offset = 0
        var count = 0
        var sorted = true
        blocks.forEachIndexed { index, block ->
            sorted = sorted && block.ordered
            starts[index] = offset
            offset += block.length
            count += block.ends.last()
            ends[index] = count
        }
        ordered = sorted
    }

    fun replace(
        row: Int,
        changed: List<CachedLine>,
    ): IndexedTokens {
        val next = blocks.toMutableList()
        for (i in row / BLOCK_SIZE..(row + changed.lastIndex) / BLOCK_SIZE) {
            val lines = blocks[i].lines.toMutableList()
            val first = i * BLOCK_SIZE
            for (j in maxOf(first, row) until minOf(first + lines.size, row + changed.size)) {
                lines[j - first] = changed[j - row]
            }
            next[i] = TokenBlock(lines)
        }
        return IndexedTokens(next)
    }

    fun start(row: Int): Int {
        val block = row / BLOCK_SIZE
        return starts[block] + blocks[block].starts[row % BLOCK_SIZE]
    }

    override fun get(index: Int): Token {
        if (index !in indices) throw IndexOutOfBoundsException("Token $index outside 0 until $size")
        val block = ends.containing(index)
        val local = index - ends.before(block)
        val row = blocks[block].ends.containing(local)
        return token(block, row, local)
    }

    // Empty rows and even entire blocks can share an end. Find the first strictly larger end.
    private fun IntArray.containing(index: Int): Int {
        var low = 0
        var high = lastIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (this[mid] <= index) low = mid + 1 else high = mid
        }
        return low
    }

    private fun IntArray.before(index: Int): Int = if (index == 0) 0 else this[index - 1]

    override fun iterator(): Iterator<Token> =
        object : Iterator<Token> {
            private var block = 0
            private var row = 0
            private var index = 0

            override fun hasNext(): Boolean = index < size

            override fun next(): Token {
                if (!hasNext()) throw NoSuchElementException()
                while (ends[block] <= index) {
                    block++
                    row = 0
                }
                val local = index++ - ends.before(block)
                while (blocks[block].ends[row] <= local) row++
                return token(block, row, local)
            }
        }

    private fun token(
        block: Int,
        row: Int,
        local: Int,
    ): Token {
        val data = blocks[block]
        val line = data.lines[row]
        val token = line.tokens[local - data.ends.before(row)]
        val shift = starts[block] + data.starts[row] - line.start
        val number = block * BLOCK_SIZE + row
        return if (shift == 0 && token.line == number) token else token.copy(start = token.start + shift, line = number)
    }

    companion object {
        fun from(lines: List<CachedLine>): IndexedTokens = IndexedTokens(lines.chunked(BLOCK_SIZE).map(::TokenBlock))
    }
}
