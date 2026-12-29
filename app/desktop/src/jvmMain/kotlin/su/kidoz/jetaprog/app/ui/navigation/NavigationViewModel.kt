package su.kidoz.jetaprog.app.ui.navigation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.MatchRange
import su.kidoz.jetaprog.editor.navigation.NavigationHistoryEntry
import su.kidoz.jetaprog.editor.navigation.NavigationSearchResult
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.StructureItem
import su.kidoz.jetaprog.editor.navigation.UsageGroup
import su.kidoz.jetaprog.editor.navigation.UsageHighlight
import su.kidoz.jetaprog.editor.navigation.UsageInfo
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.editor.state.CaretScroll
import java.util.concurrent.atomic.AtomicInteger

/**
 * ViewModel for navigation features.
 */
public class NavigationViewModel(
    private val navigationService: NavigationService? = null,
) {
    private val _state = MutableStateFlow(NavigationState())
    public val state: StateFlow<NavigationState> = _state.asStateFlow()

    private val _effects = Channel<NavigationEffect>(Channel.BUFFERED)
    public val effects: kotlinx.coroutines.flow.Flow<NavigationEffect> = _effects.receiveAsFlow()

    private var searchGeneration = 0
    private val lookupGeneration = AtomicInteger()

    /**
     * Process a navigation intent.
     */
    public suspend fun processIntent(intent: NavigationIntent) {
        if ((intent is NavigationIntent.GoToSuper && intent.filePath.isBlank()) ||
            (intent is NavigationIntent.ShowHierarchy && intent.filePath.isBlank())
        ) {
            _effects.send(NavigationEffect.ShowNotification("Open a source file first."))
            return
        }
        when (intent) {
            is NavigationIntent.ShowSearchPopup -> {
                showSearchPopup(intent.mode)
            }

            NavigationIntent.ExpandResults -> {
                expandResults()
            }

            is NavigationIntent.HideSearchPopup -> {
                hideSearchPopup()
            }

            is NavigationIntent.Search -> {
                search(intent.query)
            }

            is NavigationIntent.ChangeSearchMode -> {
                changeSearchMode(intent.mode)
            }

            is NavigationIntent.SelectSearchResult -> {
                selectSearchResult(intent.result)
            }

            is NavigationIntent.ShowFileStructure -> {
                showFileStructure(intent.fileName, intent.filePath)
            }

            is NavigationIntent.HideFileStructure -> {
                hideFileStructure()
            }

            is NavigationIntent.SelectStructureItem -> {
                selectStructureItem(intent.item)
            }

            is NavigationIntent.ShowQuickDefinition -> {
                showQuickDefinition(
                    intent.filePath,
                    intent.line,
                    intent.column,
                )
            }

            is NavigationIntent.HideQuickDefinition -> {
                hideQuickDefinition()
            }

            is NavigationIntent.NavigateToDefinition -> {
                navigateToDefinition()
            }

            is NavigationIntent.ShowUsages -> {
                showUsages(intent.filePath, intent.line, intent.column)
            }

            is NavigationIntent.ShowUsagesResult -> {
                showUsagesResult(intent.result, UsagesPopupMode.USAGES)
            }

            is NavigationIntent.HideUsages -> {
                hideUsages()
            }

            is NavigationIntent.SelectUsage -> {
                selectUsage(intent.usage)
            }

            is NavigationIntent.GoToDeclaration -> {
                goToDeclaration(intent)
            }

            is NavigationIntent.GoToSuper -> {
                goToSuper(intent)
            }

            is NavigationIntent.ShowHierarchy -> {
                showHierarchy(intent.filePath, intent.position, intent.mode)
            }

            NavigationIntent.ShowImpact -> {
                showImpact()
            }

            NavigationIntent.ShowModules -> {
                val page = state.value.hierarchy ?: return
                val path = page.root?.target?.filePath ?: page.sourcePath
                showHierarchy(path, TextPosition(0, 0), HierarchyMode.DEPENDENTS, page)
            }

            is NavigationIntent.ExploreHierarchy -> {
                val page = state.value.hierarchy ?: return
                val child =
                    page.impact?.firstOrNull { it.node.target === intent.target }?.node
                        ?: page.root?.children?.firstOrNull { it.target === intent.target }
                showHierarchy(intent.target.filePath, intent.target.position, page.mode, page, child)
            }

            NavigationIntent.ToggleCallDirection -> {
                val page = state.value.hierarchy ?: return
                val root = page.root?.target ?: return
                val mode =
                    when (page.mode) {
                        HierarchyMode.CALLERS -> HierarchyMode.CALLEES
                        HierarchyMode.CALLEES -> HierarchyMode.CALLERS
                        HierarchyMode.IMPORTS -> HierarchyMode.DEPENDENTS
                        HierarchyMode.DEPENDENTS -> HierarchyMode.IMPORTS
                        HierarchyMode.TYPES -> return
                    }
                showHierarchy(root.filePath, root.position, mode, page.previous, page.root)
            }

            NavigationIntent.HierarchyBack -> {
                closeHierarchy(state.value.hierarchy?.previous)
            }

            NavigationIntent.HideHierarchy -> {
                closeHierarchy()
            }

            is NavigationIntent.OpenHierarchyTarget -> {
                closeHierarchy()
                val target = intent.target
                navigateTo(target.filePath, target.position.line, target.position.column)
            }

            is NavigationIntent.HighlightUsages -> {
                highlightUsages(intent.filePath, intent.line, intent.column)
            }

            is NavigationIntent.StepHighlightedUsage -> {
                stepHighlightedUsage(intent.forward, intent.caretLine, intent.caretColumn)
            }

            NavigationIntent.ClearUsageHighlights -> {
                clearUsageHighlights()
            }

            is NavigationIntent.GoToTypeDeclaration -> {
                goToTypeDeclaration(intent.filePath, intent.line, intent.column)
            }

            is NavigationIntent.GoToImplementation -> {
                goToImplementation(intent.filePath, intent.line, intent.column)
            }

            is NavigationIntent.GoToNextMethod -> {
                goToMethod(intent.filePath, intent.line, forward = true)
            }

            is NavigationIntent.GoToPreviousMethod -> {
                goToMethod(intent.filePath, intent.line, forward = false)
            }

            is NavigationIntent.ShowRecentFiles -> {
                showRecentFiles()
            }

            is NavigationIntent.ShowRecentLocations -> {
                showRecentLocations()
            }

            is NavigationIntent.HideRecentFiles -> {
                hideRecentFiles()
            }

            is NavigationIntent.SelectRecentFile -> {
                selectRecentFile(intent.entry)
            }

            is NavigationIntent.UpdateBreadcrumbs -> {
                updateBreadcrumbs(
                    intent.filePath,
                    intent.line,
                    intent.column,
                )
            }

            is NavigationIntent.NavigateToBreadcrumb -> {
                navigateToBreadcrumb(intent.item)
            }

            is NavigationIntent.RefreshHistory -> {
                refreshHistoryState()
            }

            is NavigationIntent.GoBack -> {
                goBack()
            }

            is NavigationIntent.GoForward -> {
                goForward()
            }

            is NavigationIntent.GoToLastEditLocation -> {
                goToLastEditLocation()
            }
        }
    }

    // Search popup
    private suspend fun showSearchPopup(mode: SearchMode) {
        searchGeneration++
        _state.update {
            it.copy(
                isSearchPopupVisible = true,
                searchMode = mode,
                searchResults = emptyList(),
                searchTabsVisible = mode == SearchMode.ALL || mode == SearchMode.WORKSPACE,
                searchQuery = if (mode == SearchMode.WORKSPACE) "" else it.searchQuery,
                isSearching = false,
                canShowMoreResults = false,
                resultsLimit = RESULTS_PAGE,
            )
        }
        // The last query is preserved between invocations; re-run it for this mode.
        if (_state.value.searchQuery.isNotBlank()) {
            search(_state.value.searchQuery)
        }
    }

    private fun hideSearchPopup() {
        searchGeneration++
        _state.update {
            it.copy(
                isSearchPopupVisible = false,
                isSearching = false,
                canShowMoreResults = false,
                resultsLimit = RESULTS_PAGE,
                searchResults = emptyList(),
            )
        }
    }

    private suspend fun search(
        query: String,
        expand: Boolean = false,
    ) {
        val generation = ++searchGeneration
        val mode = _state.value.searchMode
        val limit = if (expand) _state.value.resultsLimit + RESULTS_PAGE else RESULTS_PAGE
        // Workspace file inventories belong to all open windows and load only while the popup is composed.
        val workspace = mode == SearchMode.WORKSPACE
        _state.update {
            it.copy(
                searchQuery = query,
                isSearching = !workspace && query.isNotBlank(),
                searchResults = if (expand) it.searchResults else emptyList(),
                canShowMoreResults = !workspace && expand,
                resultsLimit = limit,
            )
        }
        if (query.isBlank() || workspace) return
        if (!expand) delay(SEARCH_DEBOUNCE_MS)
        if (generation != searchGeneration) return

        // Fetch one extra per category. A full page need not have another result.
        val pages =
            withContext(Dispatchers.Default) {
                val service = navigationService ?: return@withContext emptyList()
                when (mode) {
                    SearchMode.ALL -> service.searchEverywhere(query, limit + 1).values.toList()
                    SearchMode.CLASSES -> listOf(service.searchClasses(query, limit = limit + 1))
                    SearchMode.WORKSPACE -> emptyList()
                    SearchMode.FILES -> listOf(service.searchFiles(query, limit = limit + 1))
                    SearchMode.SYMBOLS -> listOf(service.searchSymbols(query, limit = limit + 1))
                }
            }
        if (generation != searchGeneration) return
        _state.update {
            it.copy(
                searchResults = pages.flatMap { page -> page.take(limit) },
                isSearching = false,
                canShowMoreResults = pages.any { page -> page.size > limit },
            )
        }
    }

    private suspend fun expandResults() {
        val state = _state.value
        if ((state.searchMode == SearchMode.WORKSPACE || state.canShowMoreResults) && !state.isSearching) {
            search(state.searchQuery, expand = true)
        }
    }

    private suspend fun changeSearchMode(mode: SearchMode) {
        _state.update { it.copy(searchMode = mode) }
        // Results from the previous mode are stale the moment the tab changes.
        search(_state.value.searchQuery)
    }

    private suspend fun selectSearchResult(result: NavigationSearchResult) {
        hideSearchPopup()
        navigateTo(
            result.target.filePath,
            result.target.position.line,
            result.target.position.column,
            fileOnly = result.target.kind == NavigationSymbolKind.FILE,
        )
    }

    // File structure
    private suspend fun showFileStructure(
        fileName: String,
        filePath: String,
    ) {
        val items = navigationService?.getFileStructure(filePath) ?: emptyList()
        _state.update {
            it.copy(
                isFileStructureVisible = true,
                fileStructureFileName = fileName,
                fileStructureItems = items,
            )
        }
    }

    private fun hideFileStructure() {
        _state.update {
            it.copy(
                isFileStructureVisible = false,
                fileStructureItems = emptyList(),
            )
        }
    }

    private suspend fun selectStructureItem(item: StructureItem) {
        hideFileStructure()
        navigateTo(
            item.target.filePath,
            item.target.position.line,
            item.target.position.column,
        )
    }

    // Quick definition
    private suspend fun showQuickDefinition(
        filePath: String,
        line: Int,
        column: Int,
    ) {
        val info = navigationService?.getQuickInfo(filePath, TextPosition(line, column))
        if (info != null) {
            _state.update {
                it.copy(
                    isQuickDefinitionVisible = true,
                    quickInfo = info,
                )
            }
        } else {
            _effects.send(NavigationEffect.ShowNotification("No definition found"))
        }
    }

    private fun hideQuickDefinition() {
        _state.update {
            it.copy(
                isQuickDefinitionVisible = false,
                quickInfo = null,
            )
        }
    }

    private suspend fun navigateToDefinition() {
        val info = _state.value.quickInfo
        if (info != null) {
            hideQuickDefinition()
            navigateTo(
                info.symbol.filePath,
                info.symbol.position.line,
                info.symbol.position.column,
                library = info.symbol.library,
            )
        }
    }

    // Usages
    private suspend fun showUsages(
        filePath: String,
        line: Int,
        column: Int,
    ) {
        val generation = lookupGeneration.incrementAndGet()
        val result =
            withContext(Dispatchers.Default) {
                navigationService?.findUsages(filePath, TextPosition(line, column))
            }
        if (generation != lookupGeneration.get()) return
        if (result != null && result.totalCount > 0) {
            showUsagesResult(result, UsagesPopupMode.USAGES)
        } else {
            _effects.send(NavigationEffect.ShowNotification("No usages found"))
        }
    }

    private fun showUsagesResult(
        result: FindUsagesResult,
        mode: UsagesPopupMode,
    ) {
        _state.update {
            it.copy(
                isUsagesPopupVisible = true,
                usagesResult = result,
                usagesPopupMode = mode,
            )
        }
    }

    private fun hideUsages() {
        lookupGeneration.incrementAndGet()
        _state.update {
            it.copy(
                isUsagesPopupVisible = false,
                usagesResult = null,
            )
        }
    }

    private suspend fun selectUsage(usage: UsageInfo) {
        hideUsages()
        navigateTo(
            usage.target.filePath,
            usage.target.position.line,
            usage.target.position.column,
            library = usage.target.library,
        )
    }

    // Recent files
    private suspend fun showRecentFiles() {
        val files = navigationService?.getRecentFiles() ?: emptyList()
        if (files.isEmpty()) {
            _effects.send(NavigationEffect.ShowNotification("No recent files"))
            return
        }
        _state.update {
            it.copy(
                isRecentFilesVisible = true,
                recentFiles = files,
                showingRecentLocations = false,
            )
        }
    }

    private suspend fun showRecentLocations() {
        val locations = navigationService?.getRecentLocations() ?: emptyList()
        if (locations.isEmpty()) {
            _effects.send(NavigationEffect.ShowNotification("No recent locations"))
            return
        }
        _state.update {
            it.copy(
                isRecentFilesVisible = true,
                recentFiles = locations,
                showingRecentLocations = true,
            )
        }
    }

    private fun hideRecentFiles() {
        _state.update {
            it.copy(
                isRecentFilesVisible = false,
                recentFiles = emptyList(),
            )
        }
    }

    private suspend fun selectRecentFile(entry: NavigationHistoryEntry) {
        val fileOnly = !_state.value.showingRecentLocations
        hideRecentFiles()
        navigateTo(
            entry.filePath,
            entry.position.line,
            entry.position.column,
            fileOnly = fileOnly,
            library = entry.library,
        )
    }

    // Go to declaration
    private suspend fun goToDeclaration(intent: NavigationIntent.GoToDeclaration) {
        val generation = lookupGeneration.incrementAndGet()
        val targets =
            try {
                withContext(Dispatchers.Default) {
                    val position = TextPosition(intent.line, intent.column)
                    val library = intent.library
                    if (library == null) {
                        navigationService?.getDefinitions(intent.filePath, position).orEmpty()
                    } else {
                        navigationService?.libraryDefinitions(library, position).orEmpty()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == lookupGeneration.get()) {
                    _effects.send(NavigationEffect.ShowError(error.message ?: "Could not load declaration"))
                }
                return
            }
        if (generation != lookupGeneration.get()) return
        when (targets.size) {
            0 -> {
                _effects.send(NavigationEffect.ShowNotification("No declaration found"))
            }

            1 -> {
                targets.single().let {
                    navigateTo(it.filePath, it.position.line, it.position.column, library = it.library)
                }
            }

            // Several candidates: let the user pick from the usages popup.
            else -> {
                showUsagesResult(targets.toUsagesResult(), UsagesPopupMode.DECLARATION_CHOOSER)
            }
        }
    }

    private suspend fun goToSuper(intent: NavigationIntent.GoToSuper) {
        val generation = lookupGeneration.incrementAndGet()
        val targets =
            try {
                withContext(Dispatchers.Default) {
                    navigationService?.getSuperSymbols(intent.filePath, intent.position).orEmpty()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == lookupGeneration.get()) {
                    _effects.send(NavigationEffect.ShowError(error.message ?: "Could not load super declarations"))
                }
                return
            }
        if (generation != lookupGeneration.get()) return
        when (targets.size) {
            0 -> _effects.send(NavigationEffect.ShowNotification("No super declaration found"))
            1 -> targets.single().let { navigateTo(it.filePath, it.position.line, it.position.column) }
            else -> showUsagesResult(targets.toUsagesResult(), UsagesPopupMode.SUPER_CHOOSER)
        }
    }

    private fun closeHierarchy(previous: HierarchyPage? = null) {
        lookupGeneration.incrementAndGet()
        _state.update { it.copy(hierarchy = previous) }
    }

    private suspend fun showImpact() {
        val page = state.value.hierarchy ?: return
        val service = navigationService ?: return
        if (page.root == null || page.root.chooseRoot || page.impact != null) return
        val generation = lookupGeneration.incrementAndGet()
        val loading = HierarchyPage(page.mode, previous = page, message = "Tracing relationships…")
        _state.update { it.copy(hierarchy = loading) }
        val result =
            try {
                withContext(Dispatchers.Default) { service.impact(page) { generation == lookupGeneration.get() } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                loading.copy(message = error.message ?: "Could not trace relationships")
            }
        _state.update { if (generation == lookupGeneration.get()) it.copy(hierarchy = result) else it }
    }

    private suspend fun showHierarchy(
        path: String,
        position: TextPosition,
        mode: HierarchyMode,
        previous: HierarchyPage? = null,
        selected: HierarchyNode? = null,
    ) {
        val generation = lookupGeneration.incrementAndGet()
        val page = HierarchyPage(mode, previous = previous, sourcePath = path)
        _state.update { it.copy(hierarchy = page) }
        val result =
            try {
                val root =
                    withContext(Dispatchers.Default) {
                        val target =
                            selected?.target ?: NavigationTarget("", "", NavigationSymbolKind.UNKNOWN, path, position)
                        navigationService?.expandHierarchy(target, mode, selected)
                    }
                if (root == null) {
                    page.copy(message = "No hierarchy available for this symbol.")
                } else {
                    page.copy(root = root)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                page.copy(message = error.message ?: "Could not load hierarchy")
            }
        _state.update {
            if (generation == lookupGeneration.get() && it.hierarchy == page) it.copy(hierarchy = result) else it
        }
    }

    // Highlighted usages
    private suspend fun highlightUsages(
        filePath: String,
        line: Int,
        column: Int,
    ) {
        val highlights =
            navigationService
                ?.getUsageHighlights(filePath, TextPosition(line, column))
                .orEmpty()
                .sortedWith(compareBy({ it.startLine }, { it.startColumn }))
        // A new request replaces what was highlighted before, with nothing when it finds no usage.
        clearUsageHighlights()
        if (highlights.isEmpty()) {
            _effects.send(NavigationEffect.ShowNotification("No usages found"))
            return
        }
        _state.update {
            it.copy(
                usageHighlights = highlights,
                usageHighlightsFile = filePath,
                currentUsageHighlightIndex = -1,
            )
        }
    }

    /**
     * Selects the usage after (or before) the caret, wrapping around the file. Stepping back
     * counts from the caret, which sits at the end of the usage selected last, so that usage
     * does not count as one before it.
     */
    private fun stepHighlightedUsage(
        forward: Boolean,
        caretLine: Int,
        caretColumn: Int,
    ) {
        val highlights = _state.value.usageHighlights
        if (highlights.isEmpty()) return
        val caret = TextPosition(caretLine, caretColumn)
        // Forward takes the first usage that starts after the caret, backward the last one that
        // ends before it; each wraps around when the caret is past its last candidate.
        val index =
            if (forward) {
                val next = highlights.indexOfFirst { caret < it.start }
                if (next >= 0) next else 0
            } else {
                val previous = highlights.indexOfLast { it.end < caret }
                if (previous >= 0) previous else highlights.lastIndex
            }
        _state.update {
            it.copy(currentUsageHighlightIndex = index, usageHighlightStepVersion = it.usageHighlightStepVersion + 1)
        }
    }

    private fun clearUsageHighlights() {
        _state.update {
            it.copy(
                usageHighlights = emptyList(),
                usageHighlightsFile = null,
                currentUsageHighlightIndex = -1,
            )
        }
    }

    private suspend fun goToTypeDeclaration(
        filePath: String,
        line: Int,
        column: Int,
    ) {
        val target = navigationService?.getTypeDefinition(filePath, TextPosition(line, column))
        if (target != null) {
            navigateTo(target.filePath, target.position.line, target.position.column)
        } else {
            _effects.send(NavigationEffect.ShowNotification("No type declaration found"))
        }
    }

    private suspend fun goToImplementation(
        filePath: String,
        line: Int,
        column: Int,
    ) {
        val targets = navigationService?.getImplementations(filePath, TextPosition(line, column)).orEmpty()
        when (targets.size) {
            0 -> _effects.send(NavigationEffect.ShowNotification("No implementations found"))

            1 -> targets.single().let { navigateTo(it.filePath, it.position.line, it.position.column) }

            // Several candidates: let the user pick from the usages popup.
            else -> showUsagesResult(targets.toUsagesResult(), UsagesPopupMode.IMPLEMENTATION_CHOOSER)
        }
    }

    private fun List<NavigationTarget>.toUsagesResult(): FindUsagesResult =
        FindUsagesResult(
            symbol = first(),
            groups =
                groupBy { it.filePath }.map { (path, targets) ->
                    UsageGroup(
                        filePath = path,
                        fileName = path.substringAfterLast('/'),
                        usages =
                            targets.map { target ->
                                UsageInfo(
                                    target = target,
                                    usageKind = UsageKind.DEFINITION,
                                    contextLine = target.detail ?: target.name,
                                    lineNumber = target.position.line + 1,
                                    columnRange =
                                        MatchRange(
                                            target.position.column,
                                            target.position.column + target.name.length - 1,
                                        ),
                                )
                            },
                    )
                },
            totalCount = size,
        )

    /**
     * Moves to the next (or previous) function or method in the file, taken from its
     * structure so every language with structure support gets Alt+Down / Alt+Up.
     */
    private suspend fun goToMethod(
        filePath: String,
        line: Int,
        forward: Boolean,
    ) {
        val methods =
            navigationService
                ?.getFileStructure(filePath)
                .orEmpty()
                .flattenStructure()
                .map { it.target }
                .filter { it.kind in METHOD_KINDS }
                .sortedWith(compareBy({ it.position.line }, { it.position.column }))
        val target =
            if (forward) {
                methods.firstOrNull { it.position.line > line }
            } else {
                methods.lastOrNull { it.position.line < line }
            }
        if (target == null) {
            _effects.send(NavigationEffect.ShowNotification(if (forward) "No next method" else "No previous method"))
            return
        }
        // As Alt+Down / Alt+Up in IntelliJ IDEA, the step is placed in the direction it takes.
        navigateTo(
            target.filePath,
            target.position.line,
            target.position.column,
            scroll = if (forward) CaretScroll.Forward else CaretScroll.Backward,
        )
    }

    private fun List<StructureItem>.flattenStructure(): List<StructureItem> =
        flatMap { listOf(it) + it.children.flattenStructure() }

    private val UsageHighlight.start: TextPosition
        get() = TextPosition(startLine, startColumn)

    private val UsageHighlight.end: TextPosition
        get() = TextPosition(endLine, endColumn)

    // Breadcrumbs
    private suspend fun updateBreadcrumbs(
        filePath: String,
        line: Int,
        column: Int,
    ) {
        val items = navigationService?.getBreadcrumbs(filePath, TextPosition(line, column)) ?: emptyList()
        _state.update { it.copy(breadcrumbs = items) }
    }

    private suspend fun navigateToBreadcrumb(item: su.kidoz.jetaprog.editor.navigation.BreadcrumbItem) {
        navigateTo(
            item.target.filePath,
            item.target.position.line,
            item.target.position.column,
        )
    }

    // History navigation
    private suspend fun goBack() {
        val entry = navigationService?.goBack()
        if (entry != null) {
            navigateTo(
                entry.filePath,
                entry.position.line,
                entry.position.column,
                fromHistory = true,
                library = entry.library,
            )
        }
        refreshHistoryState()
    }

    private suspend fun goForward() {
        val entry = navigationService?.goForward()
        if (entry != null) {
            navigateTo(
                entry.filePath,
                entry.position.line,
                entry.position.column,
                fromHistory = true,
                library = entry.library,
            )
        }
        refreshHistoryState()
    }

    private suspend fun refreshHistoryState() {
        val service = navigationService ?: return
        val canGoBack = service.canGoBack()
        val canGoForward = service.canGoForward()
        _state.update { it.copy(canGoBack = canGoBack, canGoForward = canGoForward) }
    }

    private suspend fun goToLastEditLocation() {
        val entry = navigationService?.getLastEditLocation()
        if (entry != null) {
            navigateTo(entry.filePath, entry.position.line, entry.position.column)
        } else {
            _effects.send(NavigationEffect.ShowNotification("No edit history"))
        }
    }

    // Helper
    private suspend fun navigateTo(
        filePath: String,
        line: Int,
        column: Int,
        scroll: CaretScroll = CaretScroll.Center,
        fromHistory: Boolean = false,
        fileOnly: Boolean = false,
        library: LibraryDocument? = null,
    ) {
        _effects.send(NavigationEffect.NavigateTo(filePath, line, column, scroll, fromHistory, fileOnly, library))
    }

    private companion object {
        /** Structure kinds Alt+Down / Alt+Up step through. */
        val METHOD_KINDS =
            setOf(NavigationSymbolKind.FUNCTION, NavigationSymbolKind.METHOD, NavigationSymbolKind.CONSTRUCTOR)

        /** Keystroke debounce before a search runs; a newer keystroke supersedes it. */
        const val SEARCH_DEBOUNCE_MS = 120L

        /** Results added per "Show more" expansion. */
        const val RESULTS_PAGE = 30
    }

    /**
     * Dismiss all popups.
     */
    public fun dismissAll() {
        searchGeneration++
        lookupGeneration.incrementAndGet()
        _state.update {
            it.copy(
                isSearchPopupVisible = false,
                isSearching = false,
                canShowMoreResults = false,
                resultsLimit = RESULTS_PAGE,
                searchResults = emptyList(),
                isFileStructureVisible = false,
                isQuickDefinitionVisible = false,
                isUsagesPopupVisible = false,
                hierarchy = null,
                isRecentFilesVisible = false,
            )
        }
    }
}
