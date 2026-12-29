package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.MatchRange
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.UsageGroup
import su.kidoz.jetaprog.editor.navigation.UsageInfo
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.editor.navigation.index.FileContentProvider
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import su.kidoz.jetaprog.editor.navigation.index.toNavigationTarget
import java.io.File

/** Immutable per revision. Resolve lexical owners and explicit imports, never a project-wide spelling match. */
internal class ScriptGraph(
    private val root: String,
    private val files: Map<String, ScriptFile>,
) {
    private data class Reference(
        val path: String,
        val use: ScriptUse,
        val target: IndexedSymbol,
    )

    private val declarations by lazy { files.values.flatMap { it.declarations } }
    private val parents by lazy {
        declarations.filter { it.bases.isNotEmpty() }.associate { entry ->
            entry.symbol to
                entry.bases
                    .mapNotNull { name ->
                        resolve(entry.symbol.filePath, entry.owner, name)?.takeIf {
                            it.kind in types && it != entry.symbol
                        }
                    }.distinct()
        }
    }

    private val overrides by lazy {
        declarations.filter { it.symbol.kind == NavigationSymbolKind.METHOD && !it.static }.associate { method ->
            val owner = files[method.symbol.filePath]?.byOffset?.get(method.owner)?.symbol
            method.symbol to
                parents[owner].orEmpty().mapNotNull { base ->
                    member(base, method.symbol.name)?.takeIf { it.kind == NavigationSymbolKind.METHOD }
                }
        }
    }

    /** Bind only candidate files for the requested symbol, including local aliases. */
    private fun incoming(symbol: IndexedSymbol): Sequence<Reference> =
        files.asSequence().flatMap { (path, file) ->
            val names =
                file.imports
                    .filter { it.original == symbol.name || it.original == "default" }
                    .mapTo(mutableSetOf(symbol.name)) { it.local }
            file.uses
                .asSequence()
                .filter { it.name in names && bind(path, it) == symbol }
                .map { Reference(path, it, symbol) }
        }

    private fun outgoing(symbol: IndexedSymbol): List<Reference> =
        files[symbol.filePath]?.uses.orEmpty().mapNotNull { use ->
            if (use.owner != symbol.offset || use.kind != UsageKind.CALL) return@mapNotNull null
            bind(symbol.filePath, use)?.let { Reference(symbol.filePath, use, it) }
        }

    fun contains(path: String): Boolean = path in files

    private fun member(
        type: IndexedSymbol,
        name: String,
    ): IndexedSymbol? =
        files[type.filePath]
            ?.byName
            ?.get(type.offset to name)
            ?.singleOrNull { !it.static }
            ?.symbol

    private fun resolve(
        path: String,
        scope: Int,
        name: String,
    ): IndexedSymbol? {
        var owner = scope
        while (true) {
            val enclosing = files[path]?.byOffset?.get(owner)
            if (enclosing == null || enclosing.symbol.kind !in types) {
                val matches = files[path]?.byName?.get(owner to name).orEmpty()
                if (matches.isNotEmpty()) return matches.singleOrNull()?.symbol
            }
            if (enclosing == null) break
            if (name in enclosing.parameters) return null
            owner = enclosing.owner
        }
        val binding = files[path]?.imports?.singleOrNull { it.local == name } ?: return null
        return imported(path, binding)
    }

    /** Load explicit dependencies for a local query without walking unrelated directories. */
    fun dependencies(
        path: String,
        position: TextPosition,
    ): List<String> {
        val file = files[path] ?: return emptyList()
        val use = useAt(file, position) ?: return emptyList()
        val names = mutableSetOf(use.receiver ?: use.name)
        if (use.receiver in setOf("super", "this", "self", "cls")) {
            val method = file.byOffset[use.owner]
            file.byOffset[method?.owner]?.bases?.let { names.addAll(it) }
        }
        return file.imports
            .filter { it.local in names || (use.kind == UsageKind.IMPORT && it.original in names) }
            .flatMap { candidates(path, it) }
            .distinct()
            .filter { it !in files }
    }

    private fun candidates(
        path: String,
        binding: ScriptImport,
    ): List<String> {
        val directory = File(path).parentFile ?: return emptyList()
        if (path.substringAfterLast('.').lowercase() in pythonSyntax.extensions) {
            val dots = binding.module.takeWhile { it == '.' }.length
            var base = if (dots == 0) File(root) else directory
            repeat((dots - 1).coerceAtLeast(0)) { base = base.parentFile ?: return emptyList() }
            val stem = base.resolve(binding.module.drop(dots).replace('.', '/')).normalize()
            return listOf(
                "${stem.path}.pyi",
                "${stem.path}.py",
                stem.resolve("__init__.pyi").path,
                stem.resolve("__init__.py").path,
            )
        }
        if (!binding.module.startsWith("./") && !binding.module.startsWith("../")) return emptyList()
        val stem = directory.resolve(binding.module).normalize()
        if (stem.extension in webSyntax.extensions) return listOf(stem.path)
        return webSyntax.extensions.flatMap { listOf("${stem.path}.$it", stem.resolve("index.$it").path) }
    }

    private fun imported(
        path: String,
        binding: ScriptImport,
    ): IndexedSymbol? {
        val python = path.substringAfterLast('.').lowercase() in pythonSyntax.extensions
        val candidates = candidates(path, binding)
        val source = if (python) candidates.firstOrNull { it in files } else candidates.singleOrNull { it in files }
        val target = source ?: return null
        if ((target.substringAfterLast('.').lowercase() in pythonSyntax.extensions) != python) return null
        return files[target]
            ?.byOwner
            ?.get(-1)
            ?.singleOrNull {
                if (binding.original == "default") {
                    it.defaultExport
                } else {
                    it.exported && !it.defaultExport && it.symbol.name == binding.original
                }
            }?.symbol
    }

    private fun bind(
        path: String,
        use: ScriptUse,
    ): IndexedSymbol? {
        if (use.kind == UsageKind.IMPORT) {
            val binding =
                files[path]?.imports?.singleOrNull { it.local == use.name || it.original == use.name } ?: return null
            return imported(path, binding)
        }
        val receiver = use.receiver ?: return resolve(path, use.owner, use.name)
        if (receiver !in setOf("self", "cls", "this", "super")) {
            val file = files[path] ?: return null
            val module = file.imports.singleOrNull { it.local == receiver && it.original == "*" } ?: return null
            var owner = use.owner
            while (true) {
                if (owner to receiver in file.byName) return null
                val enclosing = file.byOffset[owner] ?: break
                if (receiver in enclosing.parameters) return null
                owner = enclosing.owner
            }
            return imported(path, module.copy(original = use.name))
        }
        val method = files[path]?.byOffset?.get(use.owner) ?: return null
        val type = files[path]?.byOffset?.get(method.owner)?.symbol ?: return null
        if (method.static || type.kind !in types) return null
        if (receiver != "super") member(type, use.name)?.let { return it }
        return parents[type].orEmpty().mapNotNull { member(it, use.name) }.singleOrNull()
    }

    fun definition(
        path: String,
        position: TextPosition,
    ): IndexedSymbol? {
        val file = files[path] ?: return null
        file.declarations
            .firstOrNull {
                val symbol = it.symbol
                symbol.line == position.line && position.column in symbol.column..(symbol.column + symbol.nameLength)
            }?.let { return it.symbol }
        return useAt(file, position)?.let { bind(path, it) }
    }

    private fun useAt(
        file: ScriptFile,
        position: TextPosition,
    ): ScriptUse? =
        file.uses.firstOrNull {
            it.position.line == position.line &&
                position.column in it.position.column..(it.position.column + it.name.length)
        }

    fun supers(symbol: IndexedSymbol): List<IndexedSymbol> = parents[symbol] ?: overrides[symbol].orEmpty()

    fun implementations(symbol: IndexedSymbol): List<IndexedSymbol> =
        (if (symbol.kind in types) parents else overrides).filterValues { symbol in it }.keys.toList()

    fun hierarchy(symbol: IndexedSymbol): HierarchyNode {
        val direct =
            supers(symbol).map { HierarchyNode(it.toNavigationTarget(), canExpand = true, isSupertype = true) } +
                implementations(symbol).map { HierarchyNode(it.toNavigationTarget(), canExpand = true) }
        return HierarchyNode(symbol.toNavigationTarget(), direct, canExpand = direct.isNotEmpty(), approximate = true)
    }

    private fun caller(ref: Reference): IndexedSymbol =
        files[ref.path]?.byOffset?.get(ref.use.owner)?.symbol
            ?: IndexedSymbol(File(ref.path).name, ref.path, NavigationSymbolKind.MODULE, ref.path, -1)

    fun calls(
        symbol: IndexedSymbol,
        callers: Boolean,
    ): HierarchyNode {
        val edges =
            if (callers) {
                incoming(symbol).filter { it.use.kind == UsageKind.CALL }.toList()
            } else {
                outgoing(symbol)
            }
        val nodes =
            edges.groupBy { if (callers) caller(it) else it.target }.map { (target, calls) ->
                val sites =
                    calls.map { TextRange(it.use.position, it.use.position.offset(columnDelta = it.use.name.length)) }
                HierarchyNode(target.toNavigationTarget(), canExpand = target.offset >= 0, callSites = sites)
            }
        return HierarchyNode(symbol.toNavigationTarget(), nodes, canExpand = nodes.isNotEmpty(), approximate = true)
    }

    fun usages(
        symbol: IndexedSymbol,
        provider: FileContentProvider,
        include: (String) -> Boolean,
    ): FindUsagesResult {
        val declaration = ScriptUse(symbol.name, TextPosition(symbol.line, symbol.column), -1, UsageKind.DEFINITION)
        val hits =
            (sequenceOf(Reference(symbol.filePath, declaration, symbol)) + incoming(symbol))
                .filter { include(it.path) }
                .take(LIMIT + 1)
                .toList()
        val groups =
            hits.take(LIMIT).groupBy { it.path }.mapNotNull { (path, matches) ->
                val lines = provider.getContent(path)?.lines() ?: return@mapNotNull null
                val usages =
                    matches.sortedBy { it.use.position }.mapNotNull { (_, use) ->
                        val position = use.position
                        val line = lines.getOrNull(position.line) ?: return@mapNotNull null
                        if (!line.startsWith(use.name, position.column)) return@mapNotNull null
                        val target =
                            symbol.toNavigationTarget().copy(filePath = path, position = position, name = use.name)
                        UsageInfo(
                            target,
                            use.kind,
                            line,
                            position.line + 1,
                            MatchRange(position.column, position.column + use.name.lastIndex),
                        )
                    }
                if (usages.isEmpty()) null else UsageGroup(path, File(path).name, usages)
            }
        return FindUsagesResult(
            symbol.toNavigationTarget(),
            groups,
            groups.sumOf { it.usages.size },
            approximate = true,
            truncated = hits.size > LIMIT,
        )
    }

    private companion object {
        const val LIMIT = 500
        val types = setOf(NavigationSymbolKind.CLASS, NavigationSymbolKind.INTERFACE)
    }
}
