package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.observeIdleSaves
import su.kidoz.jetaprog.app.refactoring.RenameOccurrence
import su.kidoz.jetaprog.app.refactoring.RenameOutcome
import su.kidoz.jetaprog.app.refactoring.RenamePlan
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.TextEditData
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.FindToggle
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Regression coverage for document transitions, delayed saves, and completion edits. */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorEditingRegressionTest {
    private fun testEditor(
        autoSave: Boolean = false,
        options: EditorSettings = EditorSettings(autoSave = autoSave),
        liveSettings: MutableStateFlow<AllSettings> = MutableStateFlow(AllSettings(editor = options)),
        active: () -> Boolean = { true },
        beforeWrite: suspend (String) -> Unit = {},
        block: suspend TestScope.(EditorViewModel, MutableMap<String, String>) -> Unit,
    ) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val disk = ConcurrentHashMap(mapOf("/a.kt" to "cat cat", "/b.kt" to "dog dog"))
        val fs = mockk<FileSystem>()
        coEvery { fs.readText(any(), any()) } answers { Result.success(disk.getValue(firstArg())) }
        coEvery { fs.writeText(any(), any(), any()) } coAnswers {
            beforeWrite(firstArg())
            disk[firstArg()] = secondArg()
            Result.success(Unit)
        }
        val settings = mockk<SettingsService>()
        every { settings.getCurrentSettings() } answers { liveSettings.value }
        every { settings.settings } returns liveSettings
        val vm = EditorViewModel(fs, settings, sessionActive = active)
        try {
            block(vm, disk)
        } finally {
            vm.dispose()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun savedSnippetReplacesSelectionLiterallyInOneUndoStep() =
        testEditor { vm, _ ->
            val snippet = "println(\"\$1\")\n\${1:name}"
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.Select(TextRange(TextPosition(0, 0), TextPosition(0, 3))))
            assertEquals("$snippet cat", vm.perform(EditorIntent.InsertText(snippet)).content)
            assertEquals("cat cat", vm.perform(EditorIntent.Undo).content)
        }

    private val draft = ReplacementPreview(3, 0, "draft", 2, 2)

    private val rename =
        RenamePlan(
            symbolName = "cat",
            originPath = "/a.kt",
            originContent = "cat cat",
            occurrences = listOf("/a.kt", "/b.kt").associateWith { listOf(RenameOccurrence(0, 3)) },
        )

    @Test
    fun renameRechecksBackgroundPreviewsBeforeWritingAndRefreshesOnlyAffectedTabs() =
        testEditor { vm, disk ->
            disk["/b.kt"] = "cat dog"
            disk["/c.kt"] = "unrelated"
            vm.perform(EditorIntent.OpenFile("/c.kt"))
            vm.perform(EditorIntent.SetReplacementPreview(DocumentUri.file("/c.kt"), 1, draft))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            val other = DocumentUri.file("/b.kt")
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            assertTrue(vm.canShowRename(rename))
            vm.perform(EditorIntent.SetReplacementPreview(other, 1, draft))
            assertEquals(null, vm.applyRename(rename) { error("A pending target must block every write") })
            assertEquals(other, vm.state.value.activeDocumentUri)
            val active = vm.state.value.activeTab
            assertEquals(draft, active?.replacementPreview)
            assertEquals(null, vm.renameSource())
            vm.perform(EditorIntent.SetReplacementPreview(other, 1, null))
            vm.perform(EditorIntent.SwitchTab(2))
            val outcome = RenameOutcome.Applied(2, 2, "fox cat")
            assertEquals(
                outcome,
                vm.applyRename(rename) {
                    disk["/a.kt"] = "fox cat"
                    disk["/b.kt"] = "fox dog"
                    outcome
                },
            )
            assertEquals("fox cat", vm.state.value.content)
            assertFalse(checkNotNull(vm.state.value.activeTab).isDirty)
            assertEquals("fox dog", vm.openDocumentContent("/b.kt"))
            val unrelated = vm.state.value.tabs[0]
            assertEquals(draft, unrelated.replacementPreview)
            assertEquals("cat cat", vm.perform(EditorIntent.Undo).content)
            assertTrue(checkNotNull(vm.state.value.activeTab).isDirty)
            assertEquals("fox cat", disk["/a.kt"])
        }

    @Test
    fun renameStopsWhenAnalysisBecomesStaleOrATargetIsDirty() =
        testEditor { vm, _ ->
            val uri = DocumentUri.file("/a.kt")
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            assertEquals("cat cat", vm.renameSource()?.content)
            vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            assertFalse(vm.canShowRename(rename))
            vm.perform(EditorIntent.SetReplacementPreview(uri, 1, null))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            assertEquals(null, vm.applyRename(rename) { error("The active tab changed") })
            vm.perform(EditorIntent.UpdateContent("edited elsewhere"))
            vm.perform(EditorIntent.SwitchTab(0))
            assertFalse(vm.canShowRename(rename))
            vm.perform(EditorIntent.UpdateContent("new source"))
            assertEquals(null, vm.applyRename(rename) { error("The source changed") })
        }

    @Test
    fun pendingPreviewPausesSearchAndRetainsInputsForRetry() =
        testEditor { vm, disk ->
            val uri = DocumentUri.file("/a.kt")
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.OpenFindBar(withReplace = true))
            vm.perform(EditorIntent.UpdateFindQuery("cat"))
            vm.perform(EditorIntent.UpdateReplaceText("fox"))
            val pending = vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            assertFalse(pending.findReplaceState.isVisible)
            assertTrue(pending.findReplaceState.matches.isEmpty())
            val commands =
                listOf(
                    EditorIntent.OpenFindBar(),
                    EditorIntent.UpdateFindQuery("a"),
                    EditorIntent.UpdateReplaceText("b"),
                    EditorIntent.ToggleFindOption(FindToggle.WHOLE_WORD),
                    EditorIntent.FindNext,
                    EditorIntent.FindPrevious,
                    EditorIntent.ReplaceCurrent,
                    EditorIntent.ReplaceAll,
                    EditorIntent.Find("cat"),
                    EditorIntent.Replace("cat", "dog", all = true),
                )
            for (command in commands) {
                val state = vm.perform(command)
                assertEquals(pending.findReplaceState, state.findReplaceState)
                assertEquals(draft, state.activeTab?.replacementPreview)
                assertEquals(pending.documentVersion, state.documentVersion)
                assertEquals("cat cat", state.content)
            }
            vm.perform(EditorIntent.SetReplacementPreview(uri, 1, null))
            val resumed = vm.perform(EditorIntent.OpenFindBar(withReplace = true)).findReplaceState
            assertEquals("cat", resumed.query)
            assertEquals("fox", resumed.replaceText)
            assertEquals(2, resumed.matches.size)
            assertEquals("fox fox", vm.perform(EditorIntent.ReplaceAll).content)
            assertEquals("cat cat", vm.perform(EditorIntent.Undo).content)
            assertEquals("cat cat", disk["/a.kt"])
        }

    @Test
    fun jumpingIntoAPreviewRequestsReviewBeforeMovingTheCaret() =
        testEditor { vm, _ ->
            val uri = DocumentUri.file("/a.kt")
            val warnings = mutableListOf<String>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.effects.collect { if (it is EditorEffect.ShowNotification) warnings += it.message }
            }
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.Select(TextRange(TextPosition(0, 0), TextPosition(0, 3)), reversed = true))
            val pending = vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            vm.perform(EditorIntent.GoToDefinition)
            assertTrue(warnings.last().contains("before going to a definition"))
            val target = TextPosition(0, 5)
            val jump = EditorIntent.NavigateTo("/a.kt", target)
            vm.perform(EditorIntent.NavigateTo("/b.kt", target))
            assertEquals("fox fox", vm.perform(EditorIntent.Replace("dog", "fox", all = true)).content)
            val reviewed = vm.perform(jump)
            assertEquals(uri, reviewed.activeDocumentUri)
            assertEquals(pending.cursor, reviewed.cursor)
            assertEquals(draft, reviewed.activeTab?.replacementPreview)
            assertFalse(reviewed.findReplaceState.isVisible)
            assertTrue(warnings.last().contains("before jumping to a location"))
            vm.perform(EditorIntent.SetReplacementPreview(uri, 1, null))
            assertEquals(target, vm.perform(jump).cursor.position)
        }

    @Test
    fun replacementPausesPendingAutosaveUntilCancellation() =
        testEditor(autoSave = true) { vm, disk ->
            val uri = DocumentUri.file("/a.kt")
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            val version = vm.perform(EditorIntent.UpdateContent("edited\n")).documentVersion
            vm.perform(EditorIntent.SetReplacementPreview(uri, version, draft))
            vm.perform(EditorIntent.AutoSave(uri, version))
            advanceUntilIdle()
            assertEquals("cat cat", disk["/a.kt"])
            assertTrue(vm.state.value.hasUnsavedChanges)
            vm.perform(EditorIntent.SetReplacementPreview(uri, version, null))
            vm.state.first { !it.hasUnsavedChanges }
            assertEquals("edited\n", disk["/a.kt"])
        }

    @Test
    fun previewIsTransientAndCloseTargetsThePendingTab() =
        testEditor { vm, disk ->
            val uri = DocumentUri.file("/a.kt")
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            val pending = vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            assertTrue(pending.hasUnsavedChanges)
            assertFalse(checkNotNull(pending.activeTab).isDirty)
            assertFalse(Json.encodeToString(pending.tabs).contains("draft"))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            val reviewed = vm.perform(EditorIntent.CloseTab(0))
            assertEquals(uri, reviewed.activeDocumentUri)
            assertEquals(draft, reviewed.activeTab?.replacementPreview)
            assertEquals(2, reviewed.tabs.size)
            vm.perform(EditorIntent.CloseOtherTabs(0))
            assertEquals(1, vm.state.value.tabs.size)
            vm.perform(EditorIntent.SaveAs("/other.kt"))
            assertFalse(disk.containsKey("/other.kt"))
            vm.perform(EditorIntent.CloseAllTabs(discardChanges = true))
            val reopened = vm.perform(EditorIntent.OpenFile("/a.kt"))
            assertFalse(reopened.hasUnsavedChanges)
            assertEquals(null, reopened.activeTab?.replacementPreview)
        }

    @Test
    fun saveAllSkipsOnlyPendingFilesAndDoesNotConfirmThem() =
        testEditor { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("edited A\n"))
            vm.perform(EditorIntent.SetReplacementPreview(DocumentUri.file("/a.kt"), 2, draft))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.UpdateContent("edited B\n"))
            val state = vm.perform(EditorIntent.SaveAll)
            assertEquals("cat cat", disk["/a.kt"])
            assertEquals("edited B\n", disk["/b.kt"])
            assertEquals(draft, state.tabs.first().replacementPreview)
            assertEquals(DocumentUri.file("/b.kt"), state.activeDocumentUri)
            assertTrue(state.hasUnsavedChanges)
        }

    @Test
    fun staleDraftCannotOverwriteAReloadedFile() =
        testEditor { vm, disk ->
            val uri = DocumentUri.file("/a.kt")
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            disk["/a.kt"] = "x"
            vm.perform(EditorIntent.ReloadFile("/a.kt"))
            val pending = vm.perform(EditorIntent.SwitchTab(0))
            assertEquals("cat cat", pending.content)
            assertEquals(draft, pending.activeTab?.replacementPreview)
            val change = checkNotNull(pending.activeTab?.diskChange)
            assertEquals("x", change.content)
            assertFalse(Json.encodeToString(pending.tabs).contains("diskChange"))
            vm.perform(EditorIntent.ReloadComparedFile(uri, pending.documentVersion, draft, change))
            vm.perform(EditorIntent.SwitchTab(1))
            // Use offsets valid even in the shorter file, so the version check must reject the late update.
            vm.perform(EditorIntent.SetReplacementPreview(uri, 1, draft.copy(sourceAnchor = 1)))
            val restored = vm.perform(EditorIntent.SwitchTab(0))
            assertEquals("x", restored.content)
            assertEquals(null, restored.activeTab?.replacementPreview)
        }

    @Test
    fun undoRestoresTheSelectionDirectionAndSeparatesPasteFromTyping() =
        testEditor { vm, _ ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            val range = TextRange(TextPosition.Zero, TextPosition(0, 3))
            for (reversed in listOf(true, false)) {
                val selected = vm.perform(EditorIntent.Select(range, reversed)).cursor
                vm.perform(EditorIntent.UpdateContent("東京 cat", coalesceUndo = false))
                vm.perform(EditorIntent.MoveCursor(TextPosition(0, 2)))
                vm.perform(EditorIntent.UpdateContent("東京! cat"))
                assertEquals("東京 cat", vm.perform(EditorIntent.Undo).content)
                val restored = vm.perform(EditorIntent.Undo)
                assertEquals("cat cat", restored.content)
                assertEquals(selected, restored.cursor)
                val redo = vm.perform(EditorIntent.Redo)
                assertEquals(TextPosition(0, 2), redo.cursor.position)
                assertFalse(redo.cursor.hasSelection)
                vm.perform(EditorIntent.Undo)
            }
        }

    @Test
    fun undoAndRedoTrackTheSavedTextAcrossRapidEditsAndTabSwitches() =
        testEditor { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("first\n"))
            vm.perform(EditorIntent.Save)
            vm.perform(EditorIntent.UpdateContent("second\n"))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.SwitchTab(0))

            val saved = vm.perform(EditorIntent.Undo)
            assertEquals("first\n", saved.content)
            assertFalse(saved.tabs.first().isDirty)
            assertEquals(true, vm.perform(EditorIntent.Undo).activeTab?.isDirty)
            assertEquals(false, vm.perform(EditorIntent.Redo).activeTab?.isDirty)
            assertEquals(true, vm.perform(EditorIntent.Redo).activeTab?.isDirty)
            vm.perform(EditorIntent.Undo)
            val closed = vm.perform(EditorIntent.CloseTab(0))
            assertEquals("b.kt", closed.tabs.single().name)
            assertEquals("first\n", disk["/a.kt"])
        }

    @Test
    fun saveAsKeepsTheNewFileAsTheUndoBoundary() =
        testEditor { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("copy\n"))
            vm.perform(EditorIntent.SaveAs("/copy.kt"))
            vm.perform(EditorIntent.UpdateContent("new\n"))
            val saved = vm.perform(EditorIntent.Undo)
            assertEquals(disk["/copy.kt"], saved.content)
            assertEquals(false, saved.activeTab?.isDirty)
            assertEquals(true, vm.perform(EditorIntent.Undo).activeTab?.isDirty)
            assertEquals(false, vm.perform(EditorIntent.Redo).activeTab?.isDirty)
            assertEquals("cat cat", disk["/a.kt"])
        }

    @Test
    fun openingFileRefreshesReplacementMatches() =
        testEditor { vm, _ ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.OpenFindBar(true))
            vm.perform(EditorIntent.UpdateFindQuery("cat"))
            vm.perform(EditorIntent.UpdateReplaceText("fox"))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            assertTrue(
                vm.state.value.findReplaceState.matches
                    .isEmpty(),
            )
            vm.perform(EditorIntent.ReplaceAll)
            assertEquals("dog dog", vm.state.value.content)
            vm.perform(EditorIntent.SwitchTab(0))
            vm.perform(EditorIntent.ReplaceCurrent)
            assertEquals("fox cat", vm.state.value.content)
        }

    @Test
    fun launchWaitsForEveryWriteAndCoalescesFocusSaves() {
        val writing = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writes = mutableListOf<String>()
        testEditor(autoSave = true, beforeWrite = { path ->
            writes.add(path)
            if (path == "/b.kt") {
                writing.complete(Unit)
                release.await()
            }
        }) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("first"))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.UpdateContent("second"))
            val launch =
                async {
                    check(vm.saveBeforeLaunch { error("Unexpected prompt") })
                    disk.toMap()
                }
            writing.await()
            vm.requestAutoSave()
            assertFalse(launch.isCompleted)
            release.complete(Unit)
            assertEquals(mapOf("/a.kt" to "first\n", "/b.kt" to "second\n"), launch.await())
            advanceUntilIdle()
            assertEquals(listOf("/a.kt", "/b.kt"), writes)
            assertEquals(DocumentUri.file("/b.kt"), vm.state.value.activeDocumentUri)
        }
    }

    @Test
    fun conflictAndUnconfirmedReplacementBlockLaunch() =
        testEditor(autoSave = true) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.SetReplacementPreview(DocumentUri.file("/a.kt"), 1, draft))
            assertFalse(vm.saveBeforeLaunch { error("Unexpected prompt") })
            assertEquals("cat cat", disk["/a.kt"])
            vm.perform(EditorIntent.SetReplacementPreview(DocumentUri.file("/a.kt"), 1, null))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.UpdateContent("local"))
            disk["/b.kt"] = "external"
            assertFalse(vm.saveBeforeLaunch { error("Unexpected prompt") })
            assertEquals("local", vm.state.value.content)
            assertTrue(
                vm.state.value.activeTab!!
                    .isDirty,
            )
            assertEquals("external", disk["/b.kt"])
        }

    @Test
    fun manualModeRequiresConsentOnlyForDirtyLaunch() =
        testEditor { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            assertTrue(vm.saveBeforeLaunch { error("Clean editor") })
            vm.perform(EditorIntent.UpdateContent("manual"))
            vm.requestAutoSave()
            advanceUntilIdle()
            assertFalse(vm.saveBeforeLaunch { false })
            assertEquals("cat cat", disk["/a.kt"])
            assertTrue(vm.saveBeforeLaunch { true })
            assertEquals("manual\n", disk["/a.kt"])
        }

    @Test
    fun changingTriggersCancelsPendingWritesAndReschedulesDirtyFiles() {
        val settings = MutableStateFlow(AllSettings())
        testEditor(liveSettings = settings) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("pending"))
            advanceTimeBy(500)
            settings.value = AllSettings(editor = EditorSettings(autoSaveAfterEdit = false))
            advanceTimeBy(2000)
            assertEquals("cat cat", disk["/a.kt"])
            settings.value = AllSettings(editor = EditorSettings(autoSaveDelayMs = 200))
            advanceTimeBy(199)
            assertEquals("cat cat", disk["/a.kt"])
            vm.state.first { !it.hasUnsavedChanges }
            assertEquals("pending\n", disk["/a.kt"])
        }
    }

    @Test
    fun writeFailureKeepsTheDraftAndAllowsRetry() {
        var writable = false
        testEditor(autoSave = true, beforeWrite = { check(writable) { "Read only" } }) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("pending  "))
            assertFalse(vm.saveBeforeLaunch { true })
            assertEquals("pending  ", vm.state.value.content)
            assertEquals("cat cat", disk["/a.kt"])
            writable = true
            assertTrue(vm.saveBeforeLaunch { true })
            assertEquals("pending\n", disk["/a.kt"])
        }
    }

    @Test
    fun inactiveProjectCannotSaveOrLaunch() {
        var current = true
        testEditor(autoSave = true, active = { current }) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("stale"))
            vm.requestAutoSave()
            current = false
            advanceUntilIdle()
            assertFalse(vm.saveBeforeLaunch { true })
            assertEquals("cat cat", disk["/a.kt"])
        }
    }

    @Test
    fun idleClockResetsOnActivityAnywhereAndFocusCanBeDisabled() =
        testEditor(
            options = EditorSettings(autoSaveAfterEdit = false, autoSaveOnIdle = true, saveOnFocusLoss = false),
        ) { vm, disk ->
            // Finish real file I/O before virtual time can advance with a dirty tab.
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.SwitchTab(0))
            val activity = MutableStateFlow(0L)
            val observation = backgroundScope.launch { vm.observeIdleSaves(activity) }
            vm.perform(EditorIntent.UpdateContent("first"))
            vm.perform(EditorIntent.SwitchTab(1))
            vm.perform(EditorIntent.UpdateContent("second"))
            vm.requestAutoSave()
            advanceTimeBy(14000)
            activity.value++
            advanceTimeBy(14999)
            assertEquals("cat cat", disk["/a.kt"])
            assertEquals("dog dog", disk["/b.kt"])
            advanceTimeBy(1)
            runCurrent()
            vm.state.first { !it.hasUnsavedChanges }
            assertEquals("first\n", disk["/a.kt"])
            assertEquals("second\n", disk["/b.kt"])
            observation.cancel()
        }

    @Test
    fun focusSavePreservesIndentationAndMultilineStringsWithTimersOff() =
        testEditor(options = EditorSettings(autoSaveAfterEdit = false)) { vm, disk ->
            val raw = "val s = \"\"\"\ncontent   \n\"\"\"\n"
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent(raw))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.UpdateContent("if (ready) {\n    "))
            vm.requestAutoSave()
            vm.state.first { !it.hasUnsavedChanges }
            assertEquals(raw, disk["/a.kt"])
            assertEquals("if (ready) {\n    \n", disk["/b.kt"])
        }

    @Test
    fun automaticSaveDoesNotRemoveTheSpaceJustTypedAtTheCaret() =
        testEditor(autoSave = true) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.MoveCursor(TextPosition(0, 7)))
            vm.perform(EditorIntent.InsertText(" "))
            vm.state.first { !it.hasUnsavedChanges }
            assertEquals("cat cat \n", disk["/a.kt"])
            assertEquals(TextPosition(0, 8), vm.state.value.cursor.position)
        }

    @Test
    fun autoSavePersistsBothTabsWithoutChangingActiveDocument() =
        testEditor(autoSave = true) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("edited A  "))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.UpdateContent("edited B\n"))
            advanceUntilIdle()
            vm.state.first { it.tabs.none { tab -> tab.isDirty } }
            assertEquals("edited A\n", disk["/a.kt"])
            assertEquals("edited B\n", disk["/b.kt"])
            assertEquals(DocumentUri.file("/b.kt"), vm.state.value.activeDocumentUri)
            assertEquals("edited B\n", vm.state.value.content)
            vm.perform(EditorIntent.SwitchTab(0))
            assertEquals("edited A\n", vm.state.value.content)
            vm.perform(EditorIntent.Undo)
            assertEquals("edited A  ", vm.state.value.content)
            assertEquals(
                true,
                vm.state.value.activeTab
                    ?.isDirty,
            )
            assertEquals(false, vm.perform(EditorIntent.Redo).activeTab?.isDirty)
        }

    @Test
    fun autoSaveStaysQuietWhileAnExplicitSaveIsAnnounced() =
        testEditor(autoSave = true) { vm, _ ->
            val announcements = mutableListOf<String>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.effects.collect { if (it is EditorEffect.ShowNotification) announcements += it.message }
                }
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("edited A\n"))
            vm.state.first { it.tabs.none { tab -> tab.isDirty } }
            assertEquals(emptyList(), announcements)

            vm.perform(EditorIntent.UpdateContent("edited again\n"))
            vm.perform(EditorIntent.Save)
            assertEquals(listOf("File saved"), announcements)
            collector.cancel()
        }

    @Test
    fun editingAnotherTabDoesNotPostponeFirstTabsSave() =
        testEditor(autoSave = true) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("edited A\n"))
            advanceTimeBy(600)
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            vm.perform(EditorIntent.UpdateContent("edited B\n"))
            advanceTimeBy(401)
            vm.state.first { !it.tabs.first().isDirty }
            assertEquals("edited A\n", disk["/a.kt"])
            assertEquals("dog dog", disk["/b.kt"])
            assertTrue(
                vm.state.value.tabs[1]
                    .isDirty,
            )
        }

    @Test
    fun closedTabsAreNotAutoSaved() =
        testEditor(autoSave = true) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("discarded\n"))
            vm.perform(EditorIntent.CloseTab(0, discardChanges = true))
            advanceUntilIdle()
            assertEquals("cat cat", disk["/a.kt"])
            assertTrue(
                vm.state.value.tabs
                    .isEmpty(),
            )
        }

    @Test
    fun staleAutoSaveDoesNotSaveNewerEditsEarly() =
        testEditor(autoSave = true) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("first\n"))
            val version = vm.state.value.documentVersion
            vm.perform(EditorIntent.UpdateContent("second\n"))
            vm.perform(EditorIntent.AutoSave(DocumentUri.file("/a.kt"), version))
            assertEquals("cat cat", disk["/a.kt"])
            assertTrue(
                vm.state.value.activeTab
                    ?.isDirty == true,
            )
        }

    @Test
    fun backgroundAutoSavePreservesExternalChanges() =
        testEditor(autoSave = true) { vm, disk ->
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.UpdateContent("my edits\n"))
            vm.perform(EditorIntent.OpenFile("/b.kt"))
            disk["/a.kt"] = "external\n"
            advanceUntilIdle()
            vm.state.first { it.error?.contains("changed on disk") == true }
            assertEquals("external\n", disk["/a.kt"])
            assertTrue(
                vm.state.value.tabs
                    .first()
                    .isDirty,
            )
            assertEquals(DocumentUri.file("/b.kt"), vm.state.value.activeDocumentUri)
            assertFalse(vm.state.value.isSaving)
        }

    @Test
    fun completionImportPreservesCrLf() =
        testEditor { vm, disk ->
            disk["/a.kt"] = "package p\r\n\r\nArr"
            vm.perform(EditorIntent.OpenFile("/a.kt"))
            vm.perform(EditorIntent.MoveCursor(TextPosition(2, 3)))
            val edit = TextEditData(TextRange(TextPosition(1, 0), TextPosition(1, 0)), "import foo.ArrayList\r\n")
            vm.perform(
                EditorIntent.ApplyCompletion(CompletionItem(label = "ArrayList", additionalTextEdits = listOf(edit))),
            )
            assertEquals("package p\r\nimport foo.ArrayList\r\n\r\nArrayList", vm.state.value.content)
            assertEquals(TextPosition(3, 9), vm.state.value.cursor.position)
        }
}
