package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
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
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests when the editor asks the shell to show it ([EditorEffect.RevealEditor]):
 * on an explicit open or navigation, never when the workspace is restored or
 * the file fails to open.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelRevealTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } returns Result.success("fun main() {}")
        coEvery { fileSystem.exists(any()) } returns true
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun openingAFileAsksTheShellToShowTheEditor() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                viewModel.perform(EditorIntent.OpenFile("/project/A.kt"))

                assertEquals(listOf(EditorEffect.RevealEditor()), effects.filterIsInstance<EditorEffect.RevealEditor>())
                assertEquals(1, effects.count { it is EditorEffect.FileOpened })
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun aClickInTheProjectTreeRevealsTheEditorWithoutTakingTheKeyboard() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                // First click opens the file, a later click only returns to its tab.
                viewModel.perform(EditorIntent.OpenFile("/project/A.kt", requestFocus = false))
                viewModel.perform(EditorIntent.OpenFile("/project/B.kt", requestFocus = true))
                viewModel.perform(EditorIntent.OpenFile("/project/A.kt", requestFocus = false))

                assertEquals(
                    listOf(
                        EditorEffect.RevealEditor(requestFocus = false),
                        EditorEffect.RevealEditor(requestFocus = true),
                        EditorEffect.RevealEditor(requestFocus = false),
                    ),
                    effects.filterIsInstance<EditorEffect.RevealEditor>(),
                )
                assertEquals(
                    "/project/A.kt",
                    viewModel.state.value.activeDocumentUri
                        ?.value
                        ?.removePrefix("file://"),
                )
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun navigatingAsksEvenWhenTheFileIsAlreadyTheActiveDocument() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                viewModel.perform(EditorIntent.OpenFile("/project/A.kt"))
                viewModel.perform(EditorIntent.NavigateTo("/project/B.kt", TextPosition(2, 4)))
                val navigations = effects.count { it is EditorEffect.RevealEditor }

                // A Find-in-Files hit in the open file only moves the caret.
                viewModel.perform(EditorIntent.NavigateTo("/project/B.kt", TextPosition(0, 0)))
                viewModel.state.first { it.cursor.position == TextPosition(0, 0) }

                assertEquals(2, navigations)
                assertEquals(3, effects.count { it is EditorEffect.RevealEditor })
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun explicitTabActivationRequestsFocusEvenWhenTheTabIsAlreadySelected() =
        runTest {
            val model = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(model)
            try {
                coEvery { fileSystem.exists(any()) } returns true
                model.perform(EditorIntent.RestoreSession(listOf("/project/A.kt", "/project/B.kt"), 0))
                model.perform(EditorIntent.SwitchTab(1))
                model.perform(EditorIntent.SwitchTab(9, requestFocus = true))
                assertEquals(0, effects.count { it is EditorEffect.RevealEditor })
                model.perform(EditorIntent.SwitchTab(1, requestFocus = true))
                model.perform(EditorIntent.SwitchTab(0, requestFocus = true))
                assertEquals(
                    listOf(true, true),
                    effects.filterIsInstance<EditorEffect.RevealEditor>().map { it.requestFocus },
                )
            } finally {
                model.dispose()
            }
        }

    @Test
    fun restoringTheWorkspaceDoesNotAsk() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                viewModel.perform(
                    EditorIntent.RestoreSession(
                        filePaths = listOf("/project/A.kt", "/project/B.kt"),
                        activeTabIndex = 1,
                    ),
                )

                assertEquals(2, effects.count { it is EditorEffect.FileOpened })
                assertEquals(0, effects.count { it is EditorEffect.RevealEditor })
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun aFileThatCannotBeOpenedDoesNotAsk() =
        runTest {
            coEvery { fileSystem.readText("/project/Missing.kt", any()) } returns Result.failure(IOException("gone"))
            val viewModel = EditorViewModel(fileSystem, settingsService)
            val effects = collectEffects(viewModel)
            try {
                viewModel.perform(EditorIntent.OpenFile("/project/Missing.kt"))
                viewModel.perform(EditorIntent.NavigateTo("/project/Missing.kt", TextPosition(0, 0)))
                viewModel.state.first { it.error != null }

                assertEquals(0, effects.count { it is EditorEffect.RevealEditor })
            } finally {
                viewModel.dispose()
            }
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
