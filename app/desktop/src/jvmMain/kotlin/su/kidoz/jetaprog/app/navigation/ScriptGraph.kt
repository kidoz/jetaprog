package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.MatchRange
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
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

    private val scriptPaths = ScriptPaths(File(root))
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
                    inherited(listOf(base), method.symbol.name)?.takeIf { it.kind == NavigationSymbolKind.METHOD }
                }
        }
    }

    private val reverseNames by lazy {
        val result = mutableMapOf<String, MutableList<String>>()
        for ((path, file) in files) {
            for (name in file.uses.mapTo(mutableSetOf()) { it.name }) {
                result.getOrPut(name) { mutableListOf() }.add(path)
            }
        }
        result
    }

    private val aliases by lazy { files.values.flatMap { it.imports }.groupBy { it.original } }

    /** Alias postings narrow candidates. Always bind in the source scope before reporting a reference. */
    private fun incoming(symbol: IndexedSymbol): Sequence<Reference> {
        val names = mutableSetOf(symbol.name)
        if (files[symbol.filePath]?.byOffset?.get(symbol.offset)?.defaultExport == true) names.add("default")
        val pending = ArrayDeque(names)
        while (pending.isNotEmpty()) {
            for (alias in aliases[pending.removeFirst()].orEmpty()) {
                if (names.add(alias.local)) pending.addLast(alias.local)
            }
        }
        return names.asSequence().flatMap { reverseNames[it].orEmpty() }.distinct().flatMap { path ->
            files
                .getValue(path)
                .uses
                .asSequence()
                .filter { (it.name in names || it.receiver != null) && bind(path, it) == symbol }
                .map { Reference(path, it, symbol) }
        }
    }

    private fun outgoing(symbol: IndexedSymbol): List<Reference> =
        files[symbol.filePath]?.uses.orEmpty().mapNotNull { use ->
            if (use.owner != symbol.offset || use.kind != UsageKind.CALL) return@mapNotNull null
            bind(symbol.filePath, use)?.let { Reference(symbol.filePath, use, it) }
        }

    private val moduleEdges by lazy {
        files.mapValues { (path, file) ->
            file.imports
                .filter { it.module.isNotEmpty() }
                .distinctBy { it.module }
                .mapNotNull { edge ->
                    val paths = candidates(path, edge)
                    if (path.substringAfterLast('.').lowercase() in pythonSyntax.extensions) {
                        paths.firstOrNull { it in files }
                    } else {
                        paths.singleOrNull { it in files }
                    }
                }.distinct()
        }
    }

    private val dependents by lazy {
        val reverse = mutableMapOf<String, MutableList<String>>()
        for ((path, imports) in moduleEdges) {
            for (target in imports) reverse.getOrPut(target) { mutableListOf() }.add(path)
        }
        reverse
    }

    fun modules(
        path: String,
        reverse: Boolean,
    ): HierarchyNode? {
        if (path !in files) return null

        fun target(file: String) =
            NavigationTarget(File(file).name, file, NavigationSymbolKind.MODULE, file, TextPosition(0, 0))
        val paths = if (reverse) dependents[path].orEmpty() else moduleEdges[path].orEmpty()
        val children = paths.map { HierarchyNode(target(it), canExpand = true, approximate = true) }
        return HierarchyNode(target(path), children, canExpand = children.isNotEmpty(), approximate = true)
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

    private fun inherited(
        bases: List<IndexedSymbol>,
        name: String,
    ): IndexedSymbol? {
        val pending = ArrayDeque(bases)
        val seen = mutableSetOf<IndexedSymbol>()
        val matches = mutableSetOf<IndexedSymbol>()
        while (pending.isNotEmpty()) {
            val type = pending.removeFirst()
            if (!seen.add(type)) continue
            val member = member(type, name)
            if (member == null) pending.addAll(parents[type].orEmpty()) else matches.add(member)
        }
        return matches.singleOrNull()
    }

    private fun receiverType(
        file: ScriptFile,
        scope: Int,
        name: String,
    ): String? {
        var owner = scope
        while (true) {
            val locals = file.byName[owner to name].orEmpty()
            if (locals.isNotEmpty()) return locals.singleOrNull()?.receiverTypes?.get(name)
            val enclosing = file.byOffset[owner] ?: return null
            if (name in enclosing.parameters) return enclosing.receiverTypes[name]
            owner = enclosing.owner
        }
    }

    private fun resolve(
        path: String,
        scope: Int,
        name: String,
    ): IndexedSymbol? {
        val file = files[path] ?: return null
        return file.lexical(scope, name) {
            file.imports.singleOrNull { !it.reexport && it.local == name }?.let { imported(path, it) }
        }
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
        use.receiver?.let { receiverType(file, use.owner, it) }?.let { names.add(it) }
        if (use.calledReceiver && use.receiver != null) {
            val factory = resolve(path, use.owner, use.receiver)
            if (factory?.filePath == path) file.constructedResults[factory.offset]?.let { names.add(it) }
        }
        val missing = mutableSetOf<String>()
        val seen = mutableSetOf<Pair<String, ScriptImport>>()

        fun collect(
            source: String,
            edge: ScriptImport,
        ) {
            if (seen.size >= 64 || !seen.add(source to edge)) return
            val symbol = if (edge.original == "*") use.name else edge.original
            for (candidate in candidates(source, edge)) {
                val target = files[candidate]
                if (target == null) {
                    missing.add(candidate)
                } else {
                    val python = candidate.substringAfterLast('.').lowercase() in pythonSyntax.extensions
                    for (forward in target.imports.filter { (it.reexport || python) && it.local == symbol }) {
                        collect(candidate, forward)
                    }
                }
            }
        }
        for (binding in file.imports) {
            if (binding.local in names || (use.kind == UsageKind.IMPORT && binding.original in names)) {
                collect(path, binding)
            }
        }
        return missing.toList()
    }

    private fun candidates(
        path: String,
        binding: ScriptImport,
    ): List<String> {
        if (binding.module.isEmpty()) return listOf(path)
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
        val stem =
            if (binding.module.startsWith("./") || binding.module.startsWith("../")) {
                directory.resolve(binding.module).normalize()
            } else {
                scriptPaths.resolve(binding.module) ?: return emptyList()
            }
        if (stem.extension in webSyntax.extensions) return listOf(stem.path)
        return webSyntax.extensions.flatMap { listOf("${stem.path}.$it", stem.resolve("index.$it").path) }
    }

    private fun imported(
        path: String,
        binding: ScriptImport,
    ): IndexedSymbol? {
        val python = path.substringAfterLast('.').lowercase() in pythonSyntax.extensions
        var source = path
        var edge = binding
        repeat(32) {
            val candidates = candidates(source, edge)
            val target = if (python) candidates.firstOrNull { it in files } else candidates.singleOrNull { it in files }
            val file = files[target] ?: return null
            val declaration =
                file.byOwner[-1]?.singleOrNull {
                    when {
                        edge.module.isEmpty() -> it.symbol.name == edge.original
                        edge.original == "default" -> it.defaultExport
                        else -> it.exported && !it.defaultExport && it.symbol.name == edge.original
                    }
                }
            if (declaration != null) return declaration.symbol
            val forward =
                file.imports.singleOrNull {
                    (python || it.reexport == edge.module.isNotEmpty()) && it.local == edge.original
                } ?: return null
            source = target ?: return null
            edge = forward
        }
        return null
    }

    private fun bind(
        path: String,
        use: ScriptUse,
    ): IndexedSymbol? {
        if (use.localTarget >= 0) {
            return files[path]
                ?.byOffset
                ?.get(use.localTarget)
                ?.symbol
                ?.takeIf { it.name == use.name }
        }
        if (use.kind == UsageKind.IMPORT) {
            val binding =
                files[path]?.imports?.singleOrNull { it.local == use.name || it.original == use.name } ?: return null
            return imported(path, binding)
        }
        val receiver = use.receiver ?: return resolve(path, use.owner, use.name)
        if (use.calledReceiver) {
            val callee = resolve(path, use.owner, receiver) ?: return null
            val instance =
                if (callee.kind == NavigationSymbolKind.CLASS) {
                    callee
                } else {
                    val constructor = files[callee.filePath]?.constructedResults?.get(callee.offset) ?: return null
                    resolve(callee.filePath, callee.offset, constructor)?.takeIf {
                        it.kind == NavigationSymbolKind.CLASS
                    }
                        ?: return null
                }
            return inherited(listOf(instance), use.name)
        }
        if (receiver !in setOf("self", "cls", "this", "super")) {
            val file = files[path] ?: return null
            val inferred = receiverType(file, use.owner, receiver)
            if (inferred != null) {
                val type = resolve(path, use.owner, inferred)?.takeIf { it.kind in types } ?: return null
                return inherited(listOf(type), use.name)
            }
            val module = file.imports.singleOrNull { it.local == receiver && it.original == "*" } ?: return null
            var owner = use.owner
            while (true) {
                val locals = file.byName[owner to receiver]
                if (locals != null && (
                        module.namespaceOffset == null ||
                            locals.singleOrNull()?.symbol?.offset != module.namespaceOffset
                    )
                ) {
                    return null
                }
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
        return inherited(parents[type].orEmpty(), use.name)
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
        useAt(file, position)?.let { return bind(path, it) }
        for (declaration in file.declarations) {
            for ((name, parameter) in declaration.parameters) {
                val point = parameter.position
                if (position.line == point.line && position.column in point.column..(point.column + name.length)) {
                    return declaration.parameter(name)
                }
            }
        }
        return null
    }

    private fun useAt(
        file: ScriptFile,
        position: TextPosition,
    ): ScriptUse? =
        file.uses.firstOrNull {
            it.position.line == position.line &&
                position.column in it.position.column..(it.position.column + it.name.length)
        }

    fun supers(symbol: IndexedSymbol): List<IndexedSymbol> =
        if (symbol.kind in types) parents[symbol].orEmpty() else overrides[symbol].orEmpty()

    private val subtypes by lazy { reverse(parents) }
    private val overriding by lazy { reverse(overrides) }

    private fun reverse(edges: Map<IndexedSymbol, List<IndexedSymbol>>): Map<IndexedSymbol, List<IndexedSymbol>> {
        val result = mutableMapOf<IndexedSymbol, MutableList<IndexedSymbol>>()
        for ((child, bases) in edges) {
            for (base in bases.distinct()) result.getOrPut(base) { mutableListOf() }.add(child)
        }
        return result
    }

    fun implementations(symbol: IndexedSymbol): List<IndexedSymbol> =
        (if (symbol.kind in types) subtypes else overriding)[symbol].orEmpty()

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
