package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Closing several tabs at once, as the tab context menu does: "Close Others" keeps
 * the chosen tab and makes it active, "Close All" empties the tab bar, and a dirty
 * tab asks before anything is discarded.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorTabCloseTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } answers { Result.success("content of ${firstArg<String>()}") }
        coEvery { fileSystem.writeText(any(), any(), any()) } returns Result.success(Unit)
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun ownerCanVetoIndividualAndBulkRemoval() =
        runTest {
            val editor =
                EditorViewModel(fileSystem, settingsService, beforeTabsClose = { targets ->
                    targets.none { it.endsWith("owner.sql") }
                })
            try {
                openTabs(editor, "/project/owner.sql", "/project/other.sql")
                editor.perform(EditorIntent.CloseTab(0))
                editor.perform(EditorIntent.CloseOtherTabs(1))
                editor.perform(EditorIntent.CloseAllTabs())
                assertEquals(2, tabPaths(editor).size)
                editor.perform(EditorIntent.CloseOtherTabs(0))
                assertEquals(listOf("/project/owner.sql"), tabPaths(editor))
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun removingPathsClosesNestedFilesButPreservesDirtyTabsAndSimilarSiblingNames() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            try {
                openTabs(viewModel, "/project/src/A.kt", "/project/src2/B.kt", "/project/C.kt", "/project/src/D.kt")
                viewModel.perform(EditorIntent.UpdateContent("unsaved"))
                viewModel.closeTabsForRemovedPath("/project/src")
                viewModel.closeTabsForRemovedPath("/project/C.kt")
                assertEquals(listOf("/project/src2/B.kt", "/project/src/D.kt"), tabPaths(viewModel))
                assertEquals("unsaved", viewModel.state.value.content)
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun movingAnUnsavedTabKeepsItsContentAndActiveDocument() =
        runTest {
            val model = EditorViewModel(fileSystem, settingsService)
            try {
                openTabs(model, "/project/A.kt", "/project/B.kt", "/project/C.kt")
                model.perform(EditorIntent.UpdateContent("unsaved"))
                val tabs = model.state.value.tabs
                model.perform(EditorIntent.MoveTab(tabs.last().uri, tabs.first().uri))
                assertEquals(listOf("/project/C.kt", "/project/A.kt", "/project/B.kt"), tabPaths(model))
                assertEquals(0, model.state.value.activeTabIndex)
                assertEquals("unsaved", model.state.value.content)
                assertTrue(
                    model.state.value.tabs
                        .first()
                        .isDirty,
                )
            } finally {
                model.dispose()
            }
        }

    @Test
    fun closeOthersKeepsTheChosenTabAndMakesItActive() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            try {
                openTabs(viewModel, "/project/A.kt", "/project/B.kt", "/project/C.kt")
                assertEquals("/project/C.kt", activePath(viewModel), "the last opened tab is active")

                viewModel.perform(EditorIntent.CloseOtherTabs(keepIndex = 0))

                assertEquals(listOf("/project/A.kt"), tabPaths(viewModel))
                assertEquals(0, viewModel.state.value.activeTabIndex)
                assertEquals("/project/A.kt", activePath(viewModel))
                assertEquals("content of /project/A.kt", viewModel.state.value.content)
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun closeOthersOnTheActiveTabKeepsItExactlyAsItWas() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            try {
                openTabs(viewModel, "/project/A.kt", "/project/B.kt", "/project/C.kt")
                viewModel.perform(EditorIntent.UpdateContent("typed in C"))

                viewModel.perform(EditorIntent.CloseOtherTabs(keepIndex = 2))

                assertEquals(listOf("/project/C.kt"), tabPaths(viewModel))
                assertEquals("typed in C", viewModel.state.value.content, "unsaved edits survive")
                assertTrue(
                    viewModel.state.value.tabs
                        .single()
                        .isDirty,
                )
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun closeOthersOnADirtyNeighborAsksFirstAndDiscardsOnlyOnConfirm() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                openTabs(viewModel, "/project/A.kt", "/project/B.kt")
                viewModel.perform(EditorIntent.UpdateContent("typed in B"))

                viewModel.perform(EditorIntent.CloseOtherTabs(keepIndex = 0))

                val confirmation = effects.filterIsInstance<EditorEffect.ShowConfirmation>().single()
                assertEquals("Discard unsaved changes in the other open files?", confirmation.message)
                assertEquals(listOf("/project/A.kt", "/project/B.kt"), tabPaths(viewModel), "nothing closed yet")

                confirmation.onCancel()
                assertEquals(listOf("/project/A.kt", "/project/B.kt"), tabPaths(viewModel), "cancel keeps editing")

                viewModel.perform(EditorIntent.CloseOtherTabs(keepIndex = 0))
                effects.filterIsInstance<EditorEffect.ShowConfirmation>().last().onConfirm()

                assertEquals(listOf("/project/A.kt"), tabPaths(viewModel))
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun closeOthersSaveChoiceSavesBeforeAnythingWouldBeDiscarded() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                openTabs(viewModel, "/project/A.kt", "/project/B.kt")
                viewModel.perform(EditorIntent.UpdateContent("typed in B"))

                viewModel.perform(EditorIntent.CloseOtherTabs(keepIndex = 0))
                effects
                    .filterIsInstance<EditorEffect.ShowConfirmation>()
                    .single()
                    .onSave
                    ?.invoke()

                // Saving runs on the IO dispatcher: wait for the tab bar to settle.
                viewModel.state.first { it.tabs.none { tab -> tab.isDirty } }
                // The default settings add the missing final newline on save.
                coVerify(exactly = 1) { fileSystem.writeText("/project/B.kt", "typed in B\n", any()) }
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun closeAllOnADirtyTabAsksFirstAndDiscardsOnlyOnConfirm() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                openTabs(viewModel, "/project/A.kt", "/project/B.kt")
                viewModel.perform(EditorIntent.UpdateContent("typed in B"))

                viewModel.perform(EditorIntent.CloseAllTabs())

                val confirmation = effects.filterIsInstance<EditorEffect.ShowConfirmation>().single()
                assertEquals(2, tabPaths(viewModel).size, "nothing closed yet")

                confirmation.onConfirm()

                assertTrue(tabPaths(viewModel).isEmpty())
                assertEquals(-1, viewModel.state.value.activeTabIndex)
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun closeOthersIgnoresAnIndexWithoutATab() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                openTabs(viewModel, "/project/A.kt")

                viewModel.perform(EditorIntent.CloseOtherTabs(keepIndex = 7))

                assertEquals(listOf("/project/A.kt"), tabPaths(viewModel))
                assertTrue(effects.none { it is EditorEffect.ShowConfirmation })
            } finally {
                viewModel.dispose()
            }
        }

    private suspend fun openTabs(
        viewModel: EditorViewModel,
        vararg paths: String,
    ) {
        paths.forEach { path ->
            val state = viewModel.perform(EditorIntent.OpenFile(path))
            assertEquals(path, state.activeDocumentUri?.value?.removePrefix(FILE_URI))
        }
    }

    private fun tabPaths(viewModel: EditorViewModel): List<String> =
        viewModel.state.value.tabs
            .map { it.uri.value.removePrefix(FILE_URI) }

    private fun activePath(viewModel: EditorViewModel): String? =
        viewModel.state.value.activeDocumentUri
            ?.value
            ?.removePrefix(FILE_URI)

    private companion object {
        const val FILE_URI = "file://"
    }

    /** Starts the single effects collector the shell would own; effects are delivered once. */
    private fun TestScope.collectEffects(viewModel: EditorViewModel): List<EditorEffect> {
        val effects = mutableListOf<EditorEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) {
            viewModel.effects.collect { effects += it }
        }
        return effects
    }
}
