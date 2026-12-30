package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.WorkspaceRecoveryStore
import su.kidoz.jetaprog.app.locations
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PersistentShellTest {
    @Test
    fun rejectsForeignNamesAndMissingSessions() {
        assertFalse(PersistentShell.valid("server"))
        assertFalse(PersistentShell.valid("-X"))
        if (!PersistentShell.available) return
        val id = PersistentShell.newId()
        val failure = PersistentShell.attach(id, ".", create = false).exceptionOrNull()
        assertTrue(failure is PersistentShell.Ended, failure.toString())
        assertFalse(PersistentShell.exists(id))
    }

    @Test
    fun persistentTabReattachesToTheSameShellAndCloseStopsIt(): Unit =
        runBlocking {
            if (!PersistentShell.available) return@runBlocking
            val root = createTempDirectory("persistent-shell").toFile().canonicalFile
            val first = TerminalViewModel(root.path)
            val next = TerminalViewModel(root.path)

            fun store() = WorkspaceRecoveryStore(root.path, JvmFileSystem(), root.resolve("state"))

            fun input(
                model: TerminalViewModel,
                command: String,
            ) {
                model.dispatch(TerminalIntent.SendInput(command + "\r"))
            }

            suspend fun read(
                model: TerminalViewModel,
                name: String,
            ): String {
                val file = root.resolve(name)
                repeat(150) {
                    if (file.length() > 0) return file.readText().trim()
                    delay(50)
                }
                val tab = model.state.value.activeTab
                error(
                    "No $name file. Errors: ${tab?.errorMessages}, exit: ${tab?.exitCode}, restored: ${tab?.restored}",
                )
            }
            var session: String? = null
            try {
                first.dispatch(TerminalIntent.CreatePersistent)
                val state = withTimeout(5000) { first.state.first { it.activeTab?.persistentId != null } }
                val id = checkNotNull(state.activeTab?.persistentId)
                session = id
                input(first, "JP_TEST=retained; echo \"\$\$ \$JP_TEST\" > before")
                val before = read(first, "before")
                assertTrue(before.endsWith(" retained"))
                input(first, "echo \"\$TERM_PROGRAM\" > program")
                assertEquals("JetaProg", read(first, "program"))
                val original = store()
                original.state.value = original.state.value.copy(terminals = first.state.value.locations())
                assertTrue(original.save())
                withContext(Dispatchers.Main) { first.dispose() }
                val reopened = store()
                reopened.load()
                next.restore(reopened.state.value.terminals)
                val tab = checkNotNull(next.state.value.activeTab)
                assertTrue(tab.restored && !tab.isRunning)
                assertEquals(id, tab.persistentId)
                next.dispatch(TerminalIntent.StartRestored(tab.id))
                withTimeout(5000) { next.state.first { it.activeTab?.isRunning == true } }
                input(next, "echo \"\$\$ \$JP_TEST\" > after")
                assertEquals(before, read(next, "after"))
                next.dispatch(TerminalIntent.CloseTerminal(tab.id))
                withTimeout(5000) { next.state.first { it.tabs.isEmpty() } }
                withTimeout(5000) { while (PersistentShell.exists(id)) delay(50) }
            } finally {
                withContext(Dispatchers.Main) {
                    first.dispose()
                    next.dispose()
                }
                session?.let { PersistentShell.end(it) }
                root.deleteRecursively()
            }
        }
}
