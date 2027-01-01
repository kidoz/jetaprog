package su.kidoz.jetaprog.app.navigation

import org.treesitter.TSInputEdit
import org.treesitter.TSInputEncoding
import org.treesitter.TSLanguage
import org.treesitter.TSNode
import org.treesitter.TSParser
import org.treesitter.TSPoint
import org.treesitter.TSTree
import org.treesitter.TreeSitterJavascript
import org.treesitter.TreeSitterPython
import org.treesitter.TreeSitterTsx
import org.treesitter.TreeSitterTypescript

/** Cache grammar metadata once per worker instead of converting strings across JNI per node. */
internal class ScriptGrammar(
    language: TSLanguage,
) {
    val fields = (1..language.fieldCount()).associate { language.fieldNameForId(it) to it }
    val symbols = Array(language.symbolCount()) { language.symbolName(it) }
}

/** Each parse borrows its own native parser. A concurrent clear retires outstanding leases. */
internal class ScriptParsers(
    private val underPressure: (Int) -> Boolean = ::heapUnderPressure,
) : AutoCloseable {
    private enum class Grammar(
        val create: () -> TSLanguage,
    ) {
        PYTHON(::TreeSitterPython),
        JS(::TreeSitterJavascript),
        TS(::TreeSitterTypescript),
        TSX(::TreeSitterTsx),
    }

    private class Worker(
        val grammar: Grammar,
    ) : AutoCloseable {
        val language = grammar.create()
        val metadata = ScriptGrammar(language)
        val parser = TSParser()
        val buffer = ByteArray(8192)

        init {
            check(parser.setLanguage(language))
        }

        override fun close() {
            parser.close()
            language.close()
        }
    }

    private data class Revision(
        val text: String,
        val tree: TSTree,
    )

    private val idle = mutableListOf<Worker>()
    private val recent = linkedMapOf<String, Revision>()
    private var epoch = 0L

    @Volatile
    var incrementalParses = 0L
        private set

    fun parse(
        path: String,
        text: String,
        python: Boolean,
        retain: Boolean,
        collect: (TSNode, ScriptGrammar) -> ScriptFile,
    ): ScriptFile? {
        val grammar =
            when {
                python -> {
                    Grammar.PYTHON
                }

                else -> {
                    when (path.substringAfterLast('.').lowercase()) {
                        "tsx" -> Grammar.TSX
                        "ts", "mts", "cts" -> Grammar.TS
                        else -> Grammar.JS
                    }
                }
            }
        val generation: Long
        val worker: Worker
        val previous: Revision?
        synchronized(this) {
            generation = epoch
            worker = idle.firstOrNull { it.grammar == grammar }?.also { idle.remove(it) } ?: Worker(grammar)
            previous = if (retain) recent.remove(path) else null
        }
        try {
            // The input bytes and edit points must use the same encoding, including supplementary characters.
            val bytes = text.toByteArray(Charsets.UTF_16LE)
            if (previous != null && previous.text != text) {
                previous.tree.edit(changedRange(previous.text, text))
                synchronized(this) { incrementalParses++ }
            }
            val tree =
                worker.parser.parse(worker.buffer, previous?.tree, { buffer, offset, _ ->
                    val size = minOf(buffer.size, bytes.size - offset)
                    bytes.copyInto(buffer, 0, offset, offset + size)
                    size
                }, TSInputEncoding.TSInputEncodingUTF16LE) ?: return null
            var saved = false
            try {
                val result = collect(tree.rootNode, worker.metadata)
                if (retain && text.length <= 128 * 1024 && !underPressure(75)) {
                    synchronized(this) {
                        if (generation == epoch) {
                            recent.put(path, Revision(text, tree))?.tree?.close()
                            saved = true
                            if (recent.size > 4) recent.remove(recent.keys.first())?.tree?.close()
                        }
                    }
                }
                return result
            } finally {
                if (!saved) tree.close()
            }
        } finally {
            previous?.tree?.close()
            worker.parser.reset()
            synchronized(this) {
                if (generation == epoch && idle.size < 8) idle.add(worker) else worker.close()
            }
        }
    }

    @Synchronized
    fun forget(path: String) {
        recent.remove(path)?.tree?.close()
    }

    @Synchronized
    override fun close() {
        epoch++
        recent.values.forEach { it.tree.close() }
        recent.clear()
        idle.forEach { it.close() }
        idle.clear()
    }
}

/** A single enclosing edit is valid even when several disjoint changes were coalesced. */
private fun changedRange(
    old: String,
    new: String,
): TSInputEdit {
    var start = 0
    while (start < minOf(old.length, new.length) && old[start] == new[start]) start++
    if (start > 0 && old[start - 1].isHighSurrogate()) start--
    var end = old.length
    var next = new.length
    while (end > start && next > start && old[end - 1] == new[next - 1]) {
        end--
        next--
    }
    if (end < old.length && old[end].isLowSurrogate()) {
        end++
        next++
    }

    fun point(
        value: String,
        index: Int,
    ): TSPoint {
        var row = 0
        var line = 0
        for (i in 0 until index) {
            if (value[i] == '\n') {
                row++
                line = i + 1
            }
        }
        return TSPoint(row, (index - line) * 2)
    }
    return TSInputEdit(start * 2, end * 2, next * 2, point(old, start), point(old, end), point(new, next))
}
