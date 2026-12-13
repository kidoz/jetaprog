package su.kidoz.jetaprog.app

/**
 * Bounded, immutable log. An append copies only the page directory and the unfinished
 * tail page. Old snapshots keep their own pages and never see later writes.
 */
internal class OutputHistory<T> private constructor(
    private val pages: List<List<T>>,
    private val capacity: Int,
    override val size: Int,
    val firstLine: Long,
) : AbstractList<T>(),
    RandomAccess {
    constructor(capacity: Int) : this(emptyList(), capacity, 0, 0) {
        require(capacity >= 0)
    }

    private val head = (firstLine % PAGE_SIZE).toInt()

    override fun get(index: Int): T {
        if (index !in indices) throw IndexOutOfBoundsException("Line $index outside $size rows")
        val position = index + head
        return pages[position / PAGE_SIZE][position % PAGE_SIZE]
    }

    fun append(line: T): OutputHistory<T> {
        if (capacity == 0) return this
        val full = size == capacity
        val dropPage = full && head == PAGE_SIZE - 1
        val tail = pages.lastOrNull()
        val extend = tail != null && tail.size < PAGE_SIZE
        val updated =
            buildList(pages.size + 1) {
                val end = if (extend) pages.lastIndex else pages.size
                for (p in (if (dropPage) 1 else 0) until end) add(pages[p])
                add(if (extend) requireNotNull(tail) + line else listOf(line))
            }
        return OutputHistory(updated, capacity, if (full) size else size + 1, if (full) firstLine + 1 else firstLine)
    }
}

private const val PAGE_SIZE = 64
internal const val EXECUTION_OUTPUT_LIMIT = 5_000

/** Keep the same rolling window for both Gradle and run configuration output. */
internal fun <T> List<T>.appendOutputLine(line: T): OutputHistory<T> {
    val history =
        this as? OutputHistory<T> ?: fold(OutputHistory<T>(EXECUTION_OUTPUT_LIMIT)) { log, item -> log.append(item) }
    return history.append(line)
}
