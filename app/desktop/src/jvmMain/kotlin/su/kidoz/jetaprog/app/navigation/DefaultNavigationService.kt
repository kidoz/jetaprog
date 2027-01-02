package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.CamelHumpMatcher
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.editor.navigation.BreadcrumbItem
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.LspNavigationAdapter
import su.kidoz.jetaprog.editor.navigation.MatchRange
import su.kidoz.jetaprog.editor.navigation.NavigationHistory
import su.kidoz.jetaprog.editor.navigation.NavigationHistoryEntry
import su.kidoz.jetaprog.editor.navigation.NavigationSearchResult
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.QuickInfo
import su.kidoz.jetaprog.editor.navigation.SearchCategory
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.navigation.StructureItem
import su.kidoz.jetaprog.editor.navigation.UsageHighlight
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.lsp.client.LspClient
import su.kidoz.jetaprog.lsp.protocol.CallHierarchyIncomingCallsParams
import su.kidoz.jetaprog.lsp.protocol.CallHierarchyOutgoingCallsParams
import su.kidoz.jetaprog.lsp.protocol.DocumentHighlightParams
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.HierarchyProvider
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyItem
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlightKind
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSymbolInformation
import su.kidoz.jetaprog.lsp.protocol.LspTypeHierarchyItem
import su.kidoz.jetaprog.lsp.protocol.ReferenceContext
import su.kidoz.jetaprog.lsp.protocol.ReferenceParams
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentPositionParams
import su.kidoz.jetaprog.lsp.protocol.TypeHierarchySubtypesParams
import su.kidoz.jetaprog.lsp.protocol.TypeHierarchySupertypesParams
import su.kidoz.jetaprog.lsp.protocol.WorkspaceSymbolParams
import su.kidoz.jetaprog.lsp.server.EmbeddedLspServer
import su.kidoz.jetaprog.lsp.server.EmbeddedServerRegistry
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import java.io.File
import su.kidoz.jetaprog.plugins.api.language.Location as ProviderLocation
import su.kidoz.jetaprog.plugins.api.services.TextDocument as ProviderTextDocument

/**
 * Default implementation of NavigationService.
 *
 * Provides navigation features by delegating to:
 * 1. Embedded LSP servers (in-process, zero-latency)
 * 2. The language registry (native providers and external LSP servers, hybrid-routed)
 * 3. External LSP client (fallback)
 *
 * Features:
 * - Definition navigation via textDocument/definition
 * - References search via textDocument/references
 * - File structure via textDocument/documentSymbol
 * - Hover info via textDocument/hover
 * - Workspace search (classes, files, symbols)
 *
 * Also maintains navigation history for back/forward navigation.
 *
 * @param languageRegistryProvider Supplies the language registry lazily so navigation can be
 *   constructed before plugin infrastructure is ready.
 */
public class DefaultNavigationService(
    private val lspClient: LspClient?,
    private val fileSystem: FileSystem,
    private val embeddedServerRegistry: EmbeddedServerRegistry? = null,
    private val workspacePath: String = System.getProperty("user.dir"),
    private val languageRegistryProvider: () -> LanguageRegistry? = { null },
    /** Shared with the services layered above so every layer sees one back stack. */
    private val history: NavigationHistory = NavigationHistory(),
    /** Text of a file as the editor currently holds it, or null when it is not open. */
    private val liveContent: (String) -> String? = { null },
    /** Optional decompilation fallback when LSP definition returns nothing (for C# external types). */
    private val csharpDecompileFallback: (
        suspend (
            filePath: String,
            position: TextPosition,
        ) -> NavigationTarget?
    )? = null,
    private val projectFiles: suspend () -> List<FileEntry> = { ProjectSearchIndex(fileSystem, workspacePath).files() },
) : NavigationService {
    private val adapter = LspNavigationAdapter()

    // ========================================================================
    // Symbol Search
    // ========================================================================

    override suspend fun searchClasses(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> {
        if (query.isBlank()) return emptyList()

        val results = mutableListOf<NavigationSearchResult>()

        // Search for symbols matching class-like kinds from embedded servers
        embeddedServerRegistry?.getRegisteredLanguages()?.forEach { languageId ->
            val server = embeddedServerRegistry.getServer(languageId) ?: return@forEach

            // Get all indexed files and search their symbols
            val symbolResults = searchServerSymbols(server, query, limit) { it in CLASS_LIKE_KINDS }
            results.addAll(symbolResults)
        }
        results.addAll(registrySymbols(query, limit) { it in CLASS_LIKE_KINDS })

        return results
            .sortedByDescending { it.score }
            .take(limit)
    }

    override suspend fun searchFiles(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> {
        if (query.isBlank() || limit <= 0) return emptyList()
        val lowerQuery = query.lowercase()
        val searchable = searchableExtensions()
        return projectFiles()
            .asSequence()
            .filter { !it.isHidden && it.name.lowercase().contains(lowerQuery) }
            .filter { fileSystem.extension(it.path).lowercase() in searchable }
            .take(limit)
            .map { entry ->
                NavigationSearchResult(
                    target =
                        NavigationTarget(
                            name = entry.name,
                            qualifiedName = entry.path,
                            kind = NavigationSymbolKind.FILE,
                            filePath = entry.path,
                            position = TextPosition(0, 0),
                            languageId = detectLanguageId(entry.path),
                        ),
                    matchRanges = findMatchRanges(entry.name, lowerQuery),
                    score = calculateMatchScore(entry.name, lowerQuery),
                )
            }.sortedByDescending { it.score }
            .toList()
    }

    override suspend fun searchSymbols(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> {
        if (query.isBlank()) return emptyList()

        val results = mutableListOf<NavigationSearchResult>()

        // Search all symbols from embedded servers (no kind filter)
        embeddedServerRegistry?.getRegisteredLanguages()?.forEach { languageId ->
            val server = embeddedServerRegistry.getServer(languageId) ?: return@forEach
            val symbolResults = searchServerSymbols(server, query, limit) { true }
            results.addAll(symbolResults)
        }
        results.addAll(registrySymbols(query, limit) { true })

        return results
            .sortedByDescending { it.score }
            .take(limit)
    }

    override suspend fun searchEverywhere(
        query: String,
        limit: Int,
    ): Map<SearchCategory, List<NavigationSearchResult>> {
        val results = mutableMapOf<SearchCategory, List<NavigationSearchResult>>()

        results[SearchCategory.CLASSES] = searchClasses(query, SearchScope.PROJECT, limit)
        results[SearchCategory.FILES] = searchFiles(query, SearchScope.PROJECT, limit)
        results[SearchCategory.SYMBOLS] = searchSymbols(query, SearchScope.PROJECT, limit)

        return results
    }

    // ========================================================================
    // Definition Navigation
    // ========================================================================

    override suspend fun getDefinition(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? = getDefinitions(filePath, position).firstOrNull()

    override suspend fun getDefinitions(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> {
        val params =
            TextDocumentPositionParams(
                textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                position = LspPosition(position.line, position.column),
            )

        // Try embedded server first (faster, zero-latency)
        val languageId = detectLanguageId(filePath)
        embeddedServerRegistry?.getServer(languageId)?.let { server ->
            val targets = adapter.toNavigationTargets(server.definition(params))
            if (targets.isNotEmpty()) return targets
        }

        // Ask the language registry next: it aggregates native providers and external
        // LSP servers behind the hybrid per-language routing rules.
        val registryTargets =
            registryLocations(filePath, position) { document, pos ->
                provideDefinition(document, pos)
            }.toDefinitionTargets()
        if (registryTargets.isNotEmpty()) return registryTargets

        if (csharpDecompileFallback != null && filePath.endsWith(".cs", ignoreCase = true)) {
            val fallback = csharpDecompileFallback.invoke(filePath, position)
            if (fallback != null) return listOf(fallback)
        }

        // Fall back to external LSP client
        val client = lspClient ?: return emptyList()
        return adapter.toNavigationTargets(client.definition(params) ?: return emptyList())
    }

    override suspend fun libraryDefinitions(
        document: LibraryDocument,
        position: TextPosition,
    ): List<NavigationTarget> =
        languageRegistryProvider()?.libraryDefinitions(document, position).orEmpty().toDefinitionTargets()

    override suspend fun recordLibraryNavigation(
        document: LibraryDocument,
        position: TextPosition,
    ) {
        history.record(document.displayPath, position, library = document)
    }

    override suspend fun getTypeDefinition(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? {
        // Try embedded server first
        val languageId = detectLanguageId(filePath)
        embeddedServerRegistry?.getServer(languageId)?.let { server ->
            val params =
                TextDocumentPositionParams(
                    textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                    position = LspPosition(position.line, position.column),
                )
            val locations = server.typeDefinition(params)
            locations.firstNotNullOfOrNull { adapter.toNavigationTarget(it) }?.let { return it }
        }

        // External language servers registered through the registry.
        val registry = languageRegistryProvider() ?: return null
        val locations = registry.provideTypeDefinitionLocations(languageId, pathToUri(filePath), position)
        return locations.firstNotNullOfOrNull { adapter.toNavigationTarget(it) }
    }

    override suspend fun getImplementations(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> {
        // Try embedded server first
        val languageId = detectLanguageId(filePath)
        embeddedServerRegistry?.getServer(languageId)?.let { server ->
            val params =
                TextDocumentPositionParams(
                    textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                    position = LspPosition(position.line, position.column),
                )
            val locations = server.implementation(params)
            adapter.toNavigationTargets(locations).takeIf { it.isNotEmpty() }?.let { return it }
        }

        // External language servers registered through the registry.
        val registry = languageRegistryProvider() ?: return emptyList()
        val locations = registry.provideImplementationLocations(languageId, pathToUri(filePath), position)
        return adapter.toNavigationTargets(locations)
    }

    override suspend fun getSuperSymbol(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? = getSuperSymbols(filePath, position).singleOrNull()

    override suspend fun getSuperSymbols(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> =
        directSuperDeclarations(filePath, position) { typePosition ->
            typeHierarchy(filePath, typePosition, includeSubtypes = false)?.children.orEmpty().map { it.target }
        }

    override suspend fun getQuickInfo(
        filePath: String,
        position: TextPosition,
    ): QuickInfo? {
        // Try embedded server first
        val languageId = detectLanguageId(filePath)
        embeddedServerRegistry?.getServer(languageId)?.let { server ->
            val params =
                TextDocumentPositionParams(
                    textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                    position = LspPosition(position.line, position.column),
                )
            val hover = server.hover(params)
            if (hover != null) {
                val symbol =
                    NavigationTarget(
                        name = "Symbol",
                        qualifiedName = "",
                        kind = NavigationSymbolKind.UNKNOWN,
                        filePath = filePath,
                        position = position,
                    )
                return adapter.toQuickInfo(symbol, hover)
            }
        }

        // Fall back to external LSP client
        val client = lspClient ?: return null

        val params =
            TextDocumentPositionParams(
                textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                position = LspPosition(position.line, position.column),
            )

        val hover = client.hover(params) ?: return null

        // Create a basic navigation target for the symbol
        val symbol =
            NavigationTarget(
                name = "Symbol",
                qualifiedName = "",
                kind = NavigationSymbolKind.UNKNOWN,
                filePath = filePath,
                position = position,
            )

        return adapter.toQuickInfo(symbol, hover)
    }

    // ========================================================================
    // Usage Search
    // ========================================================================

    override suspend fun findUsages(
        filePath: String,
        position: TextPosition,
        scope: SearchScope,
    ): FindUsagesResult? {
        // Document highlights carry access kinds that cross-file LSP references lack.
        if (scope == SearchScope.FILE) {
            val highlights = getUsageHighlights(filePath, position)
            if (highlights.isNotEmpty()) return fileUsages(filePath, position, highlights)
        }
        val languageId = detectLanguageId(filePath)
        embeddedServerRegistry?.getServer(languageId)?.let { server ->
            val params =
                ReferenceParams(
                    textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                    position = LspPosition(position.line, position.column),
                    context = ReferenceContext(includeDeclaration = true),
                )
            val locations = server.references(params)
            if (locations.isNotEmpty()) {
                val symbol =
                    NavigationTarget(
                        name = "Symbol",
                        qualifiedName = "",
                        kind = NavigationSymbolKind.UNKNOWN,
                        filePath = filePath,
                        position = position,
                    )
                return scopedReferences(symbol, locations, scope)
            }
        }

        // Ask the language registry next (native providers + external LSP servers)
        val registryReferences =
            registryLocations(filePath, position) { document, pos ->
                provideReferences(document, pos)
            }.map { it.toLspLocation() }
        if (registryReferences.isNotEmpty()) {
            val symbol =
                NavigationTarget(
                    name = "Symbol",
                    qualifiedName = "",
                    kind = NavigationSymbolKind.UNKNOWN,
                    filePath = filePath,
                    position = position,
                )
            return scopedReferences(symbol, registryReferences, scope)
        }

        // Fall back to external LSP client
        val client = lspClient ?: return null

        val params =
            ReferenceParams(
                textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                position = LspPosition(position.line, position.column),
                context = ReferenceContext(includeDeclaration = true),
            )

        val locations = client.references(params) ?: return null
        if (locations.isEmpty()) return null

        // Create a symbol representing the search target
        val symbol =
            NavigationTarget(
                name = "Symbol",
                qualifiedName = "",
                kind = NavigationSymbolKind.UNKNOWN,
                filePath = filePath,
                position = position,
            )

        return scopedReferences(symbol, locations, scope)
    }

    private fun scopedReferences(
        symbol: NavigationTarget,
        locations: List<LspLocation>,
        scope: SearchScope,
    ): FindUsagesResult {
        val result = adapter.toFindUsagesResult(symbol, locations.distinct())
        if (scope != SearchScope.FILE) return result
        val groups = result.groups.filter { it.filePath == symbol.filePath }
        return result.copy(groups = groups, totalCount = groups.sumOf { it.usages.size })
    }

    private fun fileUsages(
        path: String,
        position: TextPosition,
        highlights: List<UsageHighlight>,
    ): FindUsagesResult {
        val uri = pathToUri(path)
        val symbol = NavigationTarget("Symbol", "", NavigationSymbolKind.UNKNOWN, path, position)
        val kinds =
            highlights.associate {
                val start = LspPosition(it.startLine, it.startColumn)
                val end = LspPosition(it.endLine, it.endColumn)
                LspLocation(uri, LspRange(start, end)) to it.kind
            }
        return adapter.toFindUsagesResult(symbol, kinds.keys.toList(), kinds)
    }

    override suspend fun getUsageHighlights(
        filePath: String,
        position: TextPosition,
    ): List<UsageHighlight> {
        // Try embedded server first
        val languageId = detectLanguageId(filePath)
        embeddedServerRegistry?.getServer(languageId)?.let { server ->
            val params =
                DocumentHighlightParams(
                    textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                    position = LspPosition(position.line, position.column),
                )
            val highlights = server.documentHighlight(params)
            if (highlights.isNotEmpty()) return toUsageHighlights(highlights)
        }

        // External language servers (gopls, jdtls, ...) registered through the registry.
        languageRegistryProvider()
            ?.provideDocumentHighlights(languageId, pathToUri(filePath), position)
            ?.takeIf { it.isNotEmpty() }
            ?.let { return toUsageHighlights(it) }

        // Fall back to external LSP client
        val client = lspClient ?: return emptyList()

        val params =
            TextDocumentPositionParams(
                textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                position = LspPosition(position.line, position.column),
            )

        return toUsageHighlights(client.documentHighlight(params) ?: return emptyList())
    }

    /** The server's highlights as the editor paints them, keeping its read/write distinction. */
    private fun toUsageHighlights(highlights: List<LspDocumentHighlight>): List<UsageHighlight> =
        highlights.map { highlight ->
            val range = highlight.range
            UsageHighlight(
                startLine = range.start.line,
                startColumn = range.start.character,
                endLine = range.end.line,
                endColumn = range.end.character,
                kind =
                    when (highlight.kind) {
                        LspDocumentHighlightKind.Write -> UsageKind.WRITE
                        LspDocumentHighlightKind.Read -> UsageKind.READ
                        else -> UsageKind.UNKNOWN
                    },
            )
        }

    // ========================================================================
    // Structure Navigation
    // ========================================================================

    override suspend fun getFileStructure(filePath: String): List<StructureItem> {
        // Try embedded server first
        val languageId = detectLanguageId(filePath)
        embeddedServerRegistry?.getServer(languageId)?.let { server ->
            val params =
                DocumentSymbolParams(
                    textDocument = TextDocumentIdentifier(pathToUri(filePath)),
                )
            val symbols = server.documentSymbol(params)
            if (symbols.isNotEmpty()) {
                return adapter.toStructureItems(symbols, filePath)
            }
        }

        // External language servers (gopls, jdtls, ...) registered through the registry.
        languageRegistryProvider()
            ?.provideDocumentSymbols(languageId, pathToUri(filePath))
            ?.takeIf { it.isNotEmpty() }
            ?.let { return adapter.toStructureItems(it, filePath) }

        // Fall back to external LSP client
        val client = lspClient ?: return emptyList()

        val params =
            DocumentSymbolParams(
                textDocument = TextDocumentIdentifier(pathToUri(filePath)),
            )

        val symbols = client.documentSymbols(params) ?: return emptyList()
        return adapter.toStructureItems(symbols, filePath)
    }

    override suspend fun getBreadcrumbs(
        filePath: String,
        position: TextPosition,
    ): List<BreadcrumbItem> {
        // Get file structure and find the path to current position
        val structure = getFileStructure(filePath)
        val breadcrumbs = mutableListOf<BreadcrumbItem>()

        // Add file as first breadcrumb
        val fileName = File(filePath).name
        breadcrumbs.add(
            BreadcrumbItem(
                name = fileName,
                target =
                    NavigationTarget(
                        name = fileName,
                        qualifiedName = filePath,
                        kind = NavigationSymbolKind.FILE,
                        filePath = filePath,
                        position = TextPosition(0, 0),
                    ),
                kind = NavigationSymbolKind.FILE,
            ),
        )

        // Find containing symbols at the position
        fun findContainingSymbols(
            items: List<StructureItem>,
            path: MutableList<BreadcrumbItem>,
        ) {
            for (item in items) {
                val target = item.target
                val startLine = target.position.line
                val endLine = target.endPosition?.line ?: startLine

                if (position.line in startLine..endLine) {
                    path.add(
                        BreadcrumbItem(
                            name = target.name,
                            target = target,
                            kind = target.kind,
                        ),
                    )
                    findContainingSymbols(item.children, path)
                    return
                }
            }
        }

        findContainingSymbols(structure, breadcrumbs)
        return breadcrumbs
    }

    // ========================================================================
    // Hierarchy Navigation
    // ========================================================================

    private suspend fun hierarchyProviders(
        path: String,
        calls: Boolean,
    ): List<HierarchyProvider> {
        val language = detectLanguageId(path)
        val external = languageRegistryProvider()?.hierarchyProviders(language, pathToUri(path), calls).orEmpty()
        return listOfNotNull(embeddedServerRegistry?.getServer(language)) + external + listOfNotNull(lspClient)
    }

    override suspend fun getCallHierarchy(
        filePath: String,
        position: TextPosition,
        incoming: Boolean,
    ): HierarchyNode? {
        val params =
            TextDocumentPositionParams(
                TextDocumentIdentifier(pathToUri(filePath)),
                LspPosition(position.line, position.column),
            )
        for (server in hierarchyProviders(filePath, true)) {
            val roots = server.prepareCallHierarchy(params).mapNotNull { callNode(server, it) }
            if (roots.size > 1) return HierarchyNode(roots.first().target, roots, chooseRoot = true)
            roots
                .singleOrNull()
                ?.expand
                ?.invoke(incoming)
                ?.let { return it }
        }
        return null
    }

    private fun callNode(
        server: HierarchyProvider,
        item: LspCallHierarchyItem,
    ): HierarchyNode? {
        val root = item.target() ?: return null
        return HierarchyNode(root, canExpand = true, expand = { incoming ->
            val edges =
                if (incoming) {
                    server.callHierarchyIncomingCalls(CallHierarchyIncomingCallsParams(item)).map {
                        it.from to it.fromRanges
                    }
                } else {
                    server.callHierarchyOutgoingCalls(CallHierarchyOutgoingCallsParams(item)).map {
                        it.to to it.fromRanges
                    }
                }
            val nodes =
                edges.groupBy({ it.first }, { it.second }).mapNotNull { (related, ranges) ->
                    val sites =
                        ranges.flatten().distinct().map { range ->
                            TextRange(
                                TextPosition(range.start.line, range.start.character),
                                TextPosition(range.end.line, range.end.character),
                            )
                        }
                    callNode(server, related)?.copy(callSites = sites)
                }
            HierarchyNode(root, nodes, canExpand = nodes.isNotEmpty(), expand = callNode(server, item)?.expand)
        })
    }

    private fun LspCallHierarchyItem.target(): NavigationTarget? =
        adapter
            .toNavigationTarget(LspLocation(uri, selectionRange), name, adapter.mapSymbolKind(kind))
            ?.copy(qualifiedName = detail ?: name)

    private fun LspTypeHierarchyItem.target(): NavigationTarget? =
        adapter
            .toNavigationTarget(LspLocation(uri, selectionRange), name, adapter.mapSymbolKind(kind))
            ?.copy(qualifiedName = detail ?: name)

    override suspend fun getTypeHierarchy(
        filePath: String,
        position: TextPosition,
    ): HierarchyNode? {
        typeHierarchy(filePath, position, includeSubtypes = true)?.let { return it }
        // Some providers expose implementations without a type hierarchy (traits and interfaces in particular).
        val extension = filePath.substringAfterLast('.').lowercase()
        if (extension !in setOf("go", "rs", "java", "cs", "cpp", "cxx", "cc", "h", "hpp", "c")) return null
        val implementations = getImplementations(filePath, position)
        if (implementations.isEmpty()) return null
        val root = getDefinitions(filePath, position).singleOrNull() ?: return null
        val nodes =
            implementations
                .distinctBy { it.filePath to it.position }
                .filterNot { it.filePath == root.filePath && it.position == root.position }
                .map { HierarchyNode(it, canExpand = true, isImplementation = true) }
        return if (nodes.isEmpty()) null else HierarchyNode(root, nodes, canExpand = true)
    }

    private suspend fun typeHierarchy(
        filePath: String,
        position: TextPosition,
        includeSubtypes: Boolean,
    ): HierarchyNode? {
        val params =
            TextDocumentPositionParams(
                TextDocumentIdentifier(pathToUri(filePath)),
                LspPosition(position.line, position.column),
            )
        for (server in hierarchyProviders(filePath, false)) {
            val items = server.prepareTypeHierarchy(params)
            val roots = items.mapNotNull { typeNode(server, it) }
            if (roots.isEmpty()) continue
            if (!includeSubtypes) {
                val parents =
                    items
                        .flatMap { server.typeHierarchySupertypes(TypeHierarchySupertypesParams(it)) }
                        .mapNotNull { it.target() }
                        .distinct()
                        .map { HierarchyNode(it, isSupertype = true) }
                return HierarchyNode(roots.first().target, parents)
            }
            if (roots.size > 1) return HierarchyNode(roots.first().target, roots, chooseRoot = true)
            return roots.single().expand?.invoke(false)
        }
        return null
    }

    private fun typeNode(
        server: HierarchyProvider,
        item: LspTypeHierarchyItem,
    ): HierarchyNode? {
        val root = item.target() ?: return null
        return HierarchyNode(root, canExpand = true, expand = {
            val parents =
                server
                    .typeHierarchySupertypes(TypeHierarchySupertypesParams(item))
                    .mapNotNull { typeNode(server, it)?.copy(isSupertype = true) }
            val children =
                server
                    .typeHierarchySubtypes(TypeHierarchySubtypesParams(item))
                    .mapNotNull { typeNode(server, it) }
            val nodes = parents + children
            HierarchyNode(root, nodes, canExpand = nodes.isNotEmpty())
        })
    }

    // ========================================================================
    // History Navigation
    // ========================================================================

    override suspend fun getRecentFiles(limit: Int): List<NavigationHistoryEntry> =
        history.getRecentFiles(limit).map { filePath ->
            NavigationHistoryEntry(
                filePath = filePath,
                position = TextPosition(0, 0),
                timestamp = System.currentTimeMillis(),
                preview = null,
            )
        }

    override suspend fun getRecentLocations(limit: Int): List<NavigationHistoryEntry> =
        history.getRecentLocations(limit)

    override suspend fun seedRecentFiles(paths: List<String>) {
        history.restoreRecentFiles(paths)
    }

    override suspend fun recordNavigation(
        filePath: String,
        position: TextPosition,
        preview: String?,
    ) {
        history.record(filePath, position, preview)
    }

    override suspend fun goBack(): NavigationHistoryEntry? = history.goBack()

    override suspend fun goForward(): NavigationHistoryEntry? = history.goForward()

    override suspend fun canGoBack(): Boolean = history.canGoBack()

    override suspend fun canGoForward(): Boolean = history.canGoForward()

    override suspend fun getLastEditLocation(): NavigationHistoryEntry? = history.getLastEditLocation()

    // ========================================================================
    // Utility Methods
    // ========================================================================

    /**
     * Record an edit location for "last edit location" navigation.
     */
    override suspend fun recordEdit(
        filePath: String,
        position: TextPosition,
        preview: String?,
    ) {
        history.recordEdit(filePath, position, preview)
    }

    /**
     * Convert file path to file:// URI.
     */
    private fun pathToUri(filePath: String): String =
        if (filePath.startsWith("file://")) filePath else fileUri(filePath)

    /**
     * Convert file:// URI to path.
     */
    private fun uriToPath(uri: String): String? = uri.takeIf { it.startsWith("file://") }?.filePath()

    /**
     * Detect language ID from the file name via the language definition registry.
     */
    private fun detectLanguageId(
        filePath: String,
        content: String? = null,
    ): String {
        if (filePath.endsWith(".pl", true)) {
            languageRegistryProvider()
                ?.openDocuments
                ?.value
                ?.get(pathToUri(filePath))
                ?.let { return it }
            if (content != null) LanguageDefinitionRegistry.detect(filePath, content)?.let { return it.value }
        }
        return LanguageDefinitionRegistry.detect(filePath)?.value
            ?: filePath.substringAfterLast('.', "").lowercase()
    }

    /**
     * Runs a language-registry query against a snapshot of the file and converts the
     * resulting provider locations to LSP locations for the navigation adapter.
     */
    private suspend fun registryLocations(
        filePath: String,
        position: TextPosition,
        query: suspend LanguageRegistry.(ProviderTextDocument, TextPosition) -> List<ProviderLocation>,
    ): List<ProviderLocation> {
        val registry = languageRegistryProvider() ?: return emptyList()
        val content = liveContent(filePath) ?: fileSystem.readText(filePath).getOrNull() ?: return emptyList()
        val languageId = LanguageId(detectLanguageId(filePath, content))
        val document = SnapshotTextDocument.of(filePath, languageId, content)
        return registry.query(document, position)
    }

    private fun List<ProviderLocation>.toDefinitionTargets(): List<NavigationTarget> =
        mapNotNull { location ->
            val document = location.library ?: return@mapNotNull adapter.toNavigationTarget(location.toLspLocation())
            NavigationTarget(
                name = document.displayPath.substringAfterLast('/'),
                qualifiedName = document.displayPath,
                kind = NavigationSymbolKind.UNKNOWN,
                filePath = document.displayPath,
                position = location.range.start,
                endPosition = location.range.end,
                languageId = document.languageId,
                library = document,
            )
        }

    private fun ProviderLocation.toLspLocation(): LspLocation =
        LspLocation(
            uri = uri,
            range =
                LspRange(
                    start = LspPosition(range.start.line, range.start.column),
                    end = LspPosition(range.end.line, range.end.column),
                ),
        )

    // ========================================================================
    // Search Helpers
    // ========================================================================

    /**
     * Search symbols from an embedded server via `workspace/symbol`.
     *
     * Servers without workspace indexing return no symbols, in which case the
     * caller falls back to its other sources.
     */
    private suspend fun searchServerSymbols(
        server: EmbeddedLspServer,
        query: String,
        limit: Int,
        kindFilter: (NavigationSymbolKind) -> Boolean,
    ): List<NavigationSearchResult> =
        toSearchResults(server.workspaceSymbol(WorkspaceSymbolParams(query)), query, limit, kindFilter)

    /**
     * Symbols from the external language servers. Without this, Go to Class and Go
     * to Symbol came from the regex index even with gopls or jdtls running.
     */
    private suspend fun registrySymbols(
        query: String,
        limit: Int,
        kindFilter: (NavigationSymbolKind) -> Boolean,
    ): List<NavigationSearchResult> {
        val registry = languageRegistryProvider() ?: return emptyList()
        return toSearchResults(registry.searchWorkspaceSymbols(query), query, limit, kindFilter)
    }

    private fun toSearchResults(
        symbols: List<LspSymbolInformation>,
        query: String,
        limit: Int,
        kindFilter: (NavigationSymbolKind) -> Boolean,
    ): List<NavigationSearchResult> =
        symbols
            .mapNotNull { symbol ->
                val kind = adapter.mapSymbolKind(symbol.kind)
                if (!kindFilter(kind)) return@mapNotNull null

                val filePath = uriToPath(symbol.location.uri) ?: return@mapNotNull null
                NavigationSearchResult(
                    target =
                        NavigationTarget(
                            name = symbol.name,
                            qualifiedName =
                                symbol.containerName
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let { "$it.${symbol.name}" }
                                    ?: symbol.name,
                            kind = kind,
                            filePath = filePath,
                            position =
                                TextPosition(
                                    symbol.location.range.start.line,
                                    symbol.location.range.start.character,
                                ),
                            endPosition =
                                TextPosition(
                                    symbol.location.range.end.line,
                                    symbol.location.range.end.character,
                                ),
                            containerName = symbol.containerName,
                            languageId = detectLanguageId(filePath),
                        ),
                    matchRanges = findMatchRanges(symbol.name, query),
                    score = calculateMatchScore(symbol.name, query),
                )
            }.take(limit)

    /**
     * Find match ranges in a string for highlighting.
     */
    private fun findMatchRanges(
        text: String,
        query: String,
    ): List<MatchRange> {
        if (query.isBlank()) return emptyList()
        // CamelHump fragments first (finds `FIF` in `findInFiles`); fall back
        // to plain substring occurrences for matches the hump matcher rejects.
        val fragments = CamelHumpMatcher(query).matchingFragments(text)
        if (fragments != null) {
            return fragments.map { MatchRange(start = it.first, endInclusive = it.last) }
        }
        val ranges = mutableListOf<MatchRange>()
        val lowerText = text.lowercase()
        val lowerQuery = query.lowercase()

        var startIndex = 0
        while (true) {
            val index = lowerText.indexOf(lowerQuery, startIndex)
            if (index < 0) break
            ranges.add(MatchRange(index, index + query.length - 1))
            startIndex = index + 1
        }

        return ranges
    }

    /**
     * Calculate a match score for sorting search results.
     * Higher score = better match.
     */
    private fun calculateMatchScore(
        text: String,
        query: String,
    ): Int {
        val lowerText = text.lowercase()
        val lowerQuery = query.lowercase()

        var score = 0

        // Exact match gets highest score
        if (lowerText == lowerQuery) {
            score += 1000
        }

        // Starts with query gets high score
        if (lowerText.startsWith(lowerQuery)) {
            score += 500
        }

        // Contains query
        if (lowerText.contains(lowerQuery)) {
            score += 100
        }

        // CamelHump matching with IntelliJ-style scoring (word-start bonus,
        // gap and skipped-hump penalties); 0 when the hump matcher rejects.
        score += CamelHumpMatcher(query).matchingScore(text) ?: 0

        // Shorter names are preferred for equal matches
        score -= text.length

        return score
    }
}

/** Kinds Go to Class offers; everything else is left to Go to Symbol. */
private val CLASS_LIKE_KINDS =
    setOf(
        NavigationSymbolKind.CLASS,
        NavigationSymbolKind.INTERFACE,
        NavigationSymbolKind.ENUM,
        NavigationSymbolKind.STRUCT,
        NavigationSymbolKind.OBJECT,
        NavigationSymbolKind.TRAIT,
    )

/**
 * Extensions Go to File offers: everything a registered language definition claims,
 * plus a few plain project files. A hardcoded list used to miss whole languages
 * (C#, SQL, HTML, CSS, CMake) and common variants such as `.cc` or `.mts`.
 */
internal fun searchableExtensions(): Set<String> =
    LanguageDefinitionRegistry
        .all()
        .flatMapTo(mutableSetOf()) { definition -> definition.extensions.map { it.removePrefix(".").lowercase() } }
        .plus(PLAIN_SEARCHABLE_EXTENSIONS)

/** Project files worth finding by name that no language definition claims. */
private val PLAIN_SEARCHABLE_EXTENSIONS = setOf("txt", "gradle", "properties", "sh", "bat", "csproj", "sln", "vapi")
