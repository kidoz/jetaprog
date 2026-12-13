package su.kidoz.jetaprog.app.navigation

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.ui.navigation.NavigationEffect
import su.kidoz.jetaprog.app.ui.navigation.NavigationIntent
import su.kidoz.jetaprog.app.ui.navigation.NavigationViewModel
import su.kidoz.jetaprog.app.ui.navigation.SearchMode
import su.kidoz.jetaprog.app.ui.navigation.UsagesPopupMode
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.NavigationSearchResult
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.navigation.StructureItem
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.IndexedNavigationService
import su.kidoz.jetaprog.editor.state.CaretScroll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Alt+Down / Alt+Up, Go to Implementation and Go to Type Declaration had default
 * shortcuts but no handler, so pressing them did nothing. Go to Declaration used to
 * jump to the first of several targets without offering the others.
 */
class NavigationViewModelShortcutsTest {
    private val navigationService = mockk<NavigationService>()
    private val file = "/w/Greeter.kt"

    private fun target(
        name: String,
        line: Int,
        kind: NavigationSymbolKind = NavigationSymbolKind.METHOD,
        path: String = file,
    ) = NavigationTarget(
        name = name,
        qualifiedName = name,
        kind = kind,
        filePath = path,
        position = TextPosition(line, 4),
    )

    private val structure =
        listOf(
            StructureItem(
                target = target("Greeter", 1, NavigationSymbolKind.CLASS),
                children =
                    listOf(
                        StructureItem(target = target("greet", 3)),
                        StructureItem(target = target("name", 5, NavigationSymbolKind.PROPERTY)),
                        StructureItem(target = target("wave", 8)),
                    ),
            ),
        )

    @Test
    fun nextAndPreviousMethodStepThroughFunctionsInTheStructure() =
        runTest {
            coEvery { navigationService.getFileStructure(file) } returns structure
            val viewModel = NavigationViewModel(navigationService)

            // Each step is placed like one, in the direction it takes, rather than like a jump.
            viewModel.processIntent(NavigationIntent.GoToNextMethod(file, line = 3))
            val next = viewModel.effects.first() as NavigationEffect.NavigateTo
            assertEquals(8, next.line)
            assertEquals(CaretScroll.Forward, next.scroll)

            viewModel.processIntent(NavigationIntent.GoToPreviousMethod(file, line = 8))
            val previous = viewModel.effects.first() as NavigationEffect.NavigateTo
            assertEquals(3, previous.line)
            assertEquals(CaretScroll.Backward, previous.scroll)

            viewModel.processIntent(NavigationIntent.GoToNextMethod(file, line = 8))
            assertTrue(viewModel.effects.first() is NavigationEffect.ShowNotification)
        }

    @Test
    fun singleImplementationNavigatesAndSeveralOpenAChooser() =
        runTest {
            coEvery { navigationService.getImplementations(file, TextPosition(3, 0)) } returns
                listOf(target("Impl", 20, path = "/w/Impl.kt"))
            coEvery { navigationService.getImplementations(file, TextPosition(4, 0)) } returns
                listOf(target("A", 2, path = "/w/A.kt"), target("B", 9, path = "/w/B.kt"))
            coEvery { navigationService.getImplementations(file, TextPosition(5, 0)) } returns emptyList()
            val viewModel = NavigationViewModel(navigationService)

            viewModel.processIntent(NavigationIntent.GoToImplementation(file, 3, 0))
            val jump = viewModel.effects.first() as NavigationEffect.NavigateTo
            assertEquals("/w/Impl.kt", jump.filePath)

            viewModel.processIntent(NavigationIntent.GoToImplementation(file, 4, 0))
            assertTrue(viewModel.state.value.isUsagesPopupVisible)
            assertEquals(
                2,
                viewModel.state.value.usagesResult
                    ?.totalCount,
            )
            assertEquals(UsagesPopupMode.IMPLEMENTATION_CHOOSER, viewModel.state.value.usagesPopupMode)

            viewModel.processIntent(NavigationIntent.GoToImplementation(file, 5, 0))
            assertTrue(viewModel.effects.first() is NavigationEffect.ShowNotification)
        }

    @Test
    fun goToDeclarationJumpsToTheOnlyTargetAndLetsTheUserChooseBetweenSeveral() =
        runTest {
            coEvery { navigationService.getDefinitions(file, TextPosition(3, 0)) } returns
                listOf(target("Greeter", 12, NavigationSymbolKind.CLASS))
            coEvery { navigationService.getDefinitions(file, TextPosition(4, 0)) } returns
                listOf(target("A", 2, path = "/w/A.kt"), target("B", 9, path = "/w/B.kt"))
            coEvery { navigationService.getDefinitions(file, TextPosition(5, 0)) } returns emptyList()
            coEvery { navigationService.findUsages(file, TextPosition(6, 0), SearchScope.PROJECT) } returns
                FindUsagesResult(symbol = target("greet", 3), groups = emptyList(), totalCount = 1)
            val viewModel = NavigationViewModel(navigationService)

            viewModel.processIntent(NavigationIntent.GoToDeclaration(file, 3, 0))
            val jump = viewModel.effects.first() as NavigationEffect.NavigateTo
            assertEquals(12, jump.line)

            viewModel.processIntent(NavigationIntent.GoToDeclaration(file, 4, 0))
            assertTrue(viewModel.state.value.isUsagesPopupVisible)
            assertEquals(
                2,
                viewModel.state.value.usagesResult
                    ?.totalCount,
            )
            assertEquals(UsagesPopupMode.DECLARATION_CHOOSER, viewModel.state.value.usagesPopupMode)

            viewModel.processIntent(NavigationIntent.GoToDeclaration(file, 5, 0))
            assertTrue(viewModel.effects.first() is NavigationEffect.ShowNotification)

            // Find Usages afterwards lists usages again rather than candidates.
            viewModel.processIntent(NavigationIntent.ShowUsages(file, 6, 0))
            assertEquals(UsagesPopupMode.USAGES, viewModel.state.value.usagesPopupMode)
        }

    @Test
    fun refreshHistoryReflectsWhatTheServiceCanDo() =
        runTest {
            coEvery { navigationService.canGoBack() } returns true
            coEvery { navigationService.canGoForward() } returns false
            val viewModel = NavigationViewModel(navigationService)

            viewModel.processIntent(NavigationIntent.RefreshHistory)

            assertTrue(viewModel.state.value.canGoBack)
            assertEquals(false, viewModel.state.value.canGoForward)
        }

    @Test
    fun typeDeclarationNavigatesToTheTypeOrReportsNone() =
        runTest {
            coEvery { navigationService.getTypeDefinition(file, TextPosition(3, 0)) } returns
                target("Greeting", 12, NavigationSymbolKind.CLASS)
            coEvery { navigationService.getTypeDefinition(file, TextPosition(4, 0)) } returns null
            val viewModel = NavigationViewModel(navigationService)

            viewModel.processIntent(NavigationIntent.GoToTypeDeclaration(file, 3, 0))
            assertEquals(12, (viewModel.effects.first() as NavigationEffect.NavigateTo).line)

            viewModel.processIntent(NavigationIntent.GoToTypeDeclaration(file, 4, 0))
            assertTrue(viewModel.effects.first() is NavigationEffect.ShowNotification)
        }

    @Test
    fun theOuterIndexPreservesEverySemanticTarget() =
        runTest {
            val targets = listOf(target("read", 2), target("read", 8))
            val position = TextPosition(1, 0)
            coEvery { navigationService.getDefinitions(file, position) } returns targets
            val index = IndexedNavigationService(InMemorySymbolIndex(), lspDelegate = navigationService)
            assertEquals(targets, index.getDefinitions(file, position))
            assertEquals(targets.first(), index.getDefinition(file, position))
        }

    @Test
    fun aDismissedLookupCannotReopenTheChooser() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            coEvery { navigationService.getDefinitions(file, any()) } coAnswers {
                started.complete(Unit)
                finish.await()
                listOf(target("read", 2), target("read", 8))
            }
            val model = NavigationViewModel(navigationService)
            val lookup = launch { model.processIntent(NavigationIntent.GoToDeclaration(file, 0, 0)) }
            started.await()
            model.dismissAll()
            finish.complete(Unit)
            lookup.join()
            assertEquals(false, model.state.value.isUsagesPopupVisible)
        }

    @Test
    fun freshQueriesClearOldTargetsAndResetThePage() =
        runTest {
            val results = List(60) { NavigationSearchResult(target("read$it", it)) }
            coEvery { navigationService.searchSymbols("read", any(), any()) } answers { results.take(arg(2)) }
            val model = NavigationViewModel(navigationService)
            model.processIntent(NavigationIntent.ShowSearchPopup(SearchMode.SYMBOLS))
            model.processIntent(NavigationIntent.Search("read"))
            assertTrue(model.state.value.canShowMoreResults)
            assertEquals(30, model.state.value.searchResults.size)
            model.processIntent(NavigationIntent.ExpandResults)
            assertEquals(60, model.state.value.searchResults.size)
            assertEquals(false, model.state.value.canShowMoreResults)
            val pending =
                launch(start = CoroutineStart.UNDISPATCHED) { model.processIntent(NavigationIntent.Search("other")) }
            assertTrue(model.state.value.isSearching)
            assertTrue(
                model.state.value.searchResults
                    .isEmpty(),
            )
            assertEquals(30, model.state.value.resultsLimit)
            model.processIntent(NavigationIntent.HideSearchPopup)
            pending.join()
            assertEquals(false, model.state.value.isSearching)
            assertTrue(
                model.state.value.searchResults
                    .isEmpty(),
            )
        }
}
