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
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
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
