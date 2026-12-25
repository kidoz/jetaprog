package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.completion.CompletionStatistics
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.completion.TextEditData
import su.kidoz.jetaprog.common.completion.usageKey
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.language.ParameterInformation
import su.kidoz.jetaprog.plugins.api.language.SignatureHelp
import su.kidoz.jetaprog.plugins.api.language.SignatureInformation
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Completion request pacing. Typing used to send a provider round trip per keystroke
 * and empty the popup each time, so the list flickered between a spinner and results.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelCompletionTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()
    private val languageRegistry = mockk<LanguageRegistry>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
        every { languageRegistry.inactiveRegions } returns MutableStateFlow(emptyMap())
        every { languageRegistry.fileStatuses } returns MutableStateFlow(emptyMap())
        every { languageRegistry.onDiagnostics(any()) } returns Disposable { }
        every { languageRegistry.onWorkspaceEdit(any()) } returns Disposable { }
        every { languageRegistry.onProjectReady(any()) } returns Disposable { }
        every { languageRegistry.completionTriggerCharacters(any()) } returns setOf('>')
        every { languageRegistry.signatureHelpTriggerCharacters(any()) } returns setOf('<')
        coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
            CompletionList(listOf(item("alpha"), item("alphabet"), item("beta")), isIncomplete = false)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun aLongerPrefixRetriesAnIncompleteListOnceAndKeepsLocalMatchesVisible() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returnsMany
                listOf(
                    CompletionList(listOf(item("alpha"), item("beta")), isIncomplete = true),
                    CompletionList(listOf(item("alphabet")), isIncomplete = false),
                )
            val model = editorViewModel()
            try {
                model.perform(EditorIntent.RequestCompletion(filterText = "a"))
                model.awaitCompletionItems()
                model.perform(EditorIntent.UpdateContent("al"))
                model.perform(EditorIntent.CharacterTyped('l', "al"))
                assertEquals(
                    listOf("alpha"),
                    model.state.value.completionState.items
                        .map { it.label },
                )
                advanceUntilIdle()
                model.state.first { it.completionState.selectedItem?.label == "alphabet" }
                coVerify(exactly = 1) {
                    languageRegistry.provideCompletions(
                        any(),
                        any(),
                        match { it.triggerKind == CompletionTriggerKind.TriggerForIncompleteCompletions },
                    )
                }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun aTabSwitchCancelsTheProviderAndClearsThePopup() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } coAnswers {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
            val model = editorViewModel()
            try {
                for (name in listOf("A", "B")) {
                    model.perform(
                        EditorIntent.OpenVirtualDocument(DocumentUri("probe://$name"), name, "al", LanguageId.KOTLIN),
                    )
                }
                model.perform(EditorIntent.RequestCompletion(filterText = "al"))
                started.await()
                model.perform(EditorIntent.SwitchTab(0))
                cancelled.await()
                assertFalse(model.state.value.completionState.isVisible)
                assertFalse(model.state.value.completionState.isLoading)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun aDelimiterCancelsDebouncedCompletionAndDropsPreviousCandidates() =
        runTest {
            val model = editorViewModel()
            try {
                model.perform(EditorIntent.RequestCompletion(filterText = "al"))
                model.awaitCompletionItems()
                model.perform(EditorIntent.CharacterTyped('p', "alp"))
                model.perform(EditorIntent.CharacterTyped(' ', ""))
                advanceUntilIdle()
                assertFalse(model.state.value.completionState.isVisible)
                model.perform(EditorIntent.UpdateCompletionFilter("a"))
                assertTrue(
                    model.state.value.completionState.items
                        .isEmpty(),
                )
                coVerify(exactly = 1) { languageRegistry.provideCompletions(any(), any(), any()) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun typedRequestsCoalesceIntoOneProviderRoundTrip() =
        runTest {
            val viewModel = editorViewModel()

            listOf("al", "alp", "alph", "alpha").forEach { prefix ->
                viewModel.dispatch(EditorIntent.RequestCompletion(filterText = prefix, automatic = true))
                advanceTimeBy(EditorViewModel.COMPLETION_DEBOUNCE_MS / 2)
            }
            advanceUntilIdle()
            val items = viewModel.awaitCompletionItems()

            coVerify(exactly = 1) { languageRegistry.provideCompletions(any(), any(), any()) }
            assertEquals(listOf("alpha", "alphabet"), items.map { it.label })
            viewModel.dispose()
        }

    @Test
    fun anExplicitRequestIsNotDelayed() =
        runTest {
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.RequestCompletion(filterText = "al"))
            viewModel.awaitCompletionItems()

            coVerify(exactly = 1) { languageRegistry.provideCompletions(any(), any(), any()) }
            assertTrue(
                currentTime < EditorViewModel.COMPLETION_DEBOUNCE_MS,
                "the explicit request waited for the debounce",
            )
            viewModel.dispose()
        }

    @Test
    fun aDebouncedRequestShowsNoPopupBeforeTheDelayElapses() =
        runTest {
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.RequestCompletion(filterText = "al", automatic = true))
            advanceTimeBy(EditorViewModel.COMPLETION_DEBOUNCE_MS - 1)

            val state = viewModel.state.value.completionState
            assertFalse(state.isVisible, "an empty popup flashed before the debounce elapsed")
            assertFalse(state.isLoading)
            viewModel.dispose()
        }

    @Test
    fun previousItemsStayVisibleAndNarrowWhileTheNextRequestIsPending() =
        runTest {
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.RequestCompletion(filterText = "a"))
            assertEquals(3, viewModel.awaitCompletionItems().size)

            viewModel.dispatch(EditorIntent.RequestCompletion(filterText = "alph", automatic = true))
            advanceTimeBy(EditorViewModel.COMPLETION_DEBOUNCE_MS - 1)

            val pending = viewModel.state.value.completionState
            assertTrue(pending.isVisible)
            assertFalse(pending.isLoading, "a spinner replaced items that were still usable")
            assertEquals(listOf("alpha", "alphabet"), pending.items.map { it.label })
            viewModel.dispose()
        }

    @Test
    fun theSelectedItemIsResolvedForItsDocumentation() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(listOf(lazyItem("alpha")), isIncomplete = false)
            coEvery { languageRegistry.resolveCompletion(any()) } answers {
                firstArg<CompletionItem>().copy(documentation = "Alpha docs", resolveData = null)
            }
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.RequestCompletion(filterText = "al"))
            val documentation =
                viewModel.state
                    .first { it.completionState.selectedItem?.documentation != null }
                    .completionState.selectedItem
                    ?.documentation

            assertEquals("Alpha docs", documentation)
            viewModel.dispose()
        }

    @Test
    fun acceptingAnUnresolvedItemFetchesItsExtraEditsFirst() =
        runTest {
            val importEdit = TextEditData(TextRange(TextPosition(0, 0), TextPosition(0, 0)), "import a\n")
            coEvery { languageRegistry.resolveCompletion(any()) } answers {
                firstArg<CompletionItem>().copy(additionalTextEdits = listOf(importEdit), resolveData = null)
            }
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.ApplyCompletion(lazyItem("alpha")))
            val content = viewModel.state.first { it.content.contains("alpha") }.content

            assertEquals("import a\nalpha", content)
            viewModel.dispose()
        }

    @Test
    fun serverTriggerCharactersStartCompletionWithTheCharacterAsContext() =
        runTest {
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.CharacterTyped('>', prefix = ""))
            viewModel.awaitCompletionItems()

            coVerify(exactly = 1) {
                languageRegistry.provideCompletions(
                    any(),
                    any(),
                    match { it.triggerKind == CompletionTriggerKind.TriggerCharacter && it.triggerCharacter == '>' },
                )
            }
            viewModel.dispose()
        }

    @Test
    fun typedIdentifierCharactersStartCompletionOnlyFromTwoCharacters() =
        runTest {
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.CharacterTyped('a', prefix = "a"))
            advanceUntilIdle()
            coVerify(exactly = 0) { languageRegistry.provideCompletions(any(), any(), any()) }

            viewModel.dispatch(EditorIntent.CharacterTyped('l', prefix = "al"))
            advanceUntilIdle()
            viewModel.awaitCompletionItems()
            coVerify(exactly = 1) { languageRegistry.provideCompletions(any(), any(), any()) }
            viewModel.dispose()
        }

    @Test
    fun serverSignatureTriggerCharactersRequestSignatureHelp() =
        runTest {
            coEvery { languageRegistry.provideSignatureHelp(any(), any(), any()) } returns null
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.CharacterTyped('<', prefix = ""))
            advanceUntilIdle()

            coVerify(timeout = 2_000, exactly = 1) { languageRegistry.provideSignatureHelp(any(), any(), any()) }
            viewModel.dispose()
        }

    @Test
    fun smartCompletionNarrowsCallArgumentsViaSignatureHelp() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "title", returnTypeName = "String"),
                    ),
                    isIncomplete = false,
                )
            coEvery { languageRegistry.provideSignatureHelp(any(), any(), any()) } returns
                SignatureHelp(
                    signatures =
                        listOf(
                            SignatureInformation(
                                label = "render(title: String, count: Int)",
                                parameters =
                                    listOf(
                                        ParameterInformation("title: String"),
                                        ParameterInformation("count: Int"),
                                    ),
                            ),
                        ),
                    activeSignature = 0,
                    activeParameter = 1,
                )
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.UpdateContent("render(label, "))
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(0, 14)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            val items = viewModel.awaitCompletionItems()

            assertEquals(listOf("count"), items.map { it.label })
            assertEquals("Int", viewModel.state.value.completionState.smartTypeName)
            // Signature help settled it, so the callee was not followed to its declaration
            coVerify(exactly = 0) { languageRegistry.provideDefinition(any(), any()) }
            viewModel.dispose()
        }

    @Test
    fun smartCompletionReadsAnArgumentTypeOffTheCalleeDeclarationWithoutSignatureHelp() =
        runTest {
            val typedArguments =
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "title", returnTypeName = "String"),
                    ),
                    isIncomplete = false,
                )
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns typedArguments
            // The embedded Kotlin server offers no signature help.
            coEvery { languageRegistry.provideSignatureHelp(any(), any(), any()) } returns null
            var documentUri: String? = null
            // The callee `render` on line 1 leads to its declaration on line 0.
            coEvery { languageRegistry.provideDefinition(any(), TextPosition(1, 4)) } answers {
                listOf(Location(requireNotNull(documentUri), TextRange(TextPosition(0, 4), TextPosition(0, 10))))
            }
            val viewModel = editorViewModel()
            val code = "fun render(title: String, count: Int) {\n    render(\"x\", "
            viewModel.dispatch(EditorIntent.UpdateContent(code))
            documentUri = TextDocumentAdapter(viewModel.state.value).uri.value
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(1, 16)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            val items = viewModel.awaitCompletionItems()

            assertEquals(listOf("count"), items.map { it.label })
            assertEquals("Int", viewModel.state.value.completionState.smartTypeName)
            viewModel.dispose()
        }

    @Test
    fun smartCompletionLeavesArgumentsAloneWhenTheCalleeIsDeclaredElsewhere() =
        runTest {
            val everyItem =
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "title", returnTypeName = "String"),
                    ),
                    isIncomplete = false,
                )
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns everyItem
            coEvery { languageRegistry.provideSignatureHelp(any(), any(), any()) } returns null
            coEvery { languageRegistry.provideDefinition(any(), any()) } returns
                listOf(Location("file:///elsewhere/Other.kt", TextRange(TextPosition(0, 0), TextPosition(0, 6))))
            val viewModel = editorViewModel()
            val code = "fun render(title: String, count: Int) {\n    render(\"x\", "
            viewModel.dispatch(EditorIntent.UpdateContent(code))
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(1, 16)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            val items = viewModel.awaitCompletionItems()

            // Nothing was learned about the argument, so nothing is filtered.
            assertEquals(listOf("count", "title"), items.map { it.label })
            assertEquals(null, viewModel.state.value.completionState.smartTypeName)
            viewModel.dispose()
        }

    @Test
    fun smartCompletionNarrowsBareAssignmentViaHover() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "title", returnTypeName = "String"),
                    ),
                    isIncomplete = false,
                )
            coEvery { languageRegistry.provideHover(any(), TextPosition(0, 0)) } returns
                Hover(contents = listOf(MarkedString.Code("kotlin", "var total: Int")))
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.UpdateContent("total = "))
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(0, 8)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            val items = viewModel.awaitCompletionItems()

            assertEquals(listOf("count"), items.map { it.label })
            assertEquals("Int", viewModel.state.value.completionState.smartTypeName)
            coVerify(exactly = 0) { languageRegistry.provideDefinition(any(), any()) }
            viewModel.dispose()
        }

    @Test
    fun smartCompletionFallsBackToTheTargetDefinitionWhenHoverDeclaresNoType() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "title", returnTypeName = "String"),
                    ),
                    isIncomplete = false,
                )
            // The embedded Kotlin server answers a hover with null for a variable.
            coEvery { languageRegistry.provideHover(any(), any()) } returns null
            var documentUri: String? = null
            coEvery { languageRegistry.provideDefinition(any(), TextPosition(1, 0)) } answers {
                // The name `total` in the declaration on line 0
                listOf(Location(requireNotNull(documentUri), TextRange(TextPosition(0, 8), TextPosition(0, 13))))
            }
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.UpdateContent("var total: Int = 0\ntotal = "))
            // The definition is only followed within the document being edited.
            documentUri = TextDocumentAdapter(viewModel.state.value).uri.value
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(1, 7)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            val items = viewModel.awaitCompletionItems()

            assertEquals(listOf("count"), items.map { it.label })
            assertEquals("Int", viewModel.state.value.completionState.smartTypeName)
            viewModel.dispose()
        }

    @Test
    fun smartCompletionIgnoresADefinitionInAnotherDocument() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "title", returnTypeName = "String"),
                    ),
                    isIncomplete = false,
                )
            coEvery { languageRegistry.provideHover(any(), any()) } returns null
            coEvery { languageRegistry.provideDefinition(any(), any()) } returns
                listOf(Location("file:///elsewhere/Other.kt", TextRange(TextPosition(0, 0), TextPosition(0, 5))))
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.UpdateContent("var total: Int = 0\ntotal = "))
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(1, 7)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            val items = viewModel.awaitCompletionItems()

            // Nothing was learned, so nothing is filtered.
            assertEquals(listOf("count", "title"), items.map { it.label })
            assertEquals(null, viewModel.state.value.completionState.smartTypeName)
            viewModel.dispose()
        }

    @Test
    fun smartCompletionNarrowsReturnStatementSyntactically() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "title", returnTypeName = "String"),
                    ),
                    isIncomplete = false,
                )
            val viewModel = editorViewModel()
            val code = "fun label(): String {\n    return "
            viewModel.dispatch(EditorIntent.UpdateContent(code))
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(1, 11)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            val items = viewModel.awaitCompletionItems()

            assertEquals(listOf("title"), items.map { it.label })
            assertEquals("String", viewModel.state.value.completionState.smartTypeName)
            coVerify(exactly = 0) { languageRegistry.provideHover(any(), any()) }
            coVerify(exactly = 0) { languageRegistry.provideSignatureHelp(any(), any(), any()) }
            viewModel.dispose()
        }

    @Test
    fun typingFilterPreservesSmartCompletionNarrowing() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(
                    listOf(
                        CompletionItem(label = "count", returnTypeName = "Int"),
                        CompletionItem(label = "color", returnTypeName = "String"),
                        CompletionItem(label = "counter", returnTypeName = "Int"),
                    ),
                    isIncomplete = false,
                )
            val viewModel = editorViewModel()
            val code = "fun f() {\n    val n: Int = "
            viewModel.dispatch(EditorIntent.UpdateContent(code))
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(1, 17)))

            viewModel.dispatch(EditorIntent.RequestCompletion(smart = true))
            assertEquals(listOf("count", "counter"), viewModel.awaitCompletionItems().map { it.label })

            viewModel.dispatch(EditorIntent.UpdateCompletionFilter("co"))
            val state = viewModel.state.value.completionState
            assertEquals(listOf("count", "counter"), state.items.map { it.label })
            assertEquals("Int", state.smartTypeName)
            viewModel.dispose()
        }

    @Test
    fun anAcceptedItemRanksHigherTheNextTime() =
        runTest {
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(listOf(item("count"), item("title")), isIncomplete = false)
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.ApplyCompletion(item("title")))

            viewModel.dispatch(EditorIntent.RequestCompletion(filterText = ""))
            val items = viewModel.awaitCompletionItems()

            assertEquals(listOf("title", "count"), items.map { it.label })
            viewModel.dispose()
        }

    @Test
    fun aSharedHistoryCarriesAcceptedItemsIntoAnotherEditor() =
        runTest {
            val shared = CompletionStatistics(now = { 1_000L })
            coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                CompletionList(listOf(item("title"), item("count")), isIncomplete = false)
            val first = editorViewModel(completionStatistics = shared)
            first.dispatch(EditorIntent.ApplyCompletion(item("count")))
            first.dispose()

            val second = editorViewModel(completionStatistics = shared)
            second.dispatch(EditorIntent.RequestCompletion(filterText = ""))

            assertEquals(listOf("count", "title"), second.awaitCompletionItems().map { it.label })
            assertEquals(1, shared.getStats(item("count").usageKey())?.count)
            second.dispose()
        }

    private fun item(label: String) = CompletionItem(label = label)

    /** An item a language server offers to complete on request. */
    private fun lazyItem(label: String) = CompletionItem(label = label, providerId = "server", resolveData = "{}")

    /** Providers run on a real background dispatcher, so results are awaited, not advanced to. */
    private suspend fun EditorViewModel.awaitCompletionItems(): List<CompletionItem> =
        state.first { !it.completionState.isLoading && it.completionState.items.isNotEmpty() }.completionState.items

    private fun editorViewModel(completionStatistics: CompletionStatistics? = null): EditorViewModel =
        EditorViewModel(
            fileSystem = fileSystem,
            settingsService = settingsService,
            languageRegistry = languageRegistry,
            completionStatistics = completionStatistics,
        )

    @Test
    fun navigatingWhileARequestIsPendingKeepsTheChosenSuggestionAfterReranking() =
        runTest {
            val vm = editorViewModel()
            try {
                vm.perform(EditorIntent.SetCompletionItems(listOf(item("alpha"), item("alphabet"))))
                coEvery { languageRegistry.provideCompletions(any(), any(), any()) } returns
                    CompletionList(listOf(item("alpha"), item("alphabet"), item("also").copy(preselect = true)), false)
                vm.perform(EditorIntent.RequestCompletion(filterText = "al", automatic = true))
                vm.perform(EditorIntent.CompletionMoveDown)
                assertEquals(
                    "alphabet",
                    vm.state.value.completionState.selectedItem
                        ?.label,
                )
                val refreshed = vm.state.first { it.completionState.items.size == 3 }.completionState
                assertEquals("alphabet", refreshed.selectedItem?.label)
                assertEquals(2, refreshed.selectedIndex)
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun fastNavigationResolvesOnlyTheSettledItemAndRetainsItAcrossFiltering() =
        runTest {
            val vm = editorViewModel()
            coEvery { languageRegistry.resolveCompletion(any()) } answers {
                val item = firstArg<CompletionItem>()
                item.copy(documentation = item.label + " docs", resolveData = null)
            }
            try {
                vm.perform(EditorIntent.SetCompletionItems(listOf(item("a"), lazyItem("beta"), lazyItem("gamma"))))
                vm.perform(EditorIntent.CompletionMoveDown)
                vm.perform(EditorIntent.CompletionMoveDown)
                vm.perform(EditorIntent.CompletionMoveDown)
                advanceUntilIdle()
                coVerify(exactly = 1) { languageRegistry.resolveCompletion(any()) }
                assertEquals(
                    "gamma docs",
                    vm.state.value.completionState.selectedItem
                        ?.documentation,
                )
                vm.perform(EditorIntent.UpdateCompletionFilter("ga"))
                assertEquals(
                    "gamma docs",
                    vm.state.value.completionState.selectedItem
                        ?.documentation,
                )
                vm.perform(EditorIntent.UpdateCompletionFilter("b"))
                advanceUntilIdle()
                assertEquals(
                    "beta docs",
                    vm.state.value.completionState.selectedItem
                        ?.documentation,
                )
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun lateDocumentationCannotOverwriteAReopenedSession() =
        runTest {
            val vm = editorViewModel()
            var calls = 0
            coEvery { languageRegistry.resolveCompletion(any()) } coAnswers {
                val first = ++calls == 1
                if (first) withContext(NonCancellable) { delay(300) }
                firstArg<CompletionItem>().copy(documentation = if (first) "old" else "new", resolveData = null)
            }
            try {
                vm.perform(EditorIntent.SetCompletionItems(listOf(lazyItem("alpha"))))
                vm.perform(EditorIntent.DismissCompletion)
                vm.perform(EditorIntent.SetCompletionItems(listOf(lazyItem("alpha"))))
                advanceUntilIdle()
                assertEquals(2, calls)
                assertEquals(
                    "new",
                    vm.state.value.completionState.selectedItem
                        ?.documentation,
                )
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun acceptingWhileThePreviewIsQueuedResolvesOnlyOnce() =
        runTest {
            val vm = editorViewModel()
            val candidate = lazyItem("beta")
            coEvery { languageRegistry.resolveCompletion(any()) } coAnswers {
                delay(200)
                candidate.copy(resolveData = null)
            }
            try {
                vm.perform(EditorIntent.SetCompletionItems(listOf(item("alpha"), candidate)))
                vm.perform(EditorIntent.CompletionMoveDown)
                vm.perform(EditorIntent.ApplyCompletion(candidate))
                advanceUntilIdle()
                assertEquals("beta", vm.state.value.content)
                coVerify(exactly = 1) { languageRegistry.resolveCompletion(any()) }
            } finally {
                vm.dispose()
            }
        }
}
