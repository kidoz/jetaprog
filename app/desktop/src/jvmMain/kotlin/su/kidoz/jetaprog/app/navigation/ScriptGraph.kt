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
    private val postings: ScriptPostings = ScriptPostings(),
    private val links: NavigationLinks? = null,
    private val revisions: Map<String, String> = emptyMap(),
) {
    private data class Reference(
        val path: String,
        val use: ScriptUse,
        val target: IndexedSymbol,
    )

    private val scriptPaths = ScriptPaths(File(root))
    private val resolver = ScriptResolver(root, files, scriptPaths)
    private val generation = postings.revision
    private val fallback by lazy { ScriptPostings() }

    // A caller can retain an immutable snapshot across an edit.
    private fun candidatesFor(symbol: IndexedSymbol) =
        postings.find(generation, files, symbol) ?: checkNotNull(fallback.find(0, files, symbol))

    private fun bind(
        path: String,
        use: ScriptUse,
    ): IndexedSymbol? {
        if (use.localTarget >= 0 || links == null) return resolver.bind(path, use)
        val query = LinkQuery(path, "use", use.position.line, use.position.column)
        return memo(query) { listOfNotNull(it.bind(path, use)) }.singleOrNull()
    }

    private fun callTarget(
        path: String,
        use: ScriptUse,
    ): IndexedSymbol? {
        val target = bind(path, use) ?: return null
        if (target.kind != NavigationSymbolKind.VARIABLE) return target
        val query = LinkQuery(path, "call", use.position.line, use.position.column)
        // Rebind the first hop inside the dependency recorder as well.
        return memo(query) { listOfNotNull(it.callTarget(path, use)) }.singleOrNull()
    }

    private fun memo(
        query: LinkQuery,
        compute: (ScriptResolver) -> List<IndexedSymbol>,
    ): List<IndexedSymbol> {
        val store = links ?: return compute(resolver)
        postings.binding(generation, query)?.let { return it }
        val environment = scriptPaths.fingerprint
        val cached = store.lookup(query)
        if (cached != null && cached.environment == environment &&
            cached.inputs.all { (path, key) ->
                if (key == null) path !in files else revisions[path] == key
            }
        ) {
            val result = cached.targets.mapNotNull { files[it.path]?.byOffset?.get(it.offset)?.symbol }
            if (result.size == cached.targets.size) {
                store.reused()
                return result
            }
        }
        val reads = mutableSetOf(query.path)
        val result = compute(ScriptResolver(root, files, scriptPaths, reads))
        if (reads.size > 96 || result.any { it.kind == NavigationSymbolKind.PARAMETER }) return result
        if (result.isEmpty() || reads.any { it in files && it !in revisions }) {
            postings.remember(generation, query, reads, result)
        } else {
            store.remember(
                LinkRecord(
                    query,
                    environment,
                    reads.associateWith { revisions[it] },
                    result.map { LinkTarget(it.filePath, it.offset) },
                ),
            )
        }
        return result
    }

    fun dependencies(
        path: String,
        position: TextPosition,
    ): List<String> = resolver.dependencies(path, position)

    private fun incoming(
        symbol: IndexedSymbol,
        callsOnly: Boolean = false,
        scope: Set<String>? = null,
    ): Sequence<Reference> {
        // A file query should not allocate reverse postings for a project that happens to be warm.
        val candidates = if (scope == null) candidatesFor(symbol) else null
        val paths = candidates?.paths ?: scope.orEmpty().filter { it in files }
        return paths.asSequence().flatMap { path ->
            files
                .getValue(path)
                .uses
                .asSequence()
                .filter { candidates == null || it.name in candidates.names || it.receiver != null }
                .filter {
                    if (callsOnly) {
                        it.kind == UsageKind.CALL && callTarget(path, it) == symbol
                    } else {
                        bind(path, it) == symbol
                    }
                }.map { Reference(path, it, symbol) }
        }
    }

    private fun outgoing(symbol: IndexedSymbol): List<Reference> =
        files[symbol.filePath]?.uses.orEmpty().mapNotNull { use ->
            if (use.owner != symbol.offset || use.kind != UsageKind.CALL || use.form == ReceiverForm.CAPTURED) {
                return@mapNotNull null
            }
            callTarget(symbol.filePath, use)?.let { Reference(symbol.filePath, use, it) }
        }

    fun modules(
        path: String,
        reverse: Boolean,
    ): HierarchyNode? {
        if (path !in files) return null

        fun target(file: String) =
            NavigationTarget(File(file).name, file, NavigationSymbolKind.MODULE, file, TextPosition(0, 0))
        val paths =
            postings.neighbors(generation, files, resolver, path, reverse)
                ?: checkNotNull(fallback.neighbors(0, files, resolver, path, reverse))
        val children = paths.map { HierarchyNode(target(it), canExpand = true, approximate = true) }
        return HierarchyNode(target(path), children, canExpand = children.isNotEmpty(), approximate = true)
    }

    /** Limit speculative probing to direct imports of the open tabs. */
    fun priorityCandidates(paths: List<String>): List<String> =
        paths
            .asSequence()
            .flatMap { path ->
                files[path]
                    ?.imports
                    .orEmpty()
                    .asSequence()
                    .distinctBy { it.module }
                    .take(8)
                    .flatMap { resolver.candidates(path, it) }
            }.filterNot { it in files }
            .distinct()
            .take(96)
            .toList()

    fun contains(path: String): Boolean = path in files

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
        file.useAt(position)?.let { return bind(path, it) }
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

    fun supers(symbol: IndexedSymbol): List<IndexedSymbol> {
        if (symbol.kind !in types && symbol.kind != NavigationSymbolKind.METHOD) return emptyList()
        return memo(LinkQuery(symbol.filePath, "super", symbol.offset)) { it.supers(symbol) }
    }

    fun implementations(symbol: IndexedSymbol): List<IndexedSymbol> = implementations(symbol, null).toList()

    private fun implementations(
        symbol: IndexedSymbol,
        scope: Set<String>?,
    ): Sequence<IndexedSymbol> {
        if (symbol.kind !in types && symbol.kind != NavigationSymbolKind.METHOD) return emptySequence()
        val candidates = if (scope == null) candidatesFor(symbol) else null
        val paths = candidates?.paths ?: scope.orEmpty().filter { it in files }
        return paths.asSequence().flatMap { path ->
            files.getValue(path).declarations.mapNotNull { declaration ->
                val candidate = declaration.symbol
                val possible =
                    if (symbol.kind in types) {
                        candidates == null || declaration.bases.any { it.substringAfterLast('.') in candidates.names }
                    } else {
                        candidate.kind == NavigationSymbolKind.METHOD && !declaration.static &&
                            candidate.name == symbol.name
                    }
                candidate.takeIf { possible && symbol in supers(candidate) }
            }
        }
    }

    fun hierarchy(symbol: IndexedSymbol): HierarchyNode {
        fun edge(
            related: IndexedSymbol,
            parent: Boolean,
        ): HierarchyNode {
            val base = if (parent) related else symbol
            val derived = if (parent) symbol else related
            val contract = base.kind == NavigationSymbolKind.INTERFACE && derived.kind == NavigationSymbolKind.CLASS
            return HierarchyNode(
                related.toNavigationTarget(),
                canExpand = true,
                isSupertype = parent,
                isImplementation = contract,
                approximate = true,
            )
        }
        val direct = supers(symbol).map { edge(it, true) } + implementations(symbol).map { edge(it, false) }
        return HierarchyNode(symbol.toNavigationTarget(), direct, canExpand = direct.isNotEmpty(), approximate = true)
    }

    private fun caller(ref: Reference): IndexedSymbol {
        if (ref.use.form == ReceiverForm.CAPTURED) {
            val site = ref.use.position
            val python = ref.use.receiver == "self"
            val label = if (python) "<lambda>" else "<arrow>"
            return IndexedSymbol(
                label,
                label,
                NavigationSymbolKind.FUNCTION,
                ref.path,
                -1,
                line = site.line,
                column = site.column,
                languageId =
                    files[ref.path]
                        ?.byOffset
                        ?.get(ref.use.owner)
                        ?.symbol
                        ?.languageId
                        .orEmpty(),
            )
        }
        return files[ref.path]?.byOffset?.get(ref.use.owner)?.symbol
            ?: IndexedSymbol(File(ref.path).name, ref.path, NavigationSymbolKind.MODULE, ref.path, -1)
    }

    fun calls(
        path: String,
        position: TextPosition,
        callers: Boolean,
    ): HierarchyNode? {
        val use = files[path]?.useAt(position)
        val root = if (use?.kind == UsageKind.CALL) callTarget(path, use) else definition(path, position)
        return root?.let { calls(it, callers) }
    }

    fun calls(
        symbol: IndexedSymbol,
        callers: Boolean,
    ): HierarchyNode {
        val edges =
            if (callers) {
                incoming(symbol, callsOnly = true).toList()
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
        scope: Set<String>? = null,
    ): FindUsagesResult {
        val declaration = ScriptUse(symbol.name, TextPosition(symbol.line, symbol.column), -1, UsageKind.DEFINITION)
        val overrides =
            if (symbol.kind == NavigationSymbolKind.METHOD) {
                implementations(symbol, scope).map {
                    val use = ScriptUse(it.name, TextPosition(it.line, it.column), -1, UsageKind.OVERRIDE)
                    Reference(it.filePath, use, symbol)
                }
            } else {
                emptySequence()
            }
        val hits =
            (sequenceOf(Reference(symbol.filePath, declaration, symbol)) + overrides + incoming(symbol, scope = scope))
                .filter { scope == null || it.path in scope }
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
