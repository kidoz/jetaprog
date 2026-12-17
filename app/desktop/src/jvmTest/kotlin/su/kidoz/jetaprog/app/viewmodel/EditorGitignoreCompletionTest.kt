package su.kidoz.jetaprog.app.viewmodel

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.project.registerGitignoreCompletion
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditorGitignoreCompletionTest {
    private val sandbox = createTempDirectory("ignore").toFile()
    private val root = sandbox.resolve("repo").apply { mkdir() }
    private lateinit var editor: EditorViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val settings = mockk<SettingsService>()
        val manualSave = AllSettings(editor = EditorSettings(autoSave = false))
        every { settings.getCurrentSettings() } returns manualSave
        every { settings.settings } returns MutableStateFlow(manualSave)
        val files = JvmFileSystem()
        val registry = LanguageRegistry(mockk(), settings)
        registry.registerGitignoreCompletion(root.path, files)
        editor = EditorViewModel(files, settings, languageRegistry = registry, workspacePath = root.path)
    }

    @AfterTest
    fun tearDown() {
        editor.dispose()
        Dispatchers.resetMain()
        sandbox.deleteRecursively()
    }

    private suspend fun complete(
        line: String,
        suffix: String = "",
    ): List<CompletionItem> {
        editor.perform(EditorIntent.UpdateContent("# generated\n$line$suffix\nnext"))
        editor.perform(EditorIntent.MoveCursor(TextPosition(1, line.length)))
        editor.perform(EditorIntent.RequestCompletion())
        val result = editor.state.first { !it.completionState.isLoading }
        return result.completionState.items
    }

    @Test
    fun tabOverwritesOnlyTheLastComponentRelativeToANestedIgnoreFile() =
        runTest {
            val module = root.resolve("module").apply { mkdir() }
            module.resolve("build files").mkdir()
            module.resolve("build files/temp-data.json").createNewFile()
            val ignore = module.resolve(".gitignore").apply { createNewFile() }
            editor.perform(EditorIntent.OpenFile(ignore.path))

            val folder = complete("!/bu", "/temp").single()
            assertEquals(CompletionItemKind.Folder, folder.kind)
            val directory = editor.perform(EditorIntent.ApplyCompletion(folder, replaceSuffix = true))
            assertEquals("# generated\n!/build files/temp\nnext", directory.content)

            val file = complete("!/build files/temp-", "old.txt").single()
            val result = editor.perform(EditorIntent.ApplyCompletion(file, replaceSuffix = true))
            assertEquals("# generated\n!/build files/temp-data.json\nnext", result.content)
        }

    @Test
    fun slashLooksInsideTheDirectoryAndEnterEscapesLiteralPatternCharacters() =
        runTest {
            val ignore = root.resolve(".gitignore").apply { createNewFile() }
            root.resolve("logs").mkdir()
            root.resolve("logs/run[1].log").createNewFile()
            root.resolve("logs[old]").mkdir()
            root.resolve("logs[old]/note.txt").createNewFile()
            editor.perform(EditorIntent.OpenFile(ignore.path))
            editor.perform(EditorIntent.UpdateContent("logs/"))
            editor.perform(EditorIntent.MoveCursor(TextPosition(0, 5)))
            editor.perform(EditorIntent.CharacterTyped('/', ""))
            val popup = editor.state.first { it.completionState.items.isNotEmpty() }.completionState
            val result = editor.perform(EditorIntent.ApplyCompletion(popup.items.single()))
            assertEquals("logs/run\\[1].log", result.content)
            assertEquals("note.txt", complete("logs\\[old]/no").single().label)
        }

    @Test
    fun deletingASlashDropsTheChildListAndRestoresParentMatches() =
        runTest {
            val ignore = root.resolve(".gitignore").apply { createNewFile() }
            root.resolve("logs").mkdir()
            root.resolve("logs/child.txt").createNewFile()
            editor.perform(EditorIntent.OpenFile(ignore.path))
            assertEquals("child.txt", complete("logs/").single().label)
            editor.perform(EditorIntent.UpdateContent("# generated\nlogs\nnext"))
            editor.perform(EditorIntent.MoveCursor(TextPosition(1, 4)))
            val pending = editor.perform(EditorIntent.UpdateCompletionFilter("logs"))
            assertTrue(pending.completionState.items.isEmpty())
            val popup = editor.state.first { it.completionState.items.isNotEmpty() }.completionState
            assertEquals("logs/", popup.items.single().label)
        }

    @Test
    fun commentsWildcardsAndNonProjectPathsDoNotOfferFiles() =
        runTest {
            val ignore = root.resolve(".gitignore").apply { createNewFile() }
            root.resolve(".git").mkdir()
            root.resolve(".git/config").createNewFile()
            editor.perform(EditorIntent.OpenFile(ignore.path))
            assertTrue(complete("").none { it.label == ".git/" })
            for (pattern in listOf("#", "*.git", "**/", "../", ".git/", "missing/")) {
                assertTrue(complete(pattern).isEmpty(), pattern)
            }
            val outside = sandbox.resolve(".gitignore").apply { createNewFile() }
            editor.perform(EditorIntent.OpenFile(outside.path))
            assertTrue(complete("").isEmpty())
        }

    @Test
    fun directoryLinksCannotListEntriesOutsideTheProject() =
        runTest {
            val ignore = root.resolve(".gitignore").apply { createNewFile() }
            val link = root.resolve("external").toPath()
            val outside = sandbox.resolve("outside").apply { mkdir() }
            outside.resolve("private.txt").createNewFile()
            if (runCatching { Files.createSymbolicLink(link, outside.toPath()) }.isFailure) return@runTest
            try {
                editor.perform(EditorIntent.OpenFile(ignore.path))
                assertTrue(complete("external/").isEmpty())
            } finally {
                Files.delete(link)
            }
        }
}
