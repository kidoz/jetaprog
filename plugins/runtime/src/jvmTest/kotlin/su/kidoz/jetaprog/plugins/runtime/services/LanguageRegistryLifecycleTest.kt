package su.kidoz.jetaprog.plugins.runtime.services

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.plugins.support.LspLanguageServer
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.plugins.support.formatters.CodeFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LanguageRegistryLifecycleTest {
    @Test
    fun attachingServerReceivesCurrentBuffersOnceAndSkipsClosedFiles() =
        runTest {
            val manager = mockk<LanguageServerManager>()
            val registry = LanguageRegistry(manager, mockk())
            val config = LspServerConfig("pyright", "python", listOf("pyright-langserver"))
            val server = mockk<LspLanguageServer>(relaxed = true)
            every { server.config } returns config
            val starting = CompletableDeferred<Unit>()
            val ready = CompletableDeferred<Unit>()
            coEvery { manager.startServer(config, any()) } coAnswers {
                starting.complete(Unit)
                ready.await()
                server
            }
            val first = "file:///test/a.py"
            val second = "file:///test/b.py"
            registry.notifyDocumentOpened(first, "python", "disk")
            val registration = async { registry.registerLspServer(config, "file:///test") }
            starting.await()
            registry.notifyDocumentChanged(first, "python", "edited")
            registry.notifyDocumentOpened(second, "python", "closing")
            registry.notifyDocumentClosed(second, "python")
            registry.notifyDocumentOpened("file:///test/Main.kt", "kotlin", "other")
            ready.complete(Unit)
            val providers = registration.await()
            coVerify(exactly = 1) { server.openDocument(any(), any(), any()) }
            coVerify(exactly = 1) { server.openDocument(first, "python", "edited") }
            providers.dispose()
            registry.notifyDocumentChanged(first, "python", "after release")
            coVerify(exactly = 0) { server.changeDocument(any(), any()) }
        }

    @Test
    fun twoSessionsNeverRestoreAnotherWindowsFormatter() {
        val first = LanguageRegistry(mockk(), mockk())
        val second = LanguageRegistry(mockk(), mockk())
        val a = mockk<CodeFormatter>()
        val b = mockk<CodeFormatter>()
        every { a.languageId } returns LanguageId.PYTHON
        every { b.languageId } returns LanguageId.PYTHON
        val older = first.formatters.register(a)
        val newer = second.formatters.register(b)
        older.dispose()
        assertNull(first.formatters.getFormatter(LanguageId.PYTHON))
        assertEquals(b, second.formatters.getFormatter(LanguageId.PYTHON))
        newer.dispose()
        assertNull(second.formatters.getFormatter(LanguageId.PYTHON))
    }
}
