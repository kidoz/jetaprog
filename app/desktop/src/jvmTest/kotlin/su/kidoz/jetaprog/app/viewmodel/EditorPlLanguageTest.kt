package su.kidoz.jetaprog.app.viewmodel

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditorPlLanguageTest {
    private val root = createTempDirectory("pl-language").toRealPath().toFile()
    private val script = root.resolve("script.pl").apply { writeText("use strict;\n") }
    private val facts = root.resolve("facts.PL").apply { writeText("parent(a, b).") }
    private lateinit var editor: EditorViewModel
    private lateinit var registry: LanguageRegistry

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val settings = mockk<SettingsService>()
        val manual = AllSettings(editor = EditorSettings(autoSave = false))
        every { settings.getCurrentSettings() } returns manual
        every { settings.settings } returns MutableStateFlow(manual)
        registry = LanguageRegistry(mockk(), settings)
        editor = EditorViewModel(JvmFileSystem(), settings, languageRegistry = registry, workspacePath = root.path)
    }

    @AfterTest
    fun tearDown() {
        editor.dispose()
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    private fun assertLanguage(expected: LanguageId) {
        val state = editor.state.value
        assertEquals(expected, state.languageId)
        assertEquals(expected.value, registry.openDocuments.value[state.activeDocumentUri?.value])
    }

    @Test
    fun manualChoiceSurvivesEditsTabSwitchesAndReloadUntilReset() =
        runTest {
            val opened = editor.perform(EditorIntent.OpenFile(script.path))
            assertLanguage(LanguageId.PERL)
            assertEquals(TokenType.KEYWORD, opened.tokens.tokenAt(0)?.type)
            editor.perform(EditorIntent.SetActiveLanguage(LanguageId.DOTPROLOG))
            assertLanguage(LanguageId.DOTPROLOG)
            editor.perform(EditorIntent.OpenFile(facts.path))
            editor.perform(EditorIntent.SwitchTab(0))
            script.writeText("use warnings;")
            editor.perform(EditorIntent.ReloadFile(script.path))
            assertLanguage(LanguageId.DOTPROLOG)
            editor.perform(EditorIntent.UpdateContent("print 'edited';"))
            assertLanguage(LanguageId.DOTPROLOG)
            val reset = editor.perform(EditorIntent.SetActiveLanguage(null))
            assertLanguage(LanguageId.PERL)
            assertEquals("print 'edited';", reset.content)
            assertTrue(reset.hasUnsavedChanges)
            assertNull(reset.activeTab?.languageOverride)
            editor.perform(EditorIntent.CloseTab(0, discardChanges = true))
            assertLanguage(LanguageId.DOTPROLOG)
            assertEquals(1, registry.openDocuments.value.size)
        }

    @Test
    fun restoredFilesFollowDiskAndLiveContentUnlessPinnedToCurrentLanguage() =
        runTest {
            editor.perform(EditorIntent.RestoreSession(listOf(script.path, facts.path), 0))
            assertLanguage(LanguageId.PERL)
            facts.writeText("#!/usr/bin/env perl")
            editor.perform(EditorIntent.ReloadFile(facts.path))
            editor.perform(EditorIntent.SwitchTab(1))
            assertLanguage(LanguageId.PERL)
            editor.perform(EditorIntent.UpdateContent("parent(a, b)."))
            assertLanguage(LanguageId.DOTPROLOG)
            editor.perform(EditorIntent.SetActiveLanguage(LanguageId.DOTPROLOG))
            editor.perform(EditorIntent.UpdateContent("use strict;"))
            assertLanguage(LanguageId.DOTPROLOG)
            editor.perform(EditorIntent.SetActiveLanguage(null))
            assertLanguage(LanguageId.PERL)
        }

    @Test
    fun backgroundWorkspaceEditUpdatesTheLanguageOfItsOwnTab() =
        runTest {
            editor.perform(EditorIntent.OpenFile(script.path))
            editor.perform(EditorIntent.OpenFile(facts.path))
            val uri = DocumentUri.file(script.path).value
            val change = LspTextEdit(LspRange(LspPosition(0, 0), LspPosition(0, 11)), "parent(b, a).")
            val edit = LspWorkspaceEdit(changes = mapOf(uri to listOf(change)))
            assertTrue(registry.applyWorkspaceEdit(null, edit))
            assertEquals("dotprolog", registry.openDocuments.value[uri])
            assertEquals(facts.name, requireNotNull(editor.state.value.activeTab).name)
            editor.perform(EditorIntent.SwitchTab(0))
            assertLanguage(LanguageId.DOTPROLOG)
        }

    @Test
    fun virtualDocumentsKeepTheirExplicitLanguage() =
        runTest {
            val uri = DocumentUri("preview://script.pl")
            editor.perform(EditorIntent.OpenVirtualDocument(uri, "script.pl", "preview", LanguageId.PLAIN_TEXT))
            editor.perform(EditorIntent.UpdateContent("use strict;"))
            assertEquals(LanguageId.PLAIN_TEXT, editor.state.value.languageId)
        }

    @Test
    fun saveAsDetectsNewPathAndDropsPreviousOverride() =
        runTest {
            editor.perform(EditorIntent.OpenFile(script.path))
            editor.perform(EditorIntent.SetActiveLanguage(LanguageId.DOTPROLOG))
            editor.perform(EditorIntent.SaveAs(root.resolve("new.pl").path))
            assertLanguage(LanguageId.PERL)
            assertNull(
                editor.state.value.activeTab
                    ?.languageOverride,
            )
            editor.perform(EditorIntent.SaveAs(root.resolve("new.pro").path))
            assertLanguage(LanguageId.DOTPROLOG)
            editor.perform(EditorIntent.SaveAs(root.resolve("Module.pm").path))
            assertLanguage(LanguageId.PERL)
        }
}
