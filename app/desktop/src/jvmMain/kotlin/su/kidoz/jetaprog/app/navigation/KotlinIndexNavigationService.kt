package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.navigation.BreadcrumbItem
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.MatchRange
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
import su.kidoz.jetaprog.editor.search.FileTextMatches
import su.kidoz.jetaprog.editor.search.ProjectTextSearcher
import su.kidoz.jetaprog.editor.search.TextSearchMatcher
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.kotlin.KotlinNavigationProvider
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbol
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbolIndex
import su.kidoz.jetaprog.plugins.kotlin.SymbolKind
import su.kidoz.jetaprog.plugins.kotlin.Visibility
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinCrossFileDefinition
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinReference
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzer
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzerProvider
import java.io.File

/**
 * Navigation service that layers the regex-based [KotlinSymbolIndex] on top of a
 * delegate [NavigationService].
 *
 * The delegate (LSP-backed) service is always consulted first so that a real
 * language server takes precedence once one is registered. When the delegate
 * has no answer, this implementation falls back to the local Kotlin index:
 *
 * - Go to Class / Go to Symbol from the indexed declarations
 * - Go to Declaration via [KotlinNavigationProvider]
 * - File structure and breadcrumbs from the file's indexed symbols
 * - Find usages, resolved by binding when [semanticAnalyzer] is available and
 *   falling back to whole-word project text search otherwise
 *
 * Navigation history and file search are always served by the delegate.
 */
public class KotlinIndexNavigationService internal constructor(
    private val delegate: NavigationService,
    symbols: Lazy<KotlinSymbolIndex>,
    private val fileSystem: FileSystem,
    private val workspacePath: String,
    projectSearch: Lazy<ProjectTextSearcher>,
    private val semanticAnalyzer: KotlinSemanticAnalyzerProvider? = null,
    /** Text of a file as the editor currently holds it, or null when it is not open. */
    private val liveContent: (String) -> String? = { null },
    private val openPaths: () -> List<String> = { emptyList() },
    private val links: KotlinLinks? = null,
) : NavigationService {
    /** Creates a standalone navigation layer with its own on-demand usage search. */
    public constructor(
        delegate: NavigationService,
        symbolIndex: KotlinSymbolIndex,
        fileSystem: FileSystem,
        workspacePath: String,
        semanticAnalyzer: KotlinSemanticAnalyzer? = null,
        liveContent: (String) -> String? = { null },
    ) : this(
        delegate,
        lazyOf(symbolIndex),
        fileSystem,
        workspacePath,
        lazy { ProjectTextSearcher(fileSystem) },
        semanticAnalyzer,
        liveContent,
    )

    private val symbolIndex by symbols
    private val navigationProvider by lazy { KotlinNavigationProvider(symbolIndex) }
    private val textSearcher by projectSearch

    /** The editor's buffer when the file is open, so unsaved edits do not shift positions. */
    private suspend fun contentOf(filePath: String): String? =
        liveContent(filePath) ?: fileSystem.readText(filePath).getOrNull()

    // ========================================================================
    // Symbol Search
    // ========================================================================

    override suspend fun searchClasses(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> = delegate.searchClasses(query, scope, limit)

    override suspend fun searchFiles(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> = delegate.searchFiles(query, scope, limit)

    override suspend fun searchSymbols(
        query: String,
        scope: SearchScope,
        limit: Int,
    ): List<NavigationSearchResult> = delegate.searchSymbols(query, scope, limit)

    override suspend fun searchEverywhere(
        query: String,
        limit: Int,
    ): Map<SearchCategory, List<NavigationSearchResult>> =
        mapOf(
            SearchCategory.CLASSES to searchClasses(query, SearchScope.PROJECT, limit),
            SearchCategory.FILES to searchFiles(query, SearchScope.PROJECT, limit),
            SearchCategory.SYMBOLS to searchSymbols(query, SearchScope.PROJECT, limit),
        )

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
        val targets = delegate.getDefinitions(filePath, position)
        if (targets.isNotEmpty()) return targets.map { enrichWithIndexedSymbol(it) }
        if (!isKotlinFile(filePath)) return emptyList()

        val content = contentOf(filePath) ?: return emptyList()
        val location = navigationProvider.goToDefinition(filePath, position, content) ?: return emptyList()
        val symbol = symbolIndex.getSymbolAt(location.filePath, location.position)
        return listOf(
            symbol?.toNavigationTarget()
                ?: NavigationTarget(
                    name = File(location.filePath).name,
                    qualifiedName = location.filePath,
                    kind = NavigationSymbolKind.UNKNOWN,
                    filePath = location.filePath,
                    position = location.position,
                    languageId = KOTLIN_LANGUAGE_ID,
                ),
        )
    }

    override suspend fun libraryDefinitions(
        document: LibraryDocument,
        position: TextPosition,
    ): List<NavigationTarget> = delegate.libraryDefinitions(document, position)

    override suspend fun recordLibraryNavigation(
        document: LibraryDocument,
        position: TextPosition,
    ) {
        delegate.recordLibraryNavigation(document, position)
    }

    override suspend fun getTypeDefinition(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? = delegate.getTypeDefinition(filePath, position)

    override suspend fun getImplementations(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> =
        delegate.getImplementations(filePath, position).ifEmpty {
            kotlinHierarchy(filePath, position)
                ?.children
                .orEmpty()
                .filterNot { it.isSupertype }
                .map { it.target }
        }

    override suspend fun getSuperSymbol(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? = getSuperSymbols(filePath, position).singleOrNull()

    override suspend fun getSuperSymbols(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> =
        delegate.getSuperSymbols(filePath, position).ifEmpty {
            kotlinHierarchy(filePath, position)
                ?.children
                .orEmpty()
                .filter { it.isSupertype }
                .map { it.target }
        }

    override suspend fun getQuickInfo(
        filePath: String,
        position: TextPosition,
    ): QuickInfo? {
        delegate.getQuickInfo(filePath, position)?.let { return it }

        val target = getDefinition(filePath, position) ?: return null
        val definitionLine =
            if (target.library == null) {
                contentOf(target.filePath)?.lines()?.getOrNull(target.position.line)?.trim()
            } else {
                null
            }
        return QuickInfo(
            symbol = target,
            documentation = null,
            definitionPreview = definitionLine,
            signature = target.detail ?: target.qualifiedName,
        )
    }

    // ========================================================================
    // Usage Search
    // ========================================================================

    override suspend fun findUsages(
        filePath: String,
        position: TextPosition,
        scope: SearchScope,
    ): FindUsagesResult? {
        delegate.findUsages(filePath, position, scope)?.let { return it }
        if (!isKotlinFile(filePath)) return null

        val content = contentOf(filePath) ?: return null
        val identifier = identifierAt(content, position) ?: return null

        // Whole-word text search finds every file that mentions the name; it is
        // both the fallback result and the candidate set for semantic resolution.
        val query = TextSearchQuery(query = identifier, caseSensitive = true, wholeWord = true)
        val textMatches =
            when (scope) {
                SearchScope.FILE -> localUsages(listOf(filePath), query)
                SearchScope.OPEN_FILES -> localUsages((listOf(filePath) + openPaths()).distinct(), query)
                else -> textSearcher.search(workspacePath, query, MAX_USAGE_RESULTS, ::isKotlinFile, liveContent)
            }
        if (textMatches.isEmpty()) return null

        val symbol =
            getDefinition(filePath, position)
                ?: NavigationTarget(
                    name = identifier,
                    qualifiedName = identifier,
                    kind = NavigationSymbolKind.UNKNOWN,
                    filePath = filePath,
                    position = position,
                    languageId = KOTLIN_LANGUAGE_ID,
                )

        // The display cap cannot prove that the semantic context is complete.
        val resolved =
            if (textMatches.sumOf { it.matches.size } < MAX_USAGE_RESULTS) {
                semanticUsages(filePath, content, position, identifier, textMatches.map { it.filePath })
            } else {
                null
            }
        val groups = resolved ?: textUsages(identifier, textMatches)

        return FindUsagesResult(
            symbol = symbol,
            groups = groups,
            totalCount = groups.sumOf { it.usages.size },
            approximate = resolved == null,
            truncated = resolved == null && textMatches.sumOf { it.matches.size } >= MAX_USAGE_RESULTS,
        )
    }

    private suspend fun localUsages(
        paths: List<String>,
        query: TextSearchQuery,
    ): List<FileTextMatches> =
        buildList {
            var remaining = MAX_USAGE_RESULTS
            for (path in paths) {
                if (remaining == 0) break
                if (!isKotlinFile(path)) continue
                val source = contentOf(path) ?: continue
                val matches = TextSearchMatcher.matchesInText(source, query).take(remaining)
                if (matches.isNotEmpty()) add(FileTextMatches(path, matches))
                remaining -= matches.size
            }
        }

    /**
     * Resolves usages by binding, using [candidateFiles] (files that mention the
     * name) as the analysis context.
     *
     * Returns null — leaving the caller with the text-match result — when the
     * classpath has not resolved yet, analysis fails, or nothing resolves.
     * At most [MAX_SEMANTIC_CONTEXT_FILES] candidate files are analyzed; when
     * more mention the name, the remainder keep their text matches only via the
     * fallback path.
     */
    private suspend fun semanticUsages(
        filePath: String,
        content: String,
        position: TextPosition,
        identifier: String,
        candidateFiles: List<String>,
    ): List<UsageGroup>? {
        val context = candidateFiles.filter { it != filePath }.distinct()
        if (context.size > MAX_SEMANTIC_CONTEXT_FILES) return null
        // The analyzer loads context files from disk. Keep live matches if a sibling buffer differs.
        if (context.any { path ->
                val live = liveContent(path)
                live != null && live != fileSystem.readText(path).getOrNull()
            }
        ) {
            return null
        }
        val analyzer = semanticAnalyzer?.forFile(filePath) ?: return null

        val offset = position.toOffset(content)
        val references =
            withContext(Dispatchers.Default) {
                val analyze = {
                    runCatching { analyzer.references(content, offset, context, filePath) }.getOrNull()
                }
                if (links == null) analyze() else links.references(filePath, content, offset, context, analyze)
            }?.takeIf { it.isNotEmpty() } ?: return null

        return references
            .groupBy { it.filePath ?: filePath }
            .mapNotNull { (path, refs) ->
                val fileContent =
                    if (path == filePath) {
                        content
                    } else {
                        fileSystem.readText(path).getOrNull() ?: return@mapNotNull null
                    }
                val lines = fileContent.lines()
                UsageGroup(
                    filePath = path,
                    fileName = File(path).name,
                    usages =
                        refs
                            .map { reference ->
                                toUsageInfo(identifier, path, fileContent, lines, reference)
                            }.sortedBy { it.lineNumber },
                )
            }.sortedBy { it.filePath }
    }

    private fun toUsageInfo(
        identifier: String,
        path: String,
        content: String,
        lines: List<String>,
        reference: KotlinReference,
    ): UsageInfo {
        val start = offsetToPosition(content, reference.startOffset)
        val end = offsetToPosition(content, reference.endOffset)
        // Reference ranges are single-line; guard anyway so a multi-line range
        // highlights from its start rather than producing an inverted range.
        val endColumn = if (end.line == start.line) end.column - 1 else start.column
        return UsageInfo(
            target =
                NavigationTarget(
                    name = identifier,
                    qualifiedName = identifier,
                    kind = NavigationSymbolKind.UNKNOWN,
                    filePath = path,
                    position = start,
                    languageId = KOTLIN_LANGUAGE_ID,
                ),
            usageKind = if (reference.isDeclaration) UsageKind.DEFINITION else UsageKind.READ,
            contextLine = lines.getOrNull(start.line).orEmpty(),
            lineNumber = start.line + 1,
            columnRange = MatchRange(start.column, maxOf(start.column, endColumn)),
        )
    }

    /** Builds usage groups directly from whole-word text matches. */
    private fun textUsages(
        identifier: String,
        textMatches: List<FileTextMatches>,
    ): List<UsageGroup> =
        textMatches.map { file ->
            UsageGroup(
                filePath = file.filePath,
                fileName = File(file.filePath).name,
                usages =
                    file.matches.map { match ->
                        UsageInfo(
                            target =
                                NavigationTarget(
                                    name = identifier,
                                    qualifiedName = identifier,
                                    kind = NavigationSymbolKind.UNKNOWN,
                                    filePath = file.filePath,
                                    position = TextPosition(match.line, match.startColumn),
                                    languageId = KOTLIN_LANGUAGE_ID,
                                ),
                            usageKind = UsageKind.UNKNOWN,
                            contextLine = match.lineText,
                            lineNumber = match.line + 1,
                            columnRange = MatchRange(match.startColumn, match.endColumn - 1),
                        )
                    },
            )
        }

    override suspend fun getUsageHighlights(
        filePath: String,
        position: TextPosition,
    ): List<UsageHighlight> = delegate.getUsageHighlights(filePath, position)

    // ========================================================================
    // Structure Navigation
    // ========================================================================

    override suspend fun getFileStructure(filePath: String): List<StructureItem> {
        delegate.getFileStructure(filePath).takeIf { it.isNotEmpty() }?.let { return it }
        if (!isKotlinFile(filePath)) return emptyList()

        val symbols = navigationProvider.getFileOutline(filePath)
        val containers = symbols.filter { it.kind in CONTAINER_KINDS }
        val members = symbols.filterNot { it.kind in CONTAINER_KINDS }
        val containerNames = containers.map { it.name }.toSet()

        val topLevel =
            containers.map { container ->
                container.toStructureItem(
                    depth = 0,
                    children =
                        members
                            .filter { it.parent == container.name }
                            .map { it.toStructureItem(depth = 1) },
                )
            } +
                members
                    .filter { it.parent == null || it.parent !in containerNames }
                    .map { it.toStructureItem(depth = 0) }

        return topLevel.sortedBy { it.target.position.line }
    }

    override suspend fun getBreadcrumbs(
        filePath: String,
        position: TextPosition,
    ): List<BreadcrumbItem> {
        val delegateCrumbs = delegate.getBreadcrumbs(filePath, position)
        // The delegate always emits at least the file crumb; only symbol crumbs
        // beyond it mean a language server answered.
        if (delegateCrumbs.size > 1 || !isKotlinFile(filePath)) return delegateCrumbs

        val symbols = navigationProvider.getFileOutline(filePath)
        val container =
            symbols
                .filter { it.kind in CONTAINER_KINDS && it.range.start.line <= position.line }
                .maxByOrNull { it.range.start.line }
        val member =
            symbols
                .filter { it.kind !in CONTAINER_KINDS && it.range.start.line <= position.line }
                .filter { container == null || it.parent == container.name }
                .maxByOrNull { it.range.start.line }

        val symbolCrumbs =
            listOfNotNull(container, member).map { symbol ->
                BreadcrumbItem(
                    name = symbol.name,
                    target = symbol.toNavigationTarget(),
                    kind = symbol.kind.toNavigationSymbolKind(),
                )
            }
        return delegateCrumbs + symbolCrumbs
    }

    // ========================================================================
    // Hierarchy & History — served by the delegate
    // ========================================================================

    override suspend fun getCallHierarchy(
        filePath: String,
        position: TextPosition,
        incoming: Boolean,
    ): HierarchyNode? = delegate.getCallHierarchy(filePath, position, incoming)

    override suspend fun getTypeHierarchy(
        filePath: String,
        position: TextPosition,
    ): HierarchyNode? = delegate.getTypeHierarchy(filePath, position) ?: kotlinHierarchy(filePath, position)

    private suspend fun kotlinHierarchy(
        filePath: String,
        position: TextPosition,
    ): HierarchyNode? {
        if (!isKotlinFile(filePath)) return null
        val analyzer = semanticAnalyzer?.forFile(filePath) ?: return null
        val source = contentOf(filePath) ?: return null
        val name = identifierAt(source, position) ?: return null
        val query = TextSearchQuery(query = name, caseSensitive = true, wholeWord = true)
        // A parent need not mention its child. Retain the small source set while collecting name hits.
        // On larger projects, also consider files named after types referenced by the active source.
        val small = mutableSetOf<String>()
        val mentioned = mutableSetOf<String>()
        val identifiers = Regex("[\\p{L}_][\\p{L}\\p{N}_]*").findAll(source).map { it.value }.toSet()

        fun include(path: String): Boolean {
            if (!isKotlinFile(path)) return false
            if (path != filePath) {
                if (small.size <= MAX_SEMANTIC_CONTEXT_FILES) small.add(path)
                if (mentioned.size < MAX_SEMANTIC_CONTEXT_FILES && File(path).nameWithoutExtension in identifiers) {
                    mentioned.add(path)
                }
            }
            return true
        }
        val hits = textSearcher.search(workspacePath, query, MAX_USAGE_RESULTS, ::include, liveContent)
        if (hits.sumOf { it.matches.size } >= MAX_USAGE_RESULTS) return null
        val required = hits.map { it.filePath }.distinct() - filePath
        if (required.size > MAX_SEMANTIC_CONTEXT_FILES) return null
        val candidates = if (small.size <= MAX_SEMANTIC_CONTEXT_FILES) small else mentioned
        val context =
            (required + candidates).distinct().take(MAX_SEMANTIC_CONTEXT_FILES).filter {
                it in required || fileSystem.getInfo(it).getOrNull()?.size in 1L..1_000_000L
            }
        val texts = mutableMapOf(filePath to source)
        for (path in context) {
            val text = fileSystem.readText(path).getOrNull() ?: return null
            if (liveContent(path)?.let { it != text } == true) return null
            texts[path] = text
        }
        val result =
            withContext(Dispatchers.Default) {
                val offset = position.toOffset(source)
                val analyze = { analyzer.hierarchy(source, offset, context, filePath) }
                if (links == null) analyze() else links.hierarchy(filePath, source, offset, context, analyze)
            } ?: return null

        fun target(location: KotlinCrossFileDefinition): NavigationTarget? {
            val path = location.filePath ?: filePath
            val text = texts[path] ?: return null
            if (location.endOffset > text.length) return null
            val label = text.substring(location.startOffset, location.endOffset)
            val kind = if (result.isType) NavigationSymbolKind.CLASS else NavigationSymbolKind.METHOD
            return NavigationTarget(
                label,
                label,
                kind,
                path,
                offsetToPosition(text, location.startOffset),
                languageId = KOTLIN_LANGUAGE_ID,
            )
        }
        val root = target(result.root) ?: return null
        val supers = result.parents.mapNotNull(::target).map { HierarchyNode(it, canExpand = true, isSupertype = true) }
        val children = result.children.mapNotNull(::target).map { HierarchyNode(it, canExpand = true) }
        return HierarchyNode(root, supers + children, canExpand = supers.isNotEmpty() || children.isNotEmpty())
    }

    override suspend fun getRecentFiles(limit: Int): List<NavigationHistoryEntry> = delegate.getRecentFiles(limit)

    override suspend fun getRecentLocations(limit: Int): List<NavigationHistoryEntry> =
        delegate.getRecentLocations(limit)

    override suspend fun seedRecentFiles(paths: List<String>) {
        delegate.seedRecentFiles(paths)
    }

    override suspend fun recordNavigation(
        filePath: String,
        position: TextPosition,
        preview: String?,
    ) {
        delegate.recordNavigation(filePath, position, preview)
    }

    override suspend fun goBack(): NavigationHistoryEntry? = delegate.goBack()

    override suspend fun goForward(): NavigationHistoryEntry? = delegate.goForward()

    override suspend fun canGoBack(): Boolean = delegate.canGoBack()

    override suspend fun canGoForward(): Boolean = delegate.canGoForward()

    override suspend fun getLastEditLocation(): NavigationHistoryEntry? = delegate.getLastEditLocation()

    override suspend fun recordEdit(
        filePath: String,
        position: TextPosition,
        preview: String?,
    ) {
        delegate.recordEdit(filePath, position, preview)
    }

    // ========================================================================
    // Helpers
    // ========================================================================

    /**
     * An LSP definition carries only a location, so the adapter names the target
     * after its file. Recover the declaration's real name and kind from the
     * symbol index when it knows the symbol at that position.
     */
    private suspend fun enrichWithIndexedSymbol(target: NavigationTarget): NavigationTarget {
        if (!isKotlinFile(target.filePath)) return target
        return symbolIndex.getSymbolAt(target.filePath, target.position)?.toNavigationTarget() ?: target
    }

    private fun isKotlinFile(filePath: String): Boolean = filePath.endsWith(".kt") || filePath.endsWith(".kts")

    private fun identifierAt(
        content: String,
        position: TextPosition,
    ): String? {
        val line = content.lines().getOrNull(position.line) ?: return null
        if (position.column > line.length) return null

        var start = position.column.coerceAtMost(line.length)
        var end = start
        while (start > 0 && line[start - 1].isIdentifierChar()) start--
        while (end < line.length && line[end].isIdentifierChar()) end++
        return line.substring(start, end).takeIf { it.isNotEmpty() }
    }

    private fun Char.isIdentifierChar(): Boolean = isLetterOrDigit() || this == '_'

    private fun TextPosition.toOffset(text: String): Int {
        var offset = 0
        var currentLine = 0
        while (currentLine < line && offset < text.length) {
            when (text[offset]) {
                '\r' -> {
                    offset++
                    if (offset < text.length && text[offset] == '\n') offset++
                    currentLine++
                }

                '\n' -> {
                    offset++
                    currentLine++
                }

                else -> {
                    offset++
                }
            }
        }
        if (currentLine < line) return text.length
        var lineEnd = offset
        while (lineEnd < text.length && text[lineEnd] != '\r' && text[lineEnd] != '\n') lineEnd++
        return (offset + column).coerceIn(offset, lineEnd)
    }

    private fun offsetToPosition(
        text: String,
        offset: Int,
    ): TextPosition {
        val safe = offset.coerceIn(0, text.length)
        val prefix = text.substring(0, safe)
        val line = prefix.count { it == '\n' }
        val column = safe - (prefix.lastIndexOf('\n') + 1)
        return TextPosition(line, column)
    }

    private fun KotlinSymbol.toStructureItem(
        depth: Int,
        children: List<StructureItem> = emptyList(),
    ): StructureItem =
        StructureItem(
            target = toNavigationTarget(),
            visibility = visibility.toSymbolVisibility(),
            children = children,
            depth = depth,
        )

    private fun KotlinSymbol.toNavigationTarget(): NavigationTarget =
        NavigationTarget(
            name = name,
            qualifiedName = fqName,
            kind = kind.toNavigationSymbolKind(),
            filePath = filePath,
            position = nameRange.start,
            endPosition = nameRange.end,
            containerName = parent,
            detail = signature,
            languageId = KOTLIN_LANGUAGE_ID,
        )

    private fun SymbolKind.toNavigationSymbolKind(): NavigationSymbolKind =
        when (this) {
            SymbolKind.CLASS -> NavigationSymbolKind.CLASS
            SymbolKind.INTERFACE -> NavigationSymbolKind.INTERFACE
            SymbolKind.OBJECT, SymbolKind.COMPANION_OBJECT -> NavigationSymbolKind.OBJECT
            SymbolKind.ENUM -> NavigationSymbolKind.ENUM
            SymbolKind.ENUM_ENTRY -> NavigationSymbolKind.ENUM_MEMBER
            SymbolKind.ANNOTATION -> NavigationSymbolKind.ANNOTATION
            SymbolKind.FUNCTION -> NavigationSymbolKind.FUNCTION
            SymbolKind.PROPERTY -> NavigationSymbolKind.PROPERTY
            SymbolKind.PARAMETER -> NavigationSymbolKind.PARAMETER
            SymbolKind.TYPE_PARAMETER -> NavigationSymbolKind.TYPE_PARAMETER
            SymbolKind.CONSTRUCTOR -> NavigationSymbolKind.CONSTRUCTOR
            SymbolKind.FILE -> NavigationSymbolKind.FILE
        }

    private fun Visibility.toSymbolVisibility(): SymbolVisibility =
        when (this) {
            Visibility.PUBLIC -> SymbolVisibility.PUBLIC
            Visibility.PRIVATE -> SymbolVisibility.PRIVATE
            Visibility.PROTECTED -> SymbolVisibility.PROTECTED
            Visibility.INTERNAL -> SymbolVisibility.INTERNAL
        }

    private companion object {
        const val KOTLIN_LANGUAGE_ID = "kotlin"
        const val MAX_USAGE_RESULTS = 500

        /**
         * Cap on files analyzed together for semantic find-usages. Beyond this,
         * resolution is skipped in favour of the text-match result rather than
         * silently reporting usages from a truncated slice of the project.
         */
        const val MAX_SEMANTIC_CONTEXT_FILES = 24

        val CONTAINER_KINDS =
            setOf(
                SymbolKind.CLASS,
                SymbolKind.INTERFACE,
                SymbolKind.OBJECT,
                SymbolKind.ENUM,
                SymbolKind.ANNOTATION,
                SymbolKind.COMPANION_OBJECT,
            )
    }
}
