package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.navigation.DefaultNavigationService
import su.kidoz.jetaprog.app.ui.navigation.NavigationEffect
import su.kidoz.jetaprog.app.ui.navigation.NavigationIntent
import su.kidoz.jetaprog.app.ui.navigation.NavigationViewModel
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryNavigationTest {
    private val files = mockk<FileSystem>()
    private val registry = mockk<LanguageRegistry>(relaxed = true)
    private val settings = mockk<SettingsService>()
    private val navigation = DefaultNavigationService(null, files, languageRegistryProvider = { registry })
    private val document = LibraryDocument("build-one", "jdt://contents/lib.jar/p/Item.java?key=%2F%25")
    private val position = TextPosition(1, 13)
    private val text = "package p;\npublic class Item {}"
    private val jump = EditorIntent.NavigateTo(document.displayPath, position, library = document)
    private lateinit var editor: EditorViewModel

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settings.settings } returns MutableStateFlow(AllSettings())
        every { settings.getCurrentSettings() } returns AllSettings()
        coEvery { files.readText(any(), any()) } returns Result.success("class Example {}")
        coEvery { registry.libraryContent(document) } returns text
        editor = EditorViewModel(files, settings, navigation, registry)
    }

    @AfterTest
    fun close() {
        editor.dispose()
        Dispatchers.resetMain()
    }

    @Test
    fun readOnlyVisitsKeepTheUnsavedOriginAndReuseTheTab() =
        runTest {
            val path = "/project/Example.java"
            val draft = "class Example { Item item; }"
            val caret = TextPosition(0, 17)
            editor.perform(EditorIntent.OpenFile(path))
            editor.perform(EditorIntent.UpdateContent(draft))
            editor.perform(EditorIntent.MoveCursor(caret))
            editor.perform(jump)
            assertEquals(document.tabUri, editor.state.value.activeDocumentUri)
            assertEquals(position, editor.state.value.cursor.position)
            listOf(
                EditorIntent.UpdateContent("changed"),
                EditorIntent.Paste("paste"),
                EditorIntent.DeleteLine,
                EditorIntent.Undo,
                EditorIntent.FormatDocument,
                EditorIntent.Save,
                EditorIntent.SaveAs("/project/Copy.java"),
                EditorIntent.OpenFindBar(withReplace = true),
                EditorIntent.UpdateFindQuery("Item"),
                EditorIntent.ReplaceAll,
            ).forEach { editor.perform(it) }
            val state = editor.state.value
            assertEquals(text, state.content)
            assertFalse(state.findReplaceState.showReplace)
            assertEquals(1, state.findReplaceState.matches.size)
            assertFalse(state.activeTab!!.isDirty)
            assertNull(editor.renameSource())
            val back = requireNotNull(navigation.goBack())
            editor.perform(EditorIntent.NavigateTo(back.filePath, back.position, fromHistory = true))
            assertEquals(DocumentUri.file(path), editor.state.value.activeDocumentUri)
            assertEquals(draft, editor.state.value.content)
            assertEquals(caret, editor.state.value.cursor.position)
            val forward = requireNotNull(navigation.goForward())
            assertEquals(document, forward.library)
            editor.perform(jump.copy(fromHistory = true))
            assertEquals(2, editor.state.value.tabs.size)
            assertEquals(listOf(path), navigation.getRecentFiles().map { it.filePath })
            coVerify(exactly = 1) { registry.libraryContent(document) }
            coVerify(exactly = 0) { registry.notifyDocumentOpened(document.tabUri.value, any(), any()) }
            coVerify(exactly = 0) { files.writeText(any(), any(), any()) }
        }

    @Test
    fun csharpLibraryKeepsTheExactOverloadAndClosesItsServerBuffer() =
        runTest {
            val file = LibraryDocument("roslyn", "file:///tmp/MetadataAsSource/Thing.cs", "csharp")
            val source = "public class Thing {\n    public void Run() {}\n}"
            val caret = TextPosition(1, 16)
            coEvery { registry.libraryContent(file) } returns source
            editor.perform(EditorIntent.NavigateTo(file.displayPath, caret, library = file))
            assertEquals("csharp", editor.state.value.languageId.value)
            assertEquals(caret, editor.state.value.cursor.position)
            editor.perform(EditorIntent.UpdateContent("changed"))
            editor.perform(EditorIntent.Save)
            assertEquals(source, editor.state.value.content)
            editor.perform(EditorIntent.CloseTab(0))
            coVerify(exactly = 1) { registry.openLibrary(file, source) }
            coVerify(exactly = 1) { registry.closeLibrary(file) }
            coVerify(exactly = 0) { files.writeText(any(), any(), any()) }
        }

    @Test
    fun backToTheFirstCharacterPreservesTheExactCaret() =
        runTest {
            editor.perform(jump.copy(position = TextPosition.Zero))
            assertEquals(position, editor.state.value.cursor.position)
            editor.perform(EditorIntent.MoveCursor(TextPosition.Zero))
            editor.perform(EditorIntent.NavigateTo("/project/Example.java", TextPosition.Zero))
            val back = requireNotNull(navigation.goBack())
            assertEquals(document, back.library)
            editor.perform(jump.copy(position = back.position, fromHistory = true, library = back.library))
            assertEquals(TextPosition.Zero, editor.state.value.cursor.position)
        }

    @Test
    fun onlyTheChosenBuildLoadsAndIdenticalUrisStaySeparate() =
        runTest {
            val other = document.copy(owner = "build-two")
            val local = Location("file:///p/Item.java", TextRange(position, position))
            val remote = Location(document.uri, local.range, document)
            coEvery { registry.provideDefinition(any(), any()) } returns listOf(local, remote)
            coEvery { registry.libraryContent(other) } returns "class Other {}"
            val model = NavigationViewModel(navigation)
            model.processIntent(NavigationIntent.GoToDeclaration("/p/Main.java", 0, 1))
            val groups = requireNotNull(model.state.value.usagesResult).groups
            assertEquals(2, groups.size)
            coVerify(exactly = 0) { registry.libraryContent(any()) }
            model.processIntent(NavigationIntent.SelectUsage(groups.last().usages.single()))
            val effect = assertIs<NavigationEffect.NavigateTo>(model.effects.first())
            assertEquals(document, effect.library)
            editor.perform(jump.copy(library = effect.library))
            editor.perform(jump.copy(library = other, position = TextPosition.Zero))
            assertEquals(
                listOf(document, other),
                editor.state.value.tabs
                    .map { it.library },
            )
            assertEquals("class Other {}", editor.state.value.content)
        }

    @Test
    fun missingContentAndSupersededRequestsNeverReplaceTheCurrentBuffer() =
        runTest {
            coEvery { registry.libraryContent(document) } returns null
            editor.perform(jump)
            assertIs<EditorEffect.ShowError>(editor.effects.first())
            assertTrue(navigation.getRecentLocations().isEmpty())
            val pending = CompletableDeferred<String>()
            coEvery { registry.libraryContent(document) } coAnswers { pending.await() }
            editor.perform(jump)
            editor.perform(EditorIntent.OpenFile("/p/Other.java"))
            pending.complete(text)
            assertEquals(
                "Other.java",
                editor.state.value.tabs
                    .single()
                    .name,
            )
            assertFalse(navigation.canGoBack())
        }

    @Test
    fun decompiledTypesUseUniqueDeclarationsAndPreserveReportedPositions() {
        val guid = LibraryDocument("ilspy", "file:///tmp/jetaprog-decompiled/System.Guid.cs", "csharp")
        val source = "// header\nnamespace System;\npublic readonly struct Guid {}"
        assertEquals(TextPosition(2, 23), guid.libraryPosition(source, TextPosition.Zero))
        val body = "// header\npublic @interface Item {}"
        assertEquals(TextPosition(1, 18), document.libraryPosition(body, TextPosition.Zero))
        assertEquals(position, document.libraryPosition(body, position))
        assertEquals(TextPosition.Zero, document.libraryPosition("$body\n$body", TextPosition.Zero))
    }
}
