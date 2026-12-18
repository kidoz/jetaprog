package su.kidoz.jetaprog.app.refactoring

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspLanguageServer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class CSharpRenameTest {
    private val registry = mockk<LanguageRegistry>()
    private val server = mockk<LspLanguageServer>()
    private val files = mockk<FileSystem>()
    private val root = File("Example").canonicalFile
    private val path = root.resolve("App.cs").path
    private val uri = fileUri(path)
    private val source = "// Count\r\nclass App { int Count; }"
    private val caret = TextPosition(1, 17)
    private val range = LspRange(LspPosition(1, 16), LspPosition(1, 21))

    private suspend fun prepare(locations: List<LspLocation>): RenamePreparation {
        coEvery { registry.synchronizedServer("roslyn-language-server", uri, source) } returns server
        coEvery { server.prepareRename(uri, caret) } returns range
        coEvery { server.renameLocations(uri, caret) } returns locations
        return prepareCSharpRename(registry, files, root.path, path, caret, source)
    }

    @Test
    fun onlyReviewedReferencesSurviveAndServerRestartInvalidatesThePlan() =
        runTest {
            val location = LspLocation(uri, range)
            val plan = assertIs<RenamePreparation.Ready>(prepare(listOf(location, location))).plan
            assertEquals("Count", plan.symbolName)
            assertEquals(1, plan.occurrenceCount)
            val occurrence = plan.occurrences.getValue(path).single()
            assertEquals(source.lastIndexOf("Count"), occurrence.startOffset)
            val rename = assertNotNull(plan.serverRename)
            assertFailsWith<IllegalArgumentException> { rename.request("not a name") }
            coEvery { registry.synchronizedServer("roslyn-language-server", uri, source) } returns null
            assertFailsWith<IllegalStateException> { rename.request("Amount") }
            coVerify(exactly = 0) { server.rename(any(), any(), any()) }
        }

    @Test
    fun linkedFileOutsideWorkspaceRefusesTheWholePreviewBeforeReading() =
        runTest {
            val outside = fileUri(root.parentFile.resolve("Other.cs").path)
            val result = prepare(listOf(LspLocation(uri, range), LspLocation(outside, range)))
            assertIs<RenamePreparation.Unavailable>(result)
            coVerify(exactly = 0) { files.readText(any(), any()) }
        }
}
