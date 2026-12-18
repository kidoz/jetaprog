package su.kidoz.jetaprog.plugins.runtime.services

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.support.DiagnosticsListener
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.plugins.support.LspLanguageServer
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.plugins.support.formatters.CodeFormatter
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LanguageRegistryLifecycleTest {
    @Test
    fun sharedServerRoutesBothLanguagesAndReplaysMovedBuffersOnlyOnce() =
        runTest {
            val manager = mockk<LanguageServerManager>()
            val registry = LanguageRegistry(manager, mockk())
            val config =
                LspServerConfig(
                    "ts",
                    "typescript",
                    listOf("typescript-language-server"),
                    languageIds = listOf("typescript", "javascript"),
                    documentScope = "/web",
                )
            val server = mockk<LspLanguageServer>(relaxed = true)
            every { server.config } returns config
            coEvery { manager.startServer(config, any()) } returns server
            val js = "file:///web/src/main.js"
            val ts = "file:///web/component.tsx"
            registry.notifyDocumentOpened(js, "javascript", "old")
            registry.notifyDocumentOpened(ts, "typescript", "view")
            registry.routeDocuments("typescript", mapOf(ts to "/web"))
            registry.routeDocuments("javascript", mapOf(js to "/web/src"))
            val registration = registry.registerLspServer(config, "file:///web")
            coVerify(exactly = 1) { server.openDocument(ts, "typescript", "view") }
            registry.notifyDocumentChanged(js, "javascript", "fresh")
            coVerify(exactly = 0) { server.changeDocument(any(), any()) }
            repeat(2) { registry.routeDocuments("javascript", mapOf(js to "/web")) }
            coVerify(exactly = 1) { server.openDocument(js, "javascript", "fresh") }
            registry.notifyDocumentChanged(js, "javascript", "edited")
            coVerify(exactly = 1) { server.changeDocument(js, "edited") }
            registry.routeDocuments("javascript", mapOf(js to "/web/src"))
            coVerify(exactly = 1) { server.closeDocument(js) }
            coVerify(exactly = 0) { server.closeDocument(ts) }
            registration.dispose()
        }

    @Test
    fun projectServersOnlySeeTheirOwnBuffersRequestsAndDiagnostics() =
        runTest {
            val manager = mockk<LanguageServerManager>()
            val settings = mockk<SettingsService>()
            every { settings.getCurrentSettings() } returns AllSettings.DEFAULT
            val registry = LanguageRegistry(manager, settings)
            val a = "file:///repo/main.py"
            val b = "file:///repo/sub/main.py"
            val reports = mutableListOf<String>()
            registry.onDiagnostics { source, uri, _ -> reports += "$source $uri" }
            registry.notifyDocumentOpened(a, "python", "a")
            registry.notifyDocumentOpened(b, "python", "b")
            registry.routeDocuments("python", mapOf(a to "/repo", b to "/repo/sub"))

            suspend fun attach(root: String): Pair<LspLanguageServer, DiagnosticsListener> {
                val config = LspServerConfig("pyright $root", "python", listOf("pyright"), documentScope = root)
                val server = mockk<LspLanguageServer>(relaxed = true)
                every { server.config } returns config
                val diagnostics = slot<DiagnosticsListener>()
                every { server.onDiagnostics(capture(diagnostics)) } returns Unit
                coEvery { manager.startServer(config, any()) } returns server
                registry.registerLspServer(config, "file://$root")
                return server to diagnostics.captured
            }
            val (outer, emitOuter) = attach("/repo")
            val (inner, emitInner) = attach("/repo/sub")
            registry.notifyDocumentChanged(b, "python", "unsaved")
            registry.notifyDocumentSaved(a, "python")
            coVerify(exactly = 1) { outer.openDocument(a, "python", "a") }
            coVerify(exactly = 0) { outer.openDocument(b, any(), any()) }
            coVerify(exactly = 0) { outer.changeDocument(any(), any()) }
            coVerify(exactly = 0) { inner.saveDocument(any(), any()) }
            coVerify(exactly = 1) { inner.changeDocument(b, "unsaved") }
            val doc = mockk<TextDocument>()
            every { doc.uri } returns DocumentUri(b)
            every { doc.languageId } returns LanguageId.PYTHON
            val outerHover = outer.createHoverProvider()
            val innerHover = inner.createHoverProvider()
            registry.provideHover(doc, TextPosition(0, 0))
            registry.provideDocumentSymbols("python", b)
            coVerify(exactly = 0) { outerHover.provideHover(any(), any()) }
            coVerify(exactly = 1) { innerHover.provideHover(doc, any()) }
            coVerify(exactly = 0) { outer.documentSymbols(any()) }
            coVerify(exactly = 1) { inner.documentSymbols(b) }
            emitOuter(b, emptyList())
            emitInner(b, emptyList())
            assertEquals(listOf("pyright /repo/sub $b"), reports)

            registry.routeDocuments("python", mapOf(a to "/repo", b to "/repo"))
            coVerify(exactly = 1) { inner.closeDocument(b) }
            coVerify(exactly = 1) { outer.openDocument(b, "python", "unsaved") }
            reports.clear()
            emitInner(b, emptyList())
            emitOuter(b, emptyList())
            assertEquals(listOf("pyright /repo $b"), reports)
            registry.notifyDocumentClosed(b, "python")
            coVerify(exactly = 1) { outer.closeDocument(b) }
            coVerify(exactly = 1) { inner.closeDocument(b) }
        }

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
