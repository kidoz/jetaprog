package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.lsp.protocol.TextDocumentEdit
import su.kidoz.jetaprog.lsp.protocol.VersionedTextDocumentIdentifier
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.PlatformApi
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.WorkspaceEditListener
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Covers the code-action path into the quick-fix popup.
 *
 * No bundled provider produces code actions yet, so these tests stand in for a
 * language server and pin the contract the editor relies on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelQuickFixTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()
    private val languageRegistry = mockk<LanguageRegistry>(relaxed = true)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } returns Result.success("fun main() {}\n")
        coEvery { fileSystem.writeText(any(), any(), any()) } returns Result.success(Unit)
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun openEditor(): EditorViewModel {
        val viewModel =
            EditorViewModel(
                fileSystem = fileSystem,
                settingsService = settingsService,
                languageRegistry = languageRegistry,
            )
        viewModel.dispatch(EditorIntent.OpenFile("/project/src/Main.kt"))
        viewModel.state.first { it.tabs.isNotEmpty() }
        return viewModel
    }

    @Test
    fun javaLevelFixesUseLiveSourceAndUndoAsOneEdit() =
        runTest {
            val path = "/project/lib/src/Test.java"
            val level = LanguageLevel("8", false, "Gradle", "lib", "main")
            val settings = AllSettings.DEFAULT.let { it.copy(editor = it.editor.copy(autoSave = false)) }
            every { settingsService.getCurrentSettings() } returns settings
            every { settingsService.settings } returns MutableStateFlow(settings)
            val editor = EditorViewModel(fileSystem, settingsService, javaLevel = { if (it == path) level else null })
            editor.perform(EditorIntent.OpenFile(path))
            val source = "class A { void f() { var x = 1; } }"
            editor.perform(EditorIntent.UpdateContent(source))
            editor.perform(EditorIntent.MoveCursor(TextPosition(0, source.indexOf("var") + 1)))
            val menu = editor.perform(EditorIntent.RequestQuickFixes).quickFixState
            assertTrue(menu.isVisible)
            assertEquals("Replace var with int", menu.fixes.first().title)
            assertEquals(2, menu.fixes.size)
            val edited = editor.perform(EditorIntent.ApplyQuickFix(0))
            assertEquals(source.replace("var", "int"), edited.content)
            assertFalse(edited.quickFixState.isVisible)
            assertEquals(source, editor.perform(EditorIntent.Undo).content)
            editor.perform(EditorIntent.RequestQuickFixes)
            val changed = editor.perform(EditorIntent.UpdateContent("// $source"))
            assertFalse(changed.quickFixState.isVisible)
            assertEquals("// $source", editor.perform(EditorIntent.ApplyQuickFix(0)).content)
            editor.dispose()
        }

    @Test
    fun javaApiFixUsesBuildReleaseAndUndoesAsOneEdit() =
        runTest {
            var level = LanguageLevel("21", false, "Project override", ".", "main", platformApi = PlatformApi(8))
            val source = "class Names { Object list = java.util.List.of(1, 2); }"
            val settings = AllSettings.DEFAULT.let { it.copy(editor = it.editor.copy(autoSave = false)) }
            every { settingsService.getCurrentSettings() } returns settings
            every { settingsService.settings } returns MutableStateFlow(settings)
            val editor = EditorViewModel(fileSystem, settingsService, javaLevel = { level })
            try {
                editor.perform(EditorIntent.OpenFile("/project/Names.java"))
                editor.perform(EditorIntent.UpdateContent(source))
                val caret = TextPosition(0, source.indexOf("of(") + 1)
                editor.perform(EditorIntent.MoveCursor(caret))
                val menu = editor.perform(EditorIntent.RequestQuickFixes).quickFixState
                assertTrue(
                    menu.fixes
                        .single()
                        .title
                        .contains("List.of"),
                )
                val edited = editor.perform(EditorIntent.ApplyQuickFix(0))
                assertTrue(edited.content.contains("unmodifiableList(java.util.Arrays.asList(1, 2))"))
                assertEquals(source, editor.perform(EditorIntent.Undo).content)
                editor.perform(EditorIntent.MoveCursor(caret))
                assertTrue(editor.perform(EditorIntent.RequestQuickFixes).quickFixState.isVisible)
                level = level.copy(platformApi = PlatformApi(11))
                assertEquals(source, editor.perform(EditorIntent.ApplyQuickFix(0)).content)
                assertFalse(editor.perform(EditorIntent.RequestQuickFixes).quickFixState.isVisible)
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun streamToListFixIsOfferedOnlyBelowItsApiRelease() =
        runTest {
            var level = LanguageLevel("11", false, "Gradle", ".", "test", platformApi = PlatformApi(11))
            val source = "class C { Object result = java.util.stream.Stream.of(1, 2).toList(); }"
            coEvery { fileSystem.readText(any(), any()) } returns Result.success(source)
            val editor = EditorViewModel(fileSystem, settingsService, javaLevel = { level })
            try {
                editor.perform(EditorIntent.OpenFile("/project/src/test/C.java"))
                val caret = TextPosition(0, source.indexOf("toList") + 1)
                editor.perform(EditorIntent.MoveCursor(caret))
                val menu = editor.perform(EditorIntent.RequestQuickFixes).quickFixState
                assertTrue(
                    menu.fixes
                        .single()
                        .title
                        .contains("unmodifiable list"),
                )
                val edited = editor.perform(EditorIntent.ApplyQuickFix(0))
                assertTrue(edited.content.contains("collect(java.util.stream.Collectors.toList())"))
                assertEquals(source, editor.perform(EditorIntent.Undo).content)
                level = level.copy(version = "16", platformApi = PlatformApi(16))
                editor.perform(EditorIntent.MoveCursor(caret))
                assertFalse(editor.perform(EditorIntent.RequestQuickFixes).quickFixState.isVisible)
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun recordOffersEditorLevelAndOnlyApplicablePreviewWithoutChangingSource() =
        runTest {
            val code = "public record Point(int x) {}"
            coEvery { fileSystem.readText(any(), any()) } returns Result.success(code)
            var level = LanguageLevel("8", false, "Gradle", "lib", "test")
            val editor = EditorViewModel(fileSystem, settingsService, javaLevel = { level })
            editor.perform(EditorIntent.OpenFile("/project/lib/src/test/Point.java"))
            editor.perform(EditorIntent.MoveCursor(TextPosition(0, code.indexOf("record"))))
            val menu = editor.perform(EditorIntent.RequestQuickFixes).quickFixState
            assertTrue(
                menu.fixes
                    .single()
                    .title
                    .contains("Java 16"),
            )
            assertEquals(code, editor.perform(EditorIntent.ApplyQuickFix(0)).content)

            fun suggestion(
                version: Int,
                preview: Boolean = false,
            ) = EditorEffect.SuggestJavaLevel("lib", version, preview)
            assertEquals(suggestion(16), editor.effects.first { it is EditorEffect.SuggestJavaLevel })
            level = level.copy(version = "15")
            val preview = editor.perform(EditorIntent.RequestQuickFixes).quickFixState
            assertTrue(preview.fixes[1].title.contains("Java 15 preview"))
            editor.perform(EditorIntent.ApplyQuickFix(1))
            assertEquals(suggestion(15, true), editor.effects.first { it is EditorEffect.SuggestJavaLevel })
            level = level.copy(preview = true)
            assertFalse(editor.perform(EditorIntent.RequestQuickFixes).quickFixState.isVisible)
            editor.dispose()
        }

    @Test
    fun startingAPreviewDismissesOldFixesAndAllowsFreshOnesAfterCancel() =
        runTest {
            val vm = openEditor()
            try {
                val uri = checkNotNull(vm.state.value.activeDocumentUri)
                val edit = TextEdit(TextRange(TextPosition.Zero, TextPosition(0, 3)), "val")
                val action = CodeAction("Update", edit = WorkspaceEdit(changes = mapOf(uri.value to listOf(edit))))
                coEvery { languageRegistry.provideCodeActions(any(), any(), any()) } returns listOf(action)
                assertTrue(vm.perform(EditorIntent.RequestQuickFixes).quickFixState.isVisible)
                val draft = ReplacementPreview(3, 0, "x", 1, 1)
                val pending = vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
                assertFalse(pending.quickFixState.isVisible)
                assertFalse(vm.perform(EditorIntent.RequestQuickFixes).quickFixState.isVisible)
                assertEquals(draft, vm.perform(EditorIntent.ApplyQuickFix(0)).activeTab?.replacementPreview)
                vm.perform(EditorIntent.SetReplacementPreview(uri, 1, null))
                assertEquals(pending.content, vm.perform(EditorIntent.ApplyQuickFix(0)).content)
                vm.perform(EditorIntent.RequestQuickFixes)
                assertEquals("val main() {}\n", vm.perform(EditorIntent.ApplyQuickFix(0)).content)
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun pendingBackgroundPreviewRejectsTheEntireWorkspaceEditBeforeAnyWrite() =
        runTest {
            val listener = slot<WorkspaceEditListener>()
            every { languageRegistry.onWorkspaceEdit(capture(listener)) } returns mockk()
            val vm = openEditor()
            try {
                val uri = checkNotNull(vm.state.value.activeDocumentUri)
                val draft = ReplacementPreview(3, 0, "x", 1, 1)
                vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
                vm.perform(EditorIntent.OpenFile("/second.kt"))
                val edit =
                    LspWorkspaceEdit(
                        changes =
                            mapOf(
                                "file:///closed.kt" to listOf(replaceFirst),
                                "file:///second.kt" to listOf(replaceFirst),
                                uri.value to listOf(replaceFirst),
                            ),
                    )
                assertFalse(listener.captured("Rename", edit))
                assertEquals(uri, vm.state.value.activeDocumentUri)
                val active = vm.state.value.activeTab
                assertEquals(draft, active?.replacementPreview)
                assertEquals("fun main() {}\n", vm.openDocumentContent("/second.kt"))
                coVerify(exactly = 0) { fileSystem.writeText(any(), any(), any()) }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun codeActionsAppearAsQuickFixes() =
        runTest {
            val viewModel = openEditor()
            val uri =
                viewModel.state.value.activeDocumentUri!!
                    .value
            coEvery { languageRegistry.provideCodeActions(any(), any(), any()) } returns
                listOf(
                    CodeAction(
                        title = "Add missing braces",
                        edit =
                            WorkspaceEdit(
                                changes =
                                    mapOf(
                                        uri to
                                            listOf(
                                                TextEdit(
                                                    range = TextRange(TextPosition(0, 0), TextPosition(0, 3)),
                                                    newText = "val",
                                                ),
                                            ),
                                    ),
                            ),
                    ),
                )

            viewModel.dispatch(EditorIntent.RequestQuickFixes)
            val state = viewModel.state.first { it.quickFixState.isVisible }

            assertEquals(listOf("Add missing braces"), state.quickFixState.fixes.map { it.title })

            viewModel.dispatch(EditorIntent.ApplyQuickFix(0))
            val applied = viewModel.state.first { !it.quickFixState.isVisible }
            assertEquals("val main() {}\n", applied.content, "the action's edit must be applied")
            viewModel.dispose()
        }

    @Test
    fun deferredActionResolvesOnlyOnSelectionAndRespectsDocumentVersions() =
        runTest {
            val vm = openEditor()
            try {
                val uri = requireNotNull(vm.state.value.activeDocumentUri).value
                val change = TextEdit(TextRange(TextPosition.Zero, TextPosition(0, 3)), "val")
                var calls = 0
                var requiredVersion = 2
                val action =
                    CodeAction(
                        title = "Change declaration",
                        resolveEdit = {
                            calls++
                            WorkspaceEdit(mapOf(uri to listOf(change)), mapOf(uri to requiredVersion))
                        },
                    )
                coEvery { languageRegistry.provideCodeActions(any(), any(), any()) } returns listOf(action)
                vm.perform(EditorIntent.RequestQuickFixes)
                assertEquals(0, calls)
                vm.perform(EditorIntent.ApplyQuickFix(0))
                assertEquals(1, calls)
                assertEquals("fun main() {}\n", vm.state.value.content)
                requiredVersion = 1
                vm.perform(EditorIntent.RequestQuickFixes)
                vm.perform(EditorIntent.ApplyQuickFix(0))
                assertEquals(2, calls)
                assertEquals("val main() {}\n", vm.state.value.content)
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun multiFileCodeActionsAreApplied() =
        runTest {
            val viewModel = openEditor()
            val uri =
                viewModel.state.value.activeDocumentUri!!
                    .value
            val edit = TextEdit(range = TextRange(TextPosition(0, 0), TextPosition(0, 3)), newText = "val")
            coEvery { languageRegistry.provideCodeActions(any(), any(), any()) } returns
                listOf(
                    CodeAction(
                        title = "Rename across files",
                        edit =
                            WorkspaceEdit(
                                changes = mapOf(uri to listOf(edit), "file:///other/File.kt" to listOf(edit)),
                            ),
                    ),
                )

            viewModel.dispatch(EditorIntent.RequestQuickFixes)
            viewModel.state.first { it.quickFixState.isVisible }
            viewModel.dispatch(EditorIntent.ApplyQuickFix(0))
            viewModel.state.first { !it.quickFixState.isVisible }

            assertEquals("val main() {}\n", viewModel.state.value.content)
            coVerify { fileSystem.writeText("/other/File.kt", "val main() {}\n", any()) }
            viewModel.dispose()
        }

    @Test
    fun quickFixPopupClosesWithoutApplying() =
        runTest {
            val viewModel = openEditor()
            val uri =
                viewModel.state.value.activeDocumentUri!!
                    .value
            coEvery { languageRegistry.provideCodeActions(any(), any(), any()) } returns
                listOf(
                    CodeAction(
                        title = "Some fix",
                        edit =
                            WorkspaceEdit(
                                changes =
                                    mapOf(
                                        uri to
                                            listOf(
                                                TextEdit(
                                                    range = TextRange(TextPosition(0, 0), TextPosition(0, 3)),
                                                    newText = "val",
                                                ),
                                            ),
                                    ),
                            ),
                    ),
                )
            viewModel.dispatch(EditorIntent.RequestQuickFixes)
            viewModel.state.first { it.quickFixState.isVisible }

            viewModel.dispatch(EditorIntent.DismissQuickFixes)

            assertFalse(viewModel.state.value.quickFixState.isVisible)
            assertTrue(
                viewModel.state.value.content
                    .startsWith("fun main()"),
                "content must be unchanged",
            )
            viewModel.dispose()
        }

    @Test
    fun caretLandsAfterAnAcceptedCompletion() =
        runTest {
            coEvery { fileSystem.readText(any(), any()) } returns Result.success("val x = wid\n")
            val viewModel = openEditor()
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(0, 11)))

            viewModel.dispatch(
                EditorIntent.ApplyCompletion(
                    CompletionItem(label = "widget", insertText = "widget"),
                ),
            )

            val state = viewModel.state.first { it.content.contains("widget") }
            assertEquals("val x = widget\n", state.content)
            // Caret sits after the inserted word, ready for the next keystroke.
            assertEquals(TextPosition(0, 14), state.cursor.position)
            viewModel.dispose()
        }

    private val replaceFirst = LspTextEdit(LspRange(LspPosition(0, 0), LspPosition(0, 3)), "var")

    @Test
    fun staleEditCannotChangeAnOpenBufferOrWriteAnotherFile() =
        runTest {
            val listener = slot<WorkspaceEditListener>()
            every { languageRegistry.onWorkspaceEdit(capture(listener)) } returns mockk()
            val vm = openEditor()
            try {
                val uri =
                    vm.state.value.activeDocumentUri!!
                        .value
                vm.perform(EditorIntent.UpdateContent("val local = 1"))

                fun edit(version: Int) =
                    TextDocumentEdit(VersionedTextDocumentIdentifier(uri, version), listOf(replaceFirst))
                val stale =
                    LspWorkspaceEdit(
                        changes = mapOf("file:///other.kt" to listOf(replaceFirst)),
                        documentChanges = listOf(edit(1)),
                    )
                assertFalse(listener.captured(null, stale))
                assertEquals("val local = 1", vm.state.value.content)
                coVerify(exactly = 0) { fileSystem.writeText(any(), any(), any()) }
                assertTrue(listener.captured(null, LspWorkspaceEdit(documentChanges = listOf(edit(2)))))
                assertEquals("var local = 1", vm.state.value.content)
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun laterWriteFailureRestoresEarlierFilesAndLeavesBuffersUntouched() =
        runTest {
            val listener = slot<WorkspaceEditListener>()
            every { languageRegistry.onWorkspaceEdit(capture(listener)) } returns mockk()
            val vm = openEditor()
            var first = "val a = 1"
            coEvery { fileSystem.readText("/a.kt", any()) } answers { Result.success(first) }
            coEvery { fileSystem.writeText("/a.kt", any(), any()) } answers {
                first = secondArg()
                Result.success(Unit)
            }
            coEvery { fileSystem.writeText("/b.kt", any(), any()) } returns
                Result.failure(IllegalStateException("Full"))
            try {
                val files =
                    listOf(
                        "file:///a.kt",
                        "file:///b.kt",
                        vm.state.value.activeDocumentUri!!
                            .value,
                    )
                val edit = LspWorkspaceEdit(changes = files.associateWith { listOf(replaceFirst) })
                assertFalse(listener.captured(null, edit))
                assertEquals("val a = 1", first)
                assertEquals("fun main() {}\n", vm.state.value.content)
                coVerify { fileSystem.writeText("/a.kt", "var a = 1", any()) }
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun escapedUriResolvesToTheOpenDirtyBuffer() =
        runTest {
            val listener = slot<WorkspaceEditListener>()
            every { languageRegistry.onWorkspaceEdit(capture(listener)) } returns mockk()
            val vm = openEditor()
            try {
                val file = java.io.File("folder with spaces", "Résumé #100%.kt").absoluteFile
                vm.perform(EditorIntent.OpenFile(file.path))
                vm.perform(EditorIntent.UpdateContent("val local = 1"))
                val uri = file.toURI().toASCIIString()
                val edit = LspWorkspaceEdit(changes = mapOf(uri to listOf(replaceFirst)))
                assertTrue(listener.captured(null, edit))
                assertEquals("var local = 1", vm.openDocumentContent(file.path))
                coVerify(exactly = 0) { fileSystem.writeText(any(), any(), any()) }
            } finally {
                vm.dispose()
            }
        }
}
