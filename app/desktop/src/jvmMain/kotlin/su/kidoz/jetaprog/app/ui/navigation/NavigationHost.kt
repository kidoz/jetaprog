package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument

/**
 * Host composable that renders all navigation popups.
 *
 * Place this at the root of your editor layout to enable navigation features.
 */
@Composable
public fun NavigationHost(
    viewModel: NavigationViewModel,
    onNavigate: (NavigationEffect.NavigateTo) -> Unit,
    notificationCenter: NotificationCenter,
    modifier: Modifier = Modifier,
    projectPath: String = "",
    onOpenCommands: (() -> Unit)? = null,
    workspace: (@Composable (NavigationState) -> WorkspaceMatches?)? = null,
) {
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()

    // Handle effects
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is NavigationEffect.NavigateTo -> {
                    onNavigate(effect)
                }

                is NavigationEffect.ShowError -> {
                    notificationCenter.error(title = "Navigation", message = effect.message)
                }

                is NavigationEffect.ShowNotification -> {
                    notificationCenter.info(title = "Navigation", message = effect.message)
                }
            }
        }
    }

    // Search popup
    SearchPopup(
        isVisible = state.isSearchPopupVisible,
        workspace = workspace?.invoke(state),
        mode = state.searchMode,
        query = state.searchQuery,
        results = state.searchResults,
        projectPath = projectPath,
        showTabs = state.searchTabsVisible,
        onOpenCommands =
            onOpenCommands?.let { open ->
                {
                    scope.launch {
                        viewModel.processIntent(NavigationIntent.HideSearchPopup)
                        open()
                    }
                }
            },
        canShowMore = state.canShowMoreResults,
        isSearching = state.isSearching,
        onExpand = {
            scope.launch {
                viewModel.processIntent(NavigationIntent.ExpandResults)
            }
        },
        onQueryChange = { query ->
            scope.launch {
                viewModel.processIntent(NavigationIntent.Search(query))
            }
        },
        onResultSelect = { result ->
            scope.launch {
                viewModel.processIntent(NavigationIntent.SelectSearchResult(result))
            }
        },
        onDismiss = {
            scope.launch {
                viewModel.processIntent(NavigationIntent.HideSearchPopup)
            }
        },
        onModeChange = { mode ->
            scope.launch {
                viewModel.processIntent(NavigationIntent.ChangeSearchMode(mode))
            }
        },
        modifier = modifier,
    )

    // File structure popup
    FileStructurePopup(
        isVisible = state.isFileStructureVisible,
        fileName = state.fileStructureFileName,
        items = state.fileStructureItems,
        onItemSelect = { item ->
            scope.launch {
                viewModel.processIntent(NavigationIntent.SelectStructureItem(item))
            }
        },
        onDismiss = {
            scope.launch {
                viewModel.processIntent(NavigationIntent.HideFileStructure)
            }
        },
    )

    // Quick definition popup
    QuickDefinitionPopup(
        isVisible = state.isQuickDefinitionVisible,
        quickInfo = state.quickInfo,
        onNavigateToDefinition = {
            scope.launch {
                viewModel.processIntent(NavigationIntent.NavigateToDefinition)
            }
        },
        onDismiss = {
            scope.launch {
                viewModel.processIntent(NavigationIntent.HideQuickDefinition)
            }
        },
    )

    // Recent files popup
    RecentFilesPopup(
        isVisible = state.isRecentFilesVisible,
        entries = state.recentFiles,
        onEntrySelect = { entry ->
            scope.launch {
                viewModel.processIntent(NavigationIntent.SelectRecentFile(entry))
            }
        },
        onDismiss = {
            scope.launch {
                viewModel.processIntent(NavigationIntent.HideRecentFiles)
            }
        },
        projectPath = projectPath,
        title = if (state.showingRecentLocations) "Recent Locations" else "Recent Files",
    )

    state.hierarchy?.let { page ->
        HierarchyPopup(page, projectPath = projectPath) { intent ->
            scope.launch { viewModel.processIntent(intent) }
        }
    }

    // Usages popup
    UsagesPopup(
        isVisible = state.isUsagesPopupVisible,
        result = state.usagesResult,
        projectPath = projectPath,
        mode = state.usagesPopupMode,
        onUsageSelect = { usage ->
            scope.launch {
                viewModel.processIntent(NavigationIntent.SelectUsage(usage))
            }
        },
        onDismiss = {
            scope.launch {
                viewModel.processIntent(NavigationIntent.HideUsages)
            }
        },
    )
}

internal fun hierarchyIntent(
    action: String,
    path: String,
    position: TextPosition,
): NavigationIntent =
    when (action) {
        NavigationActions.GOTO_SUPER -> NavigationIntent.GoToSuper(path, position)
        NavigationActions.CALL_HIERARCHY -> NavigationIntent.ShowHierarchy(path, position, HierarchyMode.CALLERS)
        NavigationActions.TYPE_HIERARCHY -> NavigationIntent.ShowHierarchy(path, position, HierarchyMode.TYPES)
        else -> error("Unknown hierarchy action $action")
    }

/**
 * Handle keyboard shortcuts for navigation.
 *
 * Call this from your key event handler.
 *
 * @return true if the event was handled, false otherwise
 */
public fun handleNavigationKeyEvent(
    event: KeyEvent,
    viewModel: NavigationViewModel,
    currentFilePath: String,
    currentFileName: String,
    currentLine: Int,
    currentColumn: Int,
    scope: kotlinx.coroutines.CoroutineScope,
    keymapManager: su.kidoz.jetaprog.app.keymap.KeymapManager,
    library: LibraryDocument? = null,
): Boolean {
    // Only handle key down events
    if (event.type != KeyEventType.KeyDown) return false

    val action = keymapManager.findAction(event) ?: return false

    when (action) {
        NavigationActions.GOTO_SUPER, NavigationActions.CALL_HIERARCHY, NavigationActions.TYPE_HIERARCHY -> {
            val intent = hierarchyIntent(action, currentFilePath, TextPosition(currentLine, currentColumn))
            scope.launch { viewModel.processIntent(intent) }
            return true
        }

        NavigationActions.GOTO_CLASS -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.ShowSearchPopup(SearchMode.CLASSES))
            }
            return true
        }

        NavigationActions.GOTO_FILE -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.ShowSearchPopup(SearchMode.FILES))
            }
            return true
        }

        NavigationActions.GOTO_SYMBOL -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.ShowSearchPopup(SearchMode.SYMBOLS))
            }
            return true
        }

        NavigationActions.SEARCH_EVERYWHERE -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.ShowSearchPopup(SearchMode.ALL))
            }
            return true
        }

        NavigationActions.FILE_STRUCTURE -> {
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.ShowFileStructure(currentFileName, currentFilePath),
                )
            }
            return true
        }

        NavigationActions.QUICK_DEFINITION -> {
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.ShowQuickDefinition(currentFilePath, currentLine, currentColumn),
                )
            }
            return true
        }

        NavigationActions.SHOW_USAGES, NavigationActions.FIND_USAGES -> {
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.ShowUsages(currentFilePath, currentLine, currentColumn),
                )
            }
            return true
        }

        NavigationActions.GOTO_DECLARATION -> {
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.GoToDeclaration(currentFilePath, currentLine, currentColumn, library),
                )
            }
            return true
        }

        NavigationActions.RECENT_FILES -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.ShowRecentFiles)
            }
            return true
        }

        NavigationActions.RECENT_LOCATIONS -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.ShowRecentLocations)
            }
            return true
        }

        NavigationActions.BACK -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.GoBack)
            }
            return true
        }

        NavigationActions.FORWARD -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.GoForward)
            }
            return true
        }

        NavigationActions.LAST_EDIT_LOCATION -> {
            scope.launch {
                viewModel.processIntent(NavigationIntent.GoToLastEditLocation)
            }
            return true
        }

        NavigationActions.GOTO_TYPE_DECLARATION -> {
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.GoToTypeDeclaration(currentFilePath, currentLine, currentColumn),
                )
            }
            return true
        }

        NavigationActions.GOTO_IMPLEMENTATION -> {
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.GoToImplementation(currentFilePath, currentLine, currentColumn),
                )
            }
            return true
        }

        NavigationActions.HIGHLIGHT_USAGES -> {
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.HighlightUsages(currentFilePath, currentLine, currentColumn),
                )
            }
            return true
        }

        // F3 / Shift+F3 step through highlighted usages; with none they are left to the focused component.
        NavigationActions.NEXT_HIGHLIGHTED, NavigationActions.PREV_HIGHLIGHTED -> {
            val highlights = viewModel.state.value.usageHighlights
            if (highlights.isEmpty()) return false
            scope.launch {
                viewModel.processIntent(
                    NavigationIntent.StepHighlightedUsage(
                        forward = action == NavigationActions.NEXT_HIGHLIGHTED,
                        caretLine = currentLine,
                        caretColumn = currentColumn,
                    ),
                )
            }
            return true
        }

        NavigationActions.NEXT_METHOD -> {
            scope.launch { viewModel.processIntent(NavigationIntent.GoToNextMethod(currentFilePath, currentLine)) }
            return true
        }

        NavigationActions.PREV_METHOD -> {
            scope.launch { viewModel.processIntent(NavigationIntent.GoToPreviousMethod(currentFilePath, currentLine)) }
            return true
        }

        else -> {
            return false
        }
    }
}

/**
 * Breadcrumbs bar component with navigation support.
 */
@Composable
public fun NavigationBreadcrumbs(
    viewModel: NavigationViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()

    Breadcrumbs(
        items = state.breadcrumbs,
        onItemClick = { item ->
            scope.launch {
                viewModel.processIntent(NavigationIntent.NavigateToBreadcrumb(item))
            }
        },
        modifier = modifier,
    )
}
