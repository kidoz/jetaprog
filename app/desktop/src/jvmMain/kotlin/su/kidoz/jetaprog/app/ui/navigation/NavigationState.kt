package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.navigation.BreadcrumbItem
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationHistoryEntry
import su.kidoz.jetaprog.editor.navigation.NavigationSearchResult
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.QuickInfo
import su.kidoz.jetaprog.editor.navigation.StructureItem
import su.kidoz.jetaprog.editor.navigation.UsageHighlight
import su.kidoz.jetaprog.editor.state.CaretScroll

/**
 * What the usages popup is listing. Besides Find Usages it doubles as the chooser
 * shown when a navigation step has several destinations.
 */
public enum class UsagesPopupMode {
    /** Usages of the symbol under the caret. */
    USAGES,

    /** Declarations a Go to Declaration request could mean. */
    DECLARATION_CHOOSER,

    /** Implementations of the symbol under the caret. */
    IMPLEMENTATION_CHOOSER,

    /** Possible overridden members or direct parent types. */
    SUPER_CHOOSER,
}

/** Which relations are visible for the current hierarchy root. */
public enum class HierarchyMode {
    /** Functions calling the selected symbol. */
    CALLERS,

    /** Functions called by the selected symbol. */
    CALLEES,

    /** Direct parent and child types. */
    TYPES,
    IMPORTS,
    DEPENDENTS,
}

/** One level of the hierarchy and the path back to the original lookup. */
@Immutable
public data class HierarchyPage(
    val mode: HierarchyMode,
    val root: HierarchyNode? = null,
    val previous: HierarchyPage? = null,
    val impact: List<HierarchyEdge>? = null,
    val sourcePath: String = "",
    val message: String? = null,
)

/**
 * State for navigation popups and features.
 */
@Immutable
public data class NavigationState(
    // Search popup
    val isSearchPopupVisible: Boolean = false,
    val searchMode: SearchMode = SearchMode.ALL,
    val searchQuery: String = "",
    val searchResults: List<NavigationSearchResult> = emptyList(),
    val isSearching: Boolean = false,
    /** Max results currently requested; grows via [NavigationIntent.ExpandResults]. */
    val resultsLimit: Int = 30,
    /** Whether more results likely exist beyond [resultsLimit]. */
    val canShowMoreResults: Boolean = false,
    /** True when the popup was opened as Search Everywhere; keeps the mode tabs visible. */
    val searchTabsVisible: Boolean = false,
    // File structure popup
    val isFileStructureVisible: Boolean = false,
    val fileStructureFileName: String = "",
    val fileStructureItems: List<StructureItem> = emptyList(),
    // Quick definition popup
    val isQuickDefinitionVisible: Boolean = false,
    val quickInfo: QuickInfo? = null,
    // Usages popup
    val isUsagesPopupVisible: Boolean = false,
    val usagesResult: FindUsagesResult? = null,
    /** What the usages popup is listing; drives its heading. */
    val usagesPopupMode: UsagesPopupMode = UsagesPopupMode.USAGES,
    /** Usages of the symbol under the caret (Highlight Usages in File), in document order. */
    val usageHighlights: List<UsageHighlight> = emptyList(),
    /** Index in [usageHighlights] that stepping has reached, or -1 before the first step. */
    val currentUsageHighlightIndex: Int = -1,
    /** Counts the steps taken, so a step that reaches the same usage again still selects it. */
    val usageHighlightStepVersion: Int = 0,
    /** Path of the file whose usages are highlighted; null when none are. */
    val usageHighlightsFile: String? = null,
    /** Visible call or type hierarchy, including loading and empty results. */
    val hierarchy: HierarchyPage? = null,
    // Recent files/locations popup
    val isRecentFilesVisible: Boolean = false,
    val recentFiles: List<NavigationHistoryEntry> = emptyList(),
    val showingRecentLocations: Boolean = false,
    // Breadcrumbs
    val breadcrumbs: List<BreadcrumbItem> = emptyList(),
    /** Whether Back has somewhere to go; drives the toolbar control's enabled state. */
    val canGoBack: Boolean = false,
    /** Whether Forward has somewhere to go; drives the toolbar control's enabled state. */
    val canGoForward: Boolean = false,
)

/**
 * Intent for navigation actions.
 */
public sealed interface NavigationIntent {
    // Search popup
    public data class ShowSearchPopup(
        val mode: SearchMode,
    ) : NavigationIntent

    public data object HideSearchPopup : NavigationIntent

    /** Raise the search results limit and re-run the current search. */
    public data object ExpandResults : NavigationIntent

    public data class Search(
        val query: String,
    ) : NavigationIntent

    public data class ChangeSearchMode(
        val mode: SearchMode,
    ) : NavigationIntent

    public data class SelectSearchResult(
        val result: NavigationSearchResult,
    ) : NavigationIntent

    // File structure
    public data class ShowFileStructure(
        val fileName: String,
        val filePath: String,
    ) : NavigationIntent

    public data object HideFileStructure : NavigationIntent

    public data class SelectStructureItem(
        val item: StructureItem,
    ) : NavigationIntent

    // Quick definition
    public data class ShowQuickDefinition(
        val filePath: String,
        val line: Int,
        val column: Int,
    ) : NavigationIntent

    public data object HideQuickDefinition : NavigationIntent

    public data object NavigateToDefinition : NavigationIntent

    // Usages
    public data class ShowUsages(
        val filePath: String,
        val line: Int,
        val column: Int,
    ) : NavigationIntent

    public data class ShowUsagesResult(
        val result: FindUsagesResult,
    ) : NavigationIntent

    public data object HideUsages : NavigationIntent

    public data class SelectUsage(
        val usage: su.kidoz.jetaprog.editor.navigation.UsageInfo,
    ) : NavigationIntent

    // Go to declaration
    public data class GoToDeclaration(
        val filePath: String,
        val line: Int,
        val column: Int,
        val library: LibraryDocument? = null,
    ) : NavigationIntent

    /** Resolve a parent type or overridden method at the caret. */
    public data class GoToSuper(
        val filePath: String,
        val position: TextPosition,
    ) : NavigationIntent

    /** Query direct relations for a file location. */
    public data class ShowHierarchy(
        val filePath: String,
        val position: TextPosition,
        val mode: HierarchyMode,
    ) : NavigationIntent

    /** Trace transitive relations with explicit time and result limits. */
    public data object ShowImpact : NavigationIntent

    public data object ShowModules : NavigationIntent

    /** Use a related symbol as the next root. */
    public data class ExploreHierarchy(
        val target: NavigationTarget,
    ) : NavigationIntent

    /** Switch between incoming and outgoing calls. */
    public data object ToggleCallDirection : NavigationIntent

    /** Return to the preceding root without another server round trip. */
    public data object HierarchyBack : NavigationIntent

    /** Open the selected declaration and dismiss the hierarchy. */
    public data class OpenHierarchyTarget(
        val target: NavigationTarget,
    ) : NavigationIntent

    /** Close the hierarchy and invalidate pending queries. */
    public data object HideHierarchy : NavigationIntent

    // Highlighted usages

    /** Highlight every usage in [filePath] of the symbol at the given position. */
    public data class HighlightUsages(
        val filePath: String,
        val line: Int,
        val column: Int,
    ) : NavigationIntent

    /**
     * Select the highlighted usage after (or before) the caret, wrapping around the file.
     * The caret is where the editor left it: at the end of the usage selected last.
     */
    public data class StepHighlightedUsage(
        val forward: Boolean,
        val caretLine: Int,
        val caretColumn: Int,
    ) : NavigationIntent

    /** Drop the highlighted usages. */
    public data object ClearUsageHighlights : NavigationIntent

    // Recent files

    /** Jump to where the type of the symbol at the caret is declared. */
    public data class GoToTypeDeclaration(
        val filePath: String,
        val line: Int,
        val column: Int,
    ) : NavigationIntent

    /** Jump to the implementation of the symbol at the caret, or list them when there are several. */
    public data class GoToImplementation(
        val filePath: String,
        val line: Int,
        val column: Int,
    ) : NavigationIntent

    /** Move to the next function or method declared after [line]. */
    public data class GoToNextMethod(
        val filePath: String,
        val line: Int,
    ) : NavigationIntent

    /** Move to the last function or method declared before [line]. */
    public data class GoToPreviousMethod(
        val filePath: String,
        val line: Int,
    ) : NavigationIntent

    public data object ShowRecentFiles : NavigationIntent

    public data object ShowRecentLocations : NavigationIntent

    public data object HideRecentFiles : NavigationIntent

    public data class SelectRecentFile(
        val entry: NavigationHistoryEntry,
    ) : NavigationIntent

    // Breadcrumbs
    public data class UpdateBreadcrumbs(
        val filePath: String,
        val line: Int,
        val column: Int,
    ) : NavigationIntent

    public data class NavigateToBreadcrumb(
        val item: BreadcrumbItem,
    ) : NavigationIntent

    // History navigation
    public data object GoBack : NavigationIntent

    /** Re-reads what Back and Forward can do; the editor records visits outside this view model. */
    public data object RefreshHistory : NavigationIntent

    public data object GoForward : NavigationIntent

    public data object GoToLastEditLocation : NavigationIntent
}

/**
 * Side effects from navigation actions.
 */
public sealed interface NavigationEffect {
    /**
     * Navigate to a specific file and position.
     * [scroll] says how the viewport receives that position.
     */
    public data class NavigateTo(
        val filePath: String,
        val line: Int,
        val column: Int,
        val scroll: CaretScroll = CaretScroll.Center,
        /** Back and Forward already moved the history pointer. */
        val fromHistory: Boolean = false,
        /** A file choice has no explicit source target, even when it carries a saved caret. */
        val fileOnly: Boolean = false,
        /** Read-only destination owned by a language server. */
        val library: LibraryDocument? = null,
    ) : NavigationEffect

    /**
     * Show an error message.
     */
    public data class ShowError(
        val message: String,
    ) : NavigationEffect

    /**
     * Show a notification.
     */
    public data class ShowNotification(
        val message: String,
    ) : NavigationEffect
}
