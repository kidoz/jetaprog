package su.kidoz.jetaprog.app.viewmodel

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.debug.DebugPrefsStore
import su.kidoz.jetaprog.app.ui.debug.BreakpointFilter
import su.kidoz.jetaprog.app.ui.debug.BreakpointStatusFilter
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.withTrigger
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class EditorBreakpointTrackingTest {
    private val settings = mockk<SettingsService>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settings.getCurrentSettings() } returns AllSettings()
        every { settings.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun withEditor(block: suspend (EditorViewModel, DebugViewModel, File) -> Unit) =
        runBlocking<Unit> {
            val root = Files.createTempDirectory("EditBreakpoints").toRealPath().toFile()
            val files = JvmFileSystem()
            val service = DebugService(JvmProcessExecutor(), this)
            val debug = DebugViewModel(service, root.path, files)
            val editor = EditorViewModel(files, settings, breakpointModel = { _, _ -> debug })
            try {
                val source = root.resolve("Main.kt")
                source.writeText("a\nb\nc")
                editor.perform(EditorIntent.OpenFile(source.path))
                block(editor, debug, source)
                withTimeout(5_000) { debug.pending.first { it == 0 } }
            } finally {
                editor.dispose()
                debug.dispose()
                service.dispose()
                root.deleteRecursively()
            }
        }

    @Test
    fun reloadInABackgroundTabAndTypingInTheActiveTabMoveIndependentMarkers() =
        withEditor { editor, debug, source ->
            val other = source.resolveSibling("Other.kt")
            other.writeText("one\ntwo")
            editor.perform(EditorIntent.OpenFile(other.path))
            debug.perform(DebugIntent.ToggleBreakpoint(source.path, 2))
            debug.perform(DebugIntent.ToggleBreakpoint(other.path, 2))
            source.writeText("first\na\nb\nc")
            editor.perform(EditorIntent.ReloadFile(source.path))
            assertEquals(
                other.name,
                editor.state.value.activeTab
                    ?.name,
            )
            assertEquals(
                listOf(3, 2),
                debug.state.value.breakpoints
                    .map { it.line },
            )
            editor.perform(EditorIntent.UpdateContent("\none\ntwo"))
            editor.perform(EditorIntent.UpdateContent("first\none\ntwo"))
            assertEquals(
                listOf(3, 3),
                debug.state.value.breakpoints
                    .map { it.line },
            )
            debug.perform(DebugIntent.SetBreakpointCondition(other.path, 3, "changed"))
            editor.perform(EditorIntent.Undo)
            val markers = debug.state.value.breakpoints
            assertEquals(listOf(3, 2), markers.map { it.line })
            assertEquals("changed", markers.last().condition)
        }

    @Test
    fun redoRestoresABreakpointSetOnANewLastLine() =
        withEditor { editor, debug, source ->
            editor.perform(EditorIntent.UpdateContent("a\nb\nc\nd", coalesceUndo = false))
            val added = debug.perform(DebugIntent.ToggleBreakpoint(source.path, 4))
            editor.perform(EditorIntent.Undo)
            assertEquals(emptyList(), debug.state.value.breakpoints)
            editor.perform(EditorIntent.Redo)
            assertEquals(added.breakpoints, debug.state.value.breakpoints)
        }

    @Test
    fun dependenciesFollowSourceMovesPersistAndRejectCyclesOrInvalidTriggers() =
        withEditor { editor, debug, source ->
            val add = DebugIntent.SetBreakpointProperties(source.path, 2, true, false, null, null, true)
            val trigger = debug.perform(add).breakpoints.single()
            val child = add.copy(file = "Other.kt", triggerId = trigger.id)
            val linked = debug.perform(child).breakpoints
            val key = assertNotNull(linked.first().triggerKey)
            assertEquals(key, linked.last().dependsOn)
            assertEquals(
                key,
                debug
                    .dotNetBreakpoints()
                    .lines
                    .last()
                    .dependsOn,
            )
            val cycle = add.copy(create = false, triggerId = linked.last().id)
            assertEquals(linked, debug.perform(cycle).breakpoints)
            assertEquals(linked, debug.perform(cycle.copy(triggerId = trigger.id)).breakpoints)
            assertEquals(linked, debug.perform(add.copy(create = false, temporary = true)).breakpoints)
            editor.perform(EditorIntent.UpdateContent("first\na\nb\nc", coalesceUndo = false))
            withTimeout(5_000) { debug.pending.first { it == 0 } }
            val saved = DebugPrefsStore(JvmFileSystem(), source.parent).load().breakpoints
            assertEquals(linked.first().copy(line = 3), saved.last().trigger(saved))
            val orphan = debug.perform(DebugIntent.RemoveBreakpoint(saved.first().id)).breakpoints.single()
            assertEquals(key, orphan.dependsOn)
            val recreated = debug.perform(add.copy(line = 3)).breakpoints
            assertEquals(null, orphan.trigger(recreated))
            val clear = child.copy(create = false, triggerId = null)
            assertEquals(
                null,
                debug
                    .perform(clear)
                    .breakpoints
                    .first()
                    .dependsOn,
            )
        }

    @Test
    fun reparentingABranchRetainsItsChildrenAndPersistsOnlyTheNewLink() =
        withEditor { _, debug, source ->
            val add = DebugIntent.SetBreakpointProperties(source.path, 1, true, false, null, null, true)
            val root = debug.perform(add).breakpoints.single()
            val middle =
                add.copy(file = "Pay.cs", triggerId = root.id, group = "Cart", condition = "n > 1", hitCount = 3)
            val parent = debug.perform(middle).breakpoints.last()
            debug.perform(add.copy(line = 2, triggerId = parent.id))
            val before = debug.perform(add.copy(line = 3)).breakpoints
            val branch = before[1]
            val leaf = before[2]
            assertEquals(before, debug.perform(branch.withTrigger(leaf)).breakpoints)
            val moved = debug.perform(branch.withTrigger(before.last())).breakpoints
            val key = assertNotNull(moved.last().triggerKey)
            assertEquals(branch.copy(dependsOn = key), moved[1])
            assertEquals(moved[1], leaf.trigger(moved))
            assertEquals(moved, DebugPrefsStore(JvmFileSystem(), source.parent).load().breakpoints)
            val cleared = debug.perform(moved[1].withTrigger(null)).breakpoints
            assertEquals(branch.copy(dependsOn = null), cleared[1])
            assertEquals(cleared[1], leaf.trigger(cleared))
        }

    @Test
    fun triggerHistoryFollowsMovedLinesWithoutRevertingOtherEdits() =
        withEditor { editor, debug, source ->
            val add = DebugIntent.SetBreakpointProperties(source.path, 1, true, false, null, null, true)
            val root = debug.perform(add).breakpoints.single()
            val branch = debug.perform(add.copy(line = 2, triggerId = root.id)).breakpoints.last()
            debug.perform(add.copy(line = 3, triggerId = branch.id))
            val initial = debug.perform(add.copy(file = "Other.kt")).breakpoints
            val moved = debug.perform(initial[1].withTrigger(initial.last())).breakpoints
            val cleared = debug.perform(moved[1].withTrigger(null)).breakpoints
            val edit = cleared[1].withTrigger(null).copy(enabled = false, group = "Review", hitCount = 5)
            val changed = debug.perform(edit).breakpoints
            editor.perform(EditorIntent.UpdateContent("first\na\nb\nc", coalesceUndo = false))
            withTimeout(5_000) { debug.pending.first { it == 0 } }
            val undone = debug.perform(DebugIntent.UndoTrigger).breakpoints
            assertEquals(changed[1].copy(line = 3, dependsOn = moved[1].dependsOn), undone[1])
            assertEquals(undone[1], undone[2].trigger(undone))
            val original = debug.perform(DebugIntent.UndoTrigger).breakpoints
            assertEquals(original.first(), original[1].trigger(original))
            assertEquals(original, DebugPrefsStore(JvmFileSystem(), source.parent).load().breakpoints)
            assertEquals(undone, debug.perform(DebugIntent.RedoTrigger).breakpoints)
            val redone = debug.perform(DebugIntent.RedoTrigger).breakpoints
            assertEquals(changed[1].copy(line = 3), redone[1])
            assertEquals(redone, DebugPrefsStore(JvmFileSystem(), source.parent).load().breakpoints)
            assertEquals(redone, debug.perform(DebugIntent.RedoTrigger).breakpoints)
        }

    @Test
    fun rejectedChangesPreserveRedoAndNewLinksDiscardIt() =
        withEditor { _, debug, source ->
            val add = DebugIntent.SetBreakpointProperties(source.path, 1, true, false, null, null, true)
            val first = debug.perform(add).breakpoints.single()
            debug.perform(add.copy(line = 2))
            val markers = debug.perform(add.copy(line = 3)).breakpoints
            val linked = debug.perform(markers[1].withTrigger(first)).breakpoints
            val undone = debug.perform(DebugIntent.UndoTrigger)
            assertEquals(undone, debug.perform(markers[1].withTrigger(markers[1])))
            assertEquals(undone, debug.perform(markers[1].withTrigger(null)))
            assertEquals(linked, debug.perform(DebugIntent.RedoTrigger).breakpoints)
            debug.perform(DebugIntent.UndoTrigger)
            val alternate = debug.perform(markers[1].withTrigger(markers.last()))
            assertEquals(alternate, debug.perform(DebugIntent.RedoTrigger))
            assertEquals(alternate.triggerHistory, debug.idleState().triggerHistory)
        }

    @Test
    fun triggerHistorySkipsDeletedMarkersAndNeverRetargetsTheirReplacements() =
        withEditor { _, debug, source ->
            val add = DebugIntent.SetBreakpointProperties(source.path, 1, true, false, null, null, true)
            val first = debug.perform(add).breakpoints.single()
            val second = debug.perform(add.copy(line = 2, triggerId = first.id)).breakpoints.last()
            val last = debug.perform(add.copy(line = 3, triggerId = first.id)).breakpoints.last()
            debug.perform(DebugIntent.RemoveBreakpoint(last.id))
            val replacement = debug.perform(add.copy(line = 3)).breakpoints.last()
            val undone = debug.perform(DebugIntent.UndoTrigger).breakpoints
            assertEquals(second.copy(dependsOn = null), undone[1])
            assertEquals(replacement, undone.last())
            debug.perform(DebugIntent.RemoveBreakpoint(first.id))
            val changed = debug.perform(add)
            assertEquals(changed, debug.perform(DebugIntent.RedoTrigger))
            assertEquals(changed, debug.perform(DebugIntent.UndoTrigger))
        }

    @Test
    fun breakpointPresetsSurviveReloadWithoutEditingMarkersOrReplayingStaleActions() =
        withEditor { _, debug, source ->
            val start = debug.perform(DebugIntent.ToggleBreakpoint(source.path, 2))
            val filter = BreakpointFilter("main", source.path, "", BreakpointStatusFilter.ENABLED)
            val save = DebugIntent.SaveBreakpointFilter("  Local  ", filter)
            assertEquals(start, debug.perform(save.copy(name = " ")))
            assertEquals(start, debug.perform(save.copy(filter = BreakpointFilter())))
            val saved = debug.perform(save)
            assertEquals(start.copy(breakpointFilters = mapOf("Local" to filter)), saved)
            assertEquals(saved.breakpointFilters, debug.idleState().breakpointFilters)
            val next = filter.copy(group = "Payments", status = BreakpointStatusFilter.WAITING)
            assertEquals(saved, debug.perform(save.copy(name = "local", filter = next)))
            val reopened = DebugViewModel(debug.debugService, source.parent, JvmFileSystem())
            try {
                withTimeout(5_000) { reopened.pending.first { it == 0 } }
                assertEquals(saved.breakpointFilters, reopened.state.value.breakpointFilters)
                val replace = DebugIntent.SaveBreakpointFilter("Local", next, previous = filter)
                val updated = reopened.perform(replace)
                assertEquals(mapOf("Local" to next), updated.breakpointFilters)
                assertEquals(updated, reopened.perform(replace.copy(filter = filter.copy(text = "stale"))))
                assertEquals(updated, reopened.perform(DebugIntent.RemoveBreakpointFilter("Local", filter)))
                val store = DebugPrefsStore(JvmFileSystem(), source.parent)
                assertEquals(updated.breakpointFilters, store.load().breakpointFilters)
                reopened.perform(DebugIntent.RemoveBreakpointFilter("Local", next))
                val prefs = store.load()
                assertEquals(emptyMap(), prefs.breakpointFilters)
                assertEquals(start.breakpoints, prefs.breakpoints)
            } finally {
                reopened.dispose()
            }
        }

    @Test
    fun breakpointPresetsKeepFavoriteOrderAcrossRenameReplaceAndReload() =
        withEditor { _, debug, source ->
            val api = BreakpointFilter("api")
            val ui = BreakpointFilter("ui")
            debug.perform(DebugIntent.SaveBreakpointFilter("API", api))
            debug.perform(DebugIntent.SaveBreakpointFilter("UI", ui))
            val star = DebugIntent.SetBreakpointFilterFavorite("UI", true, ui)
            val rename = DebugIntent.RenameBreakpointFilter("UI", "  Billing  ", ui)
            debug.perform(star)
            val starred = debug.perform(DebugIntent.SetBreakpointFilterFavorite("API", true, api))
            assertEquals(listOf("UI", "API"), starred.favoriteBreakpointFilters)
            assertEquals(starred, debug.perform(star))
            assertEquals(starred, debug.perform(rename.copy(newName = "  ")))
            assertEquals(starred, debug.perform(rename.copy(newName = "api")))
            assertEquals(starred, debug.perform(rename.copy(previous = api)))
            val renamed = debug.perform(rename)
            assertEquals(listOf("Billing", "API"), renamed.favoriteBreakpointFilters)
            assertEquals(mapOf("Billing" to ui, "API" to api), renamed.breakpointFilters)
            assertEquals(renamed, debug.perform(star))
            val newFilter = BreakpointFilter("payment")
            val replace = debug.perform(DebugIntent.SaveBreakpointFilter("Billing", newFilter, ui))
            assertEquals(renamed.favoriteBreakpointFilters, replace.favoriteBreakpointFilters)
            assertEquals(replace.favoriteBreakpointFilters, debug.idleState().favoriteBreakpointFilters)
            val reopened = DebugViewModel(debug.debugService, source.parent, JvmFileSystem())
            try {
                withTimeout(5_000) { reopened.pending.first { it == 0 } }
                val loaded = reopened.state.value
                assertEquals(replace.favoriteBreakpointFilters, loaded.favoriteBreakpointFilters)
                val unstar = DebugIntent.SetBreakpointFilterFavorite("Billing", false, ui)
                assertEquals(loaded, reopened.perform(unstar))
                val changed = reopened.perform(unstar.copy(previous = newFilter))
                assertEquals(listOf("API"), changed.favoriteBreakpointFilters)
                val deleted = reopened.perform(DebugIntent.RemoveBreakpointFilter("API", api))
                assertEquals(emptyList(), deleted.favoriteBreakpointFilters)
                val stored = DebugPrefsStore(JvmFileSystem(), source.parent).load()
                assertEquals(emptyList(), stored.favoriteBreakpointFilters)
                assertEquals(mapOf("Billing" to newFilter), stored.breakpointFilters)
            } finally {
                reopened.dispose()
            }
        }

    @Test
    fun breakpointPresetsMoveOnlyCurrentFavoritesAndRestoreTheirSlotsOnReload() =
        withEditor { _, debug, source ->
            debug.perform(DebugIntent.ToggleBreakpoint(source.path, 2))
            val favorites = listOf("API", "UI", "Billing")
            for (name in favorites + "Other") {
                val filter = BreakpointFilter(name)
                debug.perform(DebugIntent.SaveBreakpointFilter(name, filter))
                if (name in favorites) debug.perform(DebugIntent.SetBreakpointFilterFavorite(name, true, filter))
            }
            val before = debug.state.value
            val move = DebugIntent.MoveBreakpointFilterFavorite("API", "Billing", favorites)
            assertEquals(before, debug.perform(move.copy(name = "Other")))
            assertEquals(before, debug.perform(move.copy(target = "Other")))
            assertEquals(before, debug.perform(move.copy(target = "API")))
            val order = listOf("UI", "Billing", "API")
            val moved = debug.perform(move)
            assertEquals(before.copy(favoriteBreakpointFilters = order), moved)
            assertEquals(moved, debug.perform(move.copy(name = "UI")))
            assertEquals(order, debug.idleState().favoriteBreakpointFilters)
            val reopened = DebugViewModel(debug.debugService, source.parent, JvmFileSystem())
            try {
                withTimeout(5_000) { reopened.pending.first { it == 0 } }
                assertEquals(order, reopened.state.value.favoriteBreakpointFilters)
                assertEquals(before.breakpointFilters, reopened.state.value.breakpointFilters)
                val restored = reopened.perform(move.copy(target = "UI", favorites = order))
                assertEquals(favorites, restored.favoriteBreakpointFilters)
                assertEquals(before.breakpoints, restored.breakpoints)
            } finally {
                reopened.dispose()
            }
        }

    @Test
    fun breakpointPresetsIgnoreUnknownStatusesWithoutDiscardingOtherPreferences() =
        withEditor { _, debug, source ->
            withTimeout(5_000) { debug.pending.first { it == 0 } }
            val file = source.parentFile.resolve(".jetaprog/debug-prefs.json")
            file.parentFile.mkdirs()
            val old = """{"breakpoints":[{"file":"Main.kt","line":2}],"watches":["cart"]}"""
            val store = DebugPrefsStore(JvmFileSystem(), source.parent)
            file.writeText(old)
            val prefs = store.load()
            assertEquals(2, prefs.breakpoints.single().line)
            assertEquals(listOf("cart"), prefs.watches)
            assertEquals(emptyMap(), prefs.breakpointFilters)
            val filters = """{"Future":{"status":"UNKNOWN"},"Bad":42,"Valid":{"text":"cart"}}"""
            val favorites = """["Missing","Valid","Valid",42,null,"Future"]"""
            file.writeText(
                old.dropLast(1) + ""","breakpointFilters":$filters,"favoriteBreakpointFilters":$favorites}""",
            )
            val expected =
                prefs.copy(
                    breakpointFilters = mapOf("Valid" to BreakpointFilter("cart")),
                    favoriteBreakpointFilters = listOf("Valid"),
                )
            assertEquals(expected, store.load())
        }

    @Test
    fun filteredGroupActionsOnlyChangeVisibleMembersStillInTheGroup() =
        withEditor { _, debug, source ->
            val add = DebugIntent.SetBreakpointProperties(source.path, 1, true, false, null, null, true, "Cart")
            debug.perform(add)
            debug.perform(add.copy(line = 2))
            val markers = debug.perform(add.copy(line = 3, group = "Orders")).breakpoints
            val subset = setOf(markers.first().id, markers.last().id)
            val change = DebugIntent.SetBreakpointGroupEnabled("Cart", false, subset)
            val expected = markers.drop(1)
            val changed = debug.perform(change).breakpoints
            assertEquals(markers.first().copy(enabled = false), changed.first())
            assertEquals(expected, changed.drop(1))
            assertEquals(changed, DebugPrefsStore(JvmFileSystem(), source.parent).load().breakpoints)
        }

    @Test
    fun breakpointGroupsPersistAcrossLineEditsAndRespectMuteAndTemporaryLifetime() =
        withEditor { editor, debug, source ->
            val add = DebugIntent.SetBreakpointProperties(source.path, 2, true, false, null, null, true, "  Checkout ")
            val first = debug.perform(add).breakpoints.single()
            assertEquals("Checkout", first.group)
            val toggle = DebugIntent.ToggleLineBreakpoint(source.path, 2)
            assertEquals(first.copy(enabled = false), debug.perform(toggle).breakpoints.single())
            debug.perform(add.copy(line = 1, group = "  "))
            debug.perform(add.copy(file = "Other.cs", temporary = true, condition = "n > 1", hitCount = 3))
            val disable = DebugIntent.SetBreakpointGroupEnabled("Checkout", false)
            val disabled = debug.perform(disable).breakpoints
            assertEquals(listOf(false, true, false), disabled.map { it.enabled })
            val temporary = disabled.last()
            assertNotNull(temporary.temporaryId)
            debug.perform(DebugIntent.SetBreakpointsMuted(true))
            val enabled = debug.perform(disable.copy(enabled = true))
            assertEquals(true, enabled.breakpointsMuted)
            assertEquals(temporary.copy(enabled = true), enabled.breakpoints.last())
            val settings = debug.dotNetBreakpoints()
            assertEquals(true, settings.lines.none { it.enabled })
            debug.perform(DebugIntent.SetBreakpointsMuted(false))
            editor.perform(EditorIntent.UpdateContent("first\na\nb\nc", coalesceUndo = false))
            withTimeout(5_000) { debug.pending.first { it == 0 } }
            val stored = DebugPrefsStore(JvmFileSystem(), source.parent).load()
            assertEquals(listOf(first.copy(line = 3), first.copy(line = 2, group = null)), stored.breakpoints)
            editor.perform(EditorIntent.Undo)
            assertEquals(
                first,
                debug.state.value.breakpoints
                    .first(),
            )
        }

    @Test
    fun gutterPropertiesKeepLifetimeAndNeverRecreateARemovedMarker() =
        withEditor { _, debug, source ->
            val file = source.parentFile.resolve("Main.cs").path
            val store = DebugPrefsStore(JvmFileSystem(), source.parent)
            val create = DebugIntent.SetBreakpointProperties(file, 2, false, true, " i > 0 ", 3, true)
            val first = debug.perform(create).breakpoints.single()
            assertEquals(false, first.enabled)
            assertEquals("i > 0", first.condition)
            assertEquals(3, first.hitCount)
            assertNotNull(first.temporaryId)
            assertEquals(emptyList(), store.load().breakpoints)
            val edit = create.copy(enabled = true, hitCount = 5, create = false)
            val updated = first.copy(enabled = true, hitCount = 5)
            assertEquals(updated, debug.perform(edit).breakpoints.single())
            assertEquals(updated, debug.perform(create).breakpoints.single())
            assertEquals(updated, debug.perform(edit.copy(hitCount = 0)).breakpoints.single())
            debug.perform(edit.copy(temporary = false, condition = " ", hitCount = null))
            assertEquals(
                listOf(updated.copy(temporaryId = null, condition = null, hitCount = null)),
                store.load().breakpoints,
            )
            debug.perform(DebugIntent.RemoveBreakpoint(first.id))
            assertEquals(emptyList(), debug.perform(edit).breakpoints)
            val log = debug.perform(DebugIntent.SetLogpoint(file, 2, "i={i}")).breakpoints
            assertEquals(log, debug.perform(edit).breakpoints)
        }

    @Test
    fun temporaryMarkerFollowsEditsAndOnlyPermanentBreakpointsReachDisk() =
        withEditor { editor, debug, source ->
            val file = source.path
            val store = DebugPrefsStore(JvmFileSystem(), source.parent)
            val regular = debug.perform(DebugIntent.SetBreakpointCondition(file, 2, "i > 0")).breakpoints.single()
            assertEquals(listOf(regular), store.load().breakpoints)
            val change = DebugIntent.SetTemporaryBreakpoint(file, 2, true)
            val once = debug.perform(change).breakpoints.single()
            val token = assertNotNull(once.temporaryId)
            assertEquals(regular.copy(temporaryId = token), once)
            assertEquals(emptyList(), store.load().breakpoints)
            editor.perform(EditorIntent.UpdateContent("first\na\nb\nc", coalesceUndo = false))
            assertEquals(listOf(once.copy(line = 3)), debug.state.value.breakpoints)
            val toggle = DebugIntent.ToggleLineBreakpoint(file, 3)
            debug.perform(toggle)
            val disabled = debug.dotNetBreakpoints().lines.single()
            assertEquals(token, disabled.temporaryId)
            assertEquals(false, disabled.enabled)
            debug.perform(toggle)
            editor.perform(EditorIntent.Undo)
            assertEquals(listOf(once), debug.state.value.breakpoints)
            debug.perform(change.copy(temporary = false))
            assertEquals(listOf(regular), store.load().breakpoints)
            debug.perform(DebugIntent.SetTemporaryBreakpoint(file, 3, true))
            assertEquals(listOf(regular), store.load().breakpoints)
        }

    @Test
    fun hitCountSurvivesToggleAndLineMovesAndCanBeClearedIndependently() =
        withEditor { editor, debug, source ->
            val add = DebugIntent.SetBreakpointHitCount(source.path, 2, 3)
            val toggle = DebugIntent.ToggleLineBreakpoint(source.path, 2)
            assertEquals(emptyList(), debug.perform(add.copy(hitCount = 0)).breakpoints)
            val original = debug.perform(add).breakpoints.single()
            assertEquals(3, original.hitCount)
            assertEquals(original.copy(enabled = false), debug.perform(toggle).breakpoints.single())
            assertEquals(original, debug.perform(toggle).breakpoints.single())
            debug.perform(DebugIntent.SetBreakpointCondition(source.path, 2, "i > 0"))
            editor.perform(EditorIntent.UpdateContent("first\na\nb\nc", coalesceUndo = false))
            withTimeout(5_000) { debug.pending.first { it == 0 } }
            val moved = original.copy(line = 3, condition = "i > 0")
            val store = DebugPrefsStore(JvmFileSystem(), source.parent)
            assertEquals(listOf(moved), store.load().breakpoints)
            assertEquals(
                "3",
                debug
                    .dotNetBreakpoints()
                    .lines
                    .single()
                    .hitCondition,
            )
            debug.perform(add.copy(line = 3, hitCount = null))
            assertEquals(listOf(moved.copy(hitCount = null)), store.load().breakpoints)
            assertEquals(
                null,
                debug
                    .dotNetBreakpoints()
                    .lines
                    .single()
                    .hitCondition,
            )
        }

    @Test
    fun logpointKeepsItsMessageAcrossDisableEditMoveAndReload() =
        withEditor { editor, debug, source ->
            val add = DebugIntent.SetLogpoint(source.path, 2, "Count {count}")
            val toggle = DebugIntent.ToggleLineBreakpoint(source.path, 2)
            assertEquals(emptyList(), debug.perform(add.copy(message = "  ")).breakpoints)
            val original = debug.perform(add).breakpoints.single()
            assertEquals(original.copy(enabled = false), debug.perform(toggle).breakpoints.single())
            val edited = debug.perform(add.copy(message = "Now {count}")).breakpoints.single()
            assertEquals(original.copy(enabled = false, logMessage = "Now {count}"), edited)
            debug.perform(toggle)
            editor.perform(EditorIntent.UpdateContent("first\na\nb\nc", coalesceUndo = false))
            withTimeout(5_000) { debug.pending.first { it == 0 } }
            val stored = DebugPrefsStore(JvmFileSystem(), source.parent).load()
            val moved = edited.copy(line = 3, enabled = true)
            assertEquals(listOf(moved), stored.breakpoints)
            val settings = debug.dotNetBreakpoints()
            assertEquals(moved.logMessage, settings.lines.single().logMessage)
            debug.perform(DebugIntent.SetBreakpointsMuted(true))
            val muted = debug.dotNetBreakpoints()
            assertEquals(false, muted.lines.single().enabled)
            debug.perform(DebugIntent.RemoveBreakpoint(moved.id))
            assertEquals(emptyList(), debug.state.value.breakpoints)
        }

    @Test
    fun pasteDeleteUndoAndRedoPreserveConditionsAndPersistTheLatestLines() =
        withEditor { editor, debug, source ->
            val file = source.path
            val initial = debug.perform(DebugIntent.SetBreakpointCondition(file, 2, "x > 1"))
            val id = initial.breakpoints.single().id
            val disabled = debug.perform(DebugIntent.SetBreakpointEnabled(id, false)).breakpoints.single()
            val moved = disabled.copy(line = 3)
            editor.perform(EditorIntent.UpdateContent("header\na\nb\nc", coalesceUndo = false))
            assertEquals(listOf(moved), debug.state.value.breakpoints)
            editor.perform(EditorIntent.UpdateContent("header\na\nc", coalesceUndo = false))
            assertEquals(emptyList(), debug.state.value.breakpoints)
            editor.perform(EditorIntent.Undo)
            assertEquals(listOf(moved), debug.state.value.breakpoints)
            editor.perform(EditorIntent.Undo)
            assertEquals(listOf(disabled), debug.state.value.breakpoints)
            editor.perform(EditorIntent.Redo)
            assertEquals(listOf(moved), debug.state.value.breakpoints)
            editor.perform(EditorIntent.Redo)
            assertEquals(emptyList(), debug.state.value.breakpoints)
            editor.perform(EditorIntent.Undo)
            withTimeout(5_000) { debug.pending.first { it == 0 } }
            val stored = DebugPrefsStore(JvmFileSystem(), source.parent).load()
            assertEquals(listOf(moved), stored.breakpoints)
            debug.perform(DebugIntent.ToggleBreakpoint(file, 3))
            editor.perform(EditorIntent.Undo)
            assertEquals(emptyList(), debug.state.value.breakpoints)
        }
}
