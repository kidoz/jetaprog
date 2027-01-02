package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol

internal data class ScriptCandidates(
    val names: Set<String>,
    val paths: Set<String>,
)

/** The first reverse query builds the directory. Later publications touch only the old and new names. */
internal class ScriptPostings {
    private val byName = mutableMapOf<String, MutableSet<String>>()
    private val aliases = mutableMapOf<String, MutableSet<String>>()

    // Live buffers and misses must never reach the disk cache. Invalidate by the files read,
    // including absent module candidates, even when the querying file itself has not changed.
    private class Binding(
        val inputs: Set<String>,
        val targets: List<IndexedSymbol>,
    )

    private val bindings = linkedMapOf<LinkQuery, Binding>()
    private val readers = mutableMapOf<String, MutableSet<LinkQuery>>()
    private var inputCount = 0

    @Synchronized
    fun binding(
        version: Long,
        query: LinkQuery,
    ): List<IndexedSymbol>? = if (version == revision) bindings[query]?.targets else null

    @Synchronized
    fun remember(
        version: Long,
        query: LinkQuery,
        inputs: Set<String>,
        result: List<IndexedSymbol>,
    ) {
        if (version != revision || query in bindings || inputs.size > 96) return
        while (bindings.size >= 2048 || inputCount + inputs.size > 8192) drop(bindings.keys.first())
        bindings[query] = Binding(inputs, result)
        inputCount += inputs.size
        for (path in inputs) readers.getOrPut(path) { mutableSetOf() }.add(query)
    }

    private fun drop(query: LinkQuery) {
        val record = bindings.remove(query) ?: return
        inputCount -= record.inputs.size
        for (path in record.inputs) {
            val queries = readers[path] ?: continue
            queries.remove(query)
            if (queries.isEmpty()) readers.remove(path)
        }
    }

    private var ready = false
    private var modules: ScriptModules? = null

    @Synchronized
    fun neighbors(
        version: Long,
        files: Map<String, ScriptFile>,
        resolver: ScriptResolver,
        path: String,
        reverse: Boolean,
    ): List<String>? {
        if (version != revision) return null
        val table = modules ?: ScriptModules().also { modules = it }
        return table.neighbors(files, resolver, path, reverse)
    }

    @Volatile
    var revision = 0L
        private set

    @Synchronized
    fun replace(
        path: String,
        previous: ScriptFile?,
        next: ScriptFile?,
    ) {
        revision++
        readers.remove(path)?.forEach(::drop)
        if (previous?.imports != next?.imports) modules?.changed(path, previous == null || next == null)
        if (!ready) return
        if (previous != null) index(path, previous, false)
        if (next != null) index(path, next, true)
    }

    private fun index(
        path: String,
        file: ScriptFile,
        add: Boolean,
    ) {
        fun update(
            table: MutableMap<String, MutableSet<String>>,
            name: String,
        ) {
            if (add) {
                table.getOrPut(name) { linkedSetOf() }.add(path)
            } else {
                val paths = table[name] ?: return
                paths.remove(path)
                if (paths.isEmpty()) table.remove(name)
            }
        }

        for (use in file.uses) update(byName, use.name)
        for (declaration in file.declarations) {
            for (base in declaration.bases) update(byName, base.substringAfterLast('.'))
            if (declaration.symbol.kind == NavigationSymbolKind.METHOD) update(byName, declaration.symbol.name)
        }
        for (binding in file.imports) update(aliases, binding.original)
        for (index in file.aliases.values) update(aliases, file.uses[index].name)
    }

    @Synchronized
    fun find(
        version: Long,
        files: Map<String, ScriptFile>,
        symbol: IndexedSymbol,
    ): ScriptCandidates? {
        if (version != revision) return null
        if (!ready) {
            for ((path, file) in files) index(path, file, true)
            ready = true
        }
        val names = mutableSetOf(symbol.name)
        if (files[symbol.filePath]?.byOffset?.get(symbol.offset)?.defaultExport == true) names.add("default")
        val pending = ArrayDeque(names)
        val paths = linkedSetOf<String>()
        while (pending.isNotEmpty()) {
            val name = pending.removeFirst()
            paths.addAll(byName[name].orEmpty())
            for (path in aliases[name].orEmpty()) {
                val file = files.getValue(path)
                for ((offset, index) in file.aliases) {
                    if (file.uses[index].name != name) continue
                    val alias = file.byOffset[offset]?.symbol?.name ?: continue
                    if (names.add(alias)) pending.addLast(alias)
                }
                for (binding in file.imports) {
                    if (binding.original == name && names.add(binding.local)) pending.addLast(binding.local)
                }
            }
        }
        return ScriptCandidates(names, paths)
    }
}
