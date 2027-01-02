package su.kidoz.jetaprog.editor.navigation.index

import su.kidoz.jetaprog.common.text.CamelHumpMatcher
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.navigation.BreadcrumbItem
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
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
import su.kidoz.jetaprog.editor.navigation.SymbolVisibility
import su.kidoz.jetaprog.editor.navigation.UsageGroup
import su.kidoz.jetaprog.editor.navigation.UsageHighlight
import su.kidoz.jetaprog.editor.navigation.UsageInfo
import su.kidoz.jetaprog.editor.navigation.UsageKind

/**
 * Navigation service implementation backed by a local symbol index.
 *
 * This provides fast "Go to Symbol" functionality without requiring LSP,
 * using the local symbol index for instant results.
 *
 * Class and symbol searches merge the optional delegate (embedded servers, language
 * registry, LSP) with the workspace index, preferring delegate metadata for duplicate
 * locations. Other operations consult the delegate first and use the index as a fallback.
 */
public class IndexedNavigationService(
    private val symbolIndex: SymbolIndex,
    private val history: NavigationHistory = NavigationHistory(),
    private val lspDelegate: NavigationService? = null,
    private val fileContentProvider: FileContentProvider? = null,
    private val usageFiles: suspend (SearchScope) -> List<String> = { symbolIndex.getIndexedFiles() },
) : NavigationService {
    // ========================================================================
    // Symbol Search - Merge provider and workspace matches
    // ========================================================================

    override suspend fun searchClasses(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> {
        if (query.isBlank() || limit <= 0) return emptyList()
        val delegated = lspDelegate?.searchClasses(query, scope, limit).orEmpty()

        val classKinds =
            setOf(
                NavigationSymbolKind.CLASS,
                NavigationSymbolKind.INTERFACE,
                NavigationSymbolKind.ENUM,
                NavigationSymbolKind.STRUCT,
                NavigationSymbolKind.TRAIT,
            )

        return mergeSearchResults(delegated, searchSymbolsOfKinds(query, scope, limit, classKinds), limit)
    }

    override suspend fun searchFiles(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> {
        lspDelegate?.searchFiles(query, scope, limit)?.takeIf { it.isNotEmpty() }?.let { return it }

        // Fallback: match indexed file names. This used to match symbol names and hand
        // back their files, so a file name that was not also a symbol found nothing.
        val matcher = CamelHumpMatcher(query)
        return usageFiles(scope)
            .mapNotNull { path -> matcher.matchingScore(path.substringAfterLast('/'))?.let { score -> path to score } }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(limit)
            .map { (path, score) ->
                NavigationSearchResult(
                    target =
                        NavigationTarget(
                            name = path.substringAfterLast('/'),
                            qualifiedName = path,
                            kind = NavigationSymbolKind.FILE,
                            filePath = path,
                            position = TextPosition(0, 0),
                        ),
                    score = score,
                )
            }
    }

    override suspend fun searchSymbols(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> {
        if (query.isBlank() || limit <= 0) return emptyList()
        val delegated = lspDelegate?.searchSymbols(query, scope, limit).orEmpty()

        val matches = symbolIndex.findByPattern(query, scope, limit)
        val indexed =
            matches.map { match ->
                NavigationSearchResult(
                    target = match.symbol.toNavigationTarget(),
                    matchRanges = match.matchRanges.map { it.toMatchRange() },
                    score = match.score,
                )
            }
        return mergeSearchResults(delegated, indexed, limit)
    }

    override suspend fun searchEverywhere(
        query: String,
        limit: Int,
    ): Map<SearchCategory, List<NavigationSearchResult>> {
        val results = mutableMapOf<SearchCategory, List<NavigationSearchResult>>()

        // Classes
        results[SearchCategory.CLASSES] = searchClasses(query, SearchScope.PROJECT, limit)

        // Files
        results[SearchCategory.FILES] = searchFiles(query, SearchScope.PROJECT, limit)

        // All symbols
        results[SearchCategory.SYMBOLS] = searchSymbols(query, SearchScope.PROJECT, limit)

        // Actions and Text would need different sources
        results[SearchCategory.ACTIONS] = emptyList()
        results[SearchCategory.TEXT] = emptyList()

        return results
    }

    // ========================================================================
    // Definition Navigation - Delegates to LSP when available
    // ========================================================================

    override suspend fun getDefinition(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? {
        val targets = getDefinitions(filePath, position)
        return targets.firstOrNull()?.takeUnless { it.approximate && targets.size > 1 }
    }

    override suspend fun getDefinitions(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> {
        val targets = lspDelegate?.getDefinitions(filePath, position).orEmpty()
        if (targets.isNotEmpty()) return targets

        val content = fileContentProvider?.getContent(filePath)
        val offset = offsetAt(filePath, position, content) ?: return emptyList()
        val declaration = declarationAt(filePath, offset)
        if (declaration != null) return listOf(declaration.toNavigationTarget())

        val word = content?.wordAt(offset) ?: return emptyList()
        val candidates = symbolIndex.findByName(word).filter { it.name == word }
        // Preserve the choice of partial declarations and overloads without mixing in web symbols.
        if (filePath.endsWith(".cs", ignoreCase = true)) {
            return candidates
                .filter { it.filePath.endsWith(".cs", ignoreCase = true) }
                .sortedWith(compareBy<IndexedSymbol>({ it.filePath != filePath }, { it.filePath }, { it.offset }))
                .map { it.toNavigationTarget().copy(approximate = true) }
        }
        return listOfNotNull(closestDeclaration(candidates, filePath)?.toNavigationTarget()?.copy(approximate = true))
    }

    override suspend fun libraryDefinitions(
        document: LibraryDocument,
        position: TextPosition,
    ): List<NavigationTarget> = lspDelegate?.libraryDefinitions(document, position).orEmpty()

    override suspend fun recordLibraryNavigation(
        document: LibraryDocument,
        position: TextPosition,
    ) {
        history.record(document.displayPath, position, library = document)
    }

    override suspend fun getTypeDefinition(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? = lspDelegate?.getTypeDefinition(filePath, position)

    override suspend fun getImplementations(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> = lspDelegate?.getImplementations(filePath, position) ?: emptyList()

    override suspend fun getSuperSymbol(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? = lspDelegate?.getSuperSymbol(filePath, position)

    override suspend fun getSuperSymbols(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> = lspDelegate?.getSuperSymbols(filePath, position).orEmpty()

    override suspend fun getQuickInfo(
        filePath: String,
        position: TextPosition,
    ): QuickInfo? {
        // Try LSP first
        lspDelegate?.getQuickInfo(filePath, position)?.let { return it }

        // Fallback: Build basic info from index
        val offset = fileContentProvider?.getOffset(filePath, position) ?: return null
        val symbol = declarationAt(filePath, offset) ?: return null
        return QuickInfo(
            symbol = symbol.toNavigationTarget(),
            documentation = null,
            definitionPreview = null,
            signature = symbol.signature,
        )
    }

    // ========================================================================
    // Usage Search - Delegates to LSP
    // ========================================================================

    override suspend fun findUsages(
        filePath: String,
        position: TextPosition,
        scope: SearchScope,
    ): FindUsagesResult? {
        lspDelegate?.findUsages(filePath, position, scope)?.let { return it }

        // Fallback: whole-word occurrences across the indexed files. This used to list
        // every same-named declaration and call them usages.
        val provider = fileContentProvider ?: return null
        val source = provider.getContent(filePath)
        val offset = offsetAt(filePath, position, source) ?: return null
        val word = declarationAt(filePath, offset)?.name ?: source?.wordAt(offset) ?: return null
        if (word.isEmpty()) return null
        val csharp = filePath.endsWith(".cs", ignoreCase = true)
        val declarations =
            symbolIndex.findByName(word, scope).filter {
                it.name == word && (!csharp || it.filePath.endsWith(".cs", ignoreCase = true))
            }
        val declarationOffsets = declarations.map { it.filePath to it.offset }.toSet()
        val symbol =
            closestDeclaration(declarations, filePath)?.toNavigationTarget()
                ?: NavigationTarget(
                    name = word,
                    qualifiedName = word,
                    kind = NavigationSymbolKind.UNKNOWN,
                    filePath = filePath,
                    position = position,
                )
        val files =
            if (scope == SearchScope.FILE) {
                listOf(filePath)
            } else {
                listOf(filePath) + usageFiles(scope).filter { it != filePath }.sorted()
            }

        var remaining = MAX_FALLBACK_USAGES
        val groups = mutableListOf<UsageGroup>()
        for (path in files) {
            if (remaining <= 0) break
            if (csharp && !path.endsWith(".cs", ignoreCase = true)) continue
            val content = (if (path == filePath) source else provider.getContent(path)) ?: continue
            val usages = content.occurrences(path, word, declarationOffsets, remaining)
            remaining -= usages.size
            if (usages.isNotEmpty()) {
                groups += UsageGroup(filePath = path, fileName = path.substringAfterLast('/'), usages = usages)
            }
        }
        if (groups.isEmpty()) return null
        return FindUsagesResult(
            symbol = symbol,
            groups = groups,
            totalCount = groups.sumOf { it.usages.size },
            approximate = true,
            truncated = remaining == 0,
        )
    }

    override suspend fun getUsageHighlights(
        filePath: String,
        position: TextPosition,
    ): List<UsageHighlight> = lspDelegate?.getUsageHighlights(filePath, position) ?: emptyList()

    // ========================================================================
    // Structure Navigation - Uses local index with LSP fallback
    // ========================================================================

    override suspend fun getFileStructure(filePath: String): List<StructureItem> {
        // Try LSP for accurate structure
        lspDelegate?.getFileStructure(filePath)?.takeIf { it.isNotEmpty() }?.let { return it }

        // Fallback: Build structure from index
        val symbols = symbolIndex.getFileSymbols(filePath)
        return buildStructureTree(symbols)
    }

    override suspend fun getBreadcrumbs(
        filePath: String,
        position: TextPosition,
    ): List<BreadcrumbItem> {
        // Try LSP first
        lspDelegate?.getBreadcrumbs(filePath, position)?.takeIf { it.isNotEmpty() }?.let { return it }

        // Fallback: Build breadcrumbs from index
        val symbols = symbolIndex.getFileSymbols(filePath)
        val offset = fileContentProvider?.getOffset(filePath, position) ?: return emptyList()

        return buildBreadcrumbs(symbols, offset)
    }

    // ========================================================================
    // Hierarchy Navigation - Delegates to LSP
    // ========================================================================

    override suspend fun getCallHierarchy(
        filePath: String,
        position: TextPosition,
        incoming: Boolean,
    ): HierarchyNode? = lspDelegate?.getCallHierarchy(filePath, position, incoming)

    override suspend fun getTypeHierarchy(
        filePath: String,
        position: TextPosition,
    ): HierarchyNode? = lspDelegate?.getTypeHierarchy(filePath, position)

    // ========================================================================
    // History Navigation - Uses local history
    // ========================================================================

    override suspend fun getRecentFiles(limit: Int): List<NavigationHistoryEntry> {
        val filePaths = history.getRecentFiles(limit)
        return filePaths.map { path ->
            NavigationHistoryEntry(
                filePath = path,
                position = TextPosition(0, 0),
                timestamp = 0L,
            )
        }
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

    override suspend fun recordEdit(
        filePath: String,
        position: TextPosition,
        preview: String?,
    ) {
        history.recordEdit(filePath, position, preview)
    }

    // ========================================================================
    // Private Helpers
    // ========================================================================

    private fun mergeSearchResults(
        delegated: List<NavigationSearchResult>,
        indexed: List<NavigationSearchResult>,
        limit: Int,
    ): List<NavigationSearchResult> =
        (delegated + indexed)
            // Keep provider metadata even when the index gives the same location a higher score.
            .distinctBy { it.target.filePath to it.target.position }
            .sortedWith(
                compareByDescending<NavigationSearchResult> { it.score }
                    .thenBy { it.target.filePath }
                    .thenBy { it.target.position },
            ).take(limit)

    private suspend fun searchSymbolsOfKinds(
        query: String,
        scope: SearchScope,
        limit: Int,
        kinds: Set<NavigationSymbolKind>,
    ): List<NavigationSearchResult> {
        val matches = symbolIndex.findByPattern(query, scope, limit, kinds)
        return matches
            .map { match ->
                NavigationSearchResult(
                    target = match.symbol.toNavigationTarget(),
                    matchRanges = match.matchRanges.map { it.toMatchRange() },
                    score = match.score,
                )
            }
    }

    private suspend fun declarationAt(
        filePath: String,
        offset: Int,
    ): IndexedSymbol? =
        symbolIndex.getFileSymbols(filePath).findLast { symbol ->
            offset >= symbol.offset && offset < symbol.offset + symbol.nameLength
        }

    private fun offsetAt(
        filePath: String,
        position: TextPosition,
        content: String?,
    ): Int? {
        if (content == null) return fileContentProvider?.getOffset(filePath, position)
        var start = 0
        repeat(position.line) {
            start = content.indexOf('\n', start) + 1
            if (start == 0) return null
        }
        val end = content.lineEnd(start)
        return start + position.column.coerceIn(0, end - start)
    }

    private fun String.lineEnd(start: Int): Int = indexOf('\n', start).let { if (it < 0) length else it }

    private fun String.wordAt(offset: Int): String? {
        var start = offset
        var end = offset
        while (start > 0 && this[start - 1].isWordChar()) start--
        while (end < length && this[end].isWordChar()) end++
        return substring(start, end).takeIf { it.isNotEmpty() }
    }

    /** Advance line boundaries only up to accepted hits and stop at the result cap. */
    private fun String.occurrences(
        path: String,
        word: String,
        declarations: Set<Pair<String, Int>>,
        limit: Int,
    ): List<UsageInfo> {
        val usages = mutableListOf<UsageInfo>()
        var line = 0
        var start = 0
        var end = lineEnd(start)
        var from = 0
        var preview: String? = null
        while (usages.size < limit) {
            val hit = indexOf(word, from)
            if (hit < 0) break
            from = hit + word.length
            if (getOrNull(hit - 1)?.isWordChar() == true || getOrNull(from)?.isWordChar() == true) continue
            while (end < hit) {
                line++
                start = end + 1
                end = lineEnd(start)
                preview = null
            }
            val column = hit - start
            if (preview == null) preview = substring(start, end).trimEnd()
            usages +=
                UsageInfo(
                    target =
                        NavigationTarget(
                            word,
                            word,
                            NavigationSymbolKind.UNKNOWN,
                            path,
                            TextPosition(line, column),
                        ),
                    usageKind = if ((path to hit) in declarations) UsageKind.DEFINITION else UsageKind.UNKNOWN,
                    contextLine = preview,
                    lineNumber = line + 1,
                    columnRange = MatchRange(column, column + word.lastIndex),
                )
        }
        return usages
    }

    private fun Char.isWordChar(): Boolean = isLetterOrDigit() || this == '_'

    /**
     * Among same-named declarations, the one most likely meant from [filePath]:
     * same file, then same directory, then same file extension, then path order.
     */
    private fun closestDeclaration(
        candidates: List<IndexedSymbol>,
        filePath: String,
    ): IndexedSymbol? {
        val directory = filePath.substringBeforeLast('/', "")
        val extension = filePath.substringAfterLast('.', "")
        return candidates.minWithOrNull(
            compareBy<IndexedSymbol> { it.filePath != filePath }
                .thenBy { it.filePath.substringBeforeLast('/', "") != directory }
                .thenBy { it.filePath.substringAfterLast('.', "") != extension }
                .thenBy { it.filePath }
                .thenBy { it.offset },
        )
    }

    private fun buildStructureTree(symbols: List<IndexedSymbol>): List<StructureItem> {
        // Group symbols by container
        val topLevel = mutableListOf<StructureItem>()
        val containerSymbols = symbols.filter { it.kind.isContainer() }
        val memberSymbols = symbols.filter { !it.kind.isContainer() }

        for (container in containerSymbols) {
            val members =
                memberSymbols
                    .filter { it.containerName == container.name }
                    .map { it.toStructureItem(depth = 1) }

            topLevel.add(container.toStructureItem(depth = 0, children = members))
        }

        // Add top-level members without containers
        val usedMembers = topLevel.flatMap { it.children }.map { it.target.name }.toSet()
        for (member in memberSymbols) {
            if (member.containerName == null && member.name !in usedMembers) {
                topLevel.add(member.toStructureItem(depth = 0))
            }
        }

        return topLevel.sortedBy { it.target.position.line }
    }

    private fun buildBreadcrumbs(
        symbols: List<IndexedSymbol>,
        offset: Int,
    ): List<BreadcrumbItem> {
        val breadcrumbs = mutableListOf<BreadcrumbItem>()

        // Find containing symbols from outermost to innermost
        val containingSymbols =
            symbols
                .filter { symbol ->
                    offset >= symbol.offset
                }.sortedBy { it.offset }

        // Build path
        var currentContainer: String? = null
        for (symbol in containingSymbols) {
            if (symbol.kind.isContainer()) {
                breadcrumbs.add(
                    BreadcrumbItem(
                        name = symbol.name,
                        target = symbol.toNavigationTarget(),
                        kind = symbol.kind,
                    ),
                )
                currentContainer = symbol.name
            } else if (symbol.containerName == currentContainer) {
                breadcrumbs.add(
                    BreadcrumbItem(
                        name = symbol.name,
                        target = symbol.toNavigationTarget(),
                        kind = symbol.kind,
                    ),
                )
            }
        }

        return breadcrumbs
    }

    private fun NavigationSymbolKind.isContainer(): Boolean =
        this in
            setOf(
                NavigationSymbolKind.CLASS,
                NavigationSymbolKind.INTERFACE,
                NavigationSymbolKind.ENUM,
                NavigationSymbolKind.STRUCT,
                NavigationSymbolKind.OBJECT,
                NavigationSymbolKind.NAMESPACE,
                NavigationSymbolKind.MODULE,
                NavigationSymbolKind.TRAIT,
            )

    private fun IndexedSymbol.toStructureItem(
        depth: Int,
        children: List<StructureItem> = emptyList(),
    ): StructureItem =
        StructureItem(
            target = toNavigationTarget(),
            visibility = SymbolVisibility.PUBLIC,
            children = children,
            depth = depth,
        )

    private companion object {
        /** Cap on textual matches returned by the index-backed Find Usages fallback. */
        const val MAX_FALLBACK_USAGES = 500
    }
}

/**
 * Convert IndexedSymbol to NavigationTarget.
 */
public fun IndexedSymbol.toNavigationTarget(): NavigationTarget =
    NavigationTarget(
        name = name,
        qualifiedName = qualifiedName,
        kind = kind,
        filePath = filePath,
        position = TextPosition(line, column),
        containerName = containerName,
        detail = signature,
        languageId = languageId,
    )

/**
 * Convert IndexRange to MatchRange.
 */
private fun IndexRange.toMatchRange(): MatchRange = MatchRange(start, end - 1)

/**
 * Interface for getting file content and offset information.
 */
public interface FileContentProvider {
    /**
     * Get the byte offset for a position in a file.
     */
    public fun getOffset(
        filePath: String,
        position: TextPosition,
    ): Int?

    /**
     * Get the position for an offset in a file.
     */
    public fun getPosition(
        filePath: String,
        offset: Int,
    ): TextPosition?

    /**
     * Get file content.
     */
    public fun getContent(filePath: String): String?
}
