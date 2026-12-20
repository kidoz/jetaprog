package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MercurialServiceTest {
    @Test
    fun reviewChangesBranchesBookmarksAndFileHistory() =
        runTest {
            val executor = JvmProcessExecutor()
            assumeTrue(executor.execute(listOf("hg", "version")).getOrNull()?.isSuccess == true, "hg is unavailable")
            val dir = Files.createTempDirectory("jetaprog-hg-review").toFile()
            val service: VcsReview = MercurialService(executor, dir.path)

            suspend fun hg(vararg args: String) {
                val result =
                    executor
                        .execute(
                            listOf("hg", *args),
                            workingDirectory = dir.path,
                            environment = mapOf("HGPLAIN" to "1", "HGRCPATH" to ""),
                        ).getOrThrow()
                assertTrue(result.isSuccess, result.stderr)
            }
            try {
                hg("init")
                assertTrue(service.history(5).getOrThrow().isEmpty())
                val file = dir.resolve("a file.txt")
                file.writeText("one\n")
                hg("add", file.name)
                hg("commit", "-u", "Test", "-m", "First")
                hg("branch", "topic")
                file.writeText("two\n")
                hg("commit", "-u", "Test", "-m", "Second")
                hg("bookmark", "review")
                val history = service.history(10).getOrThrow()
                assertEquals(listOf("Second", "First"), history.map { it.message })
                assertEquals(listOf(history.last().hash), history.first().parents)
                assertTrue(history.last().parents.isEmpty())
                val scopes = (service as MercurialService).scopes().getOrThrow()
                val bookmark = scopes.single { it.kind == VcsRefKind.BOOKMARK }
                assertEquals("review", bookmark.name)
                assertEquals(2, service.history(10, bookmark).getOrThrow().size)
                val first = scopes.single { it.name == "default" }
                assertEquals(
                    "First",
                    service
                        .history(10, first)
                        .getOrThrow()
                        .single()
                        .message,
                )
                assertEquals(
                    history.drop(1).map { it.hash },
                    service.history(1, bookmark, 1).getOrThrow().map { it.hash },
                )
                val tip = history.first().hash
                assertEquals(
                    file.name,
                    service
                        .commitDetails(tip)
                        .getOrThrow()
                        .files
                        .single()
                        .path,
                )
                assertTrue(service.commitFileDiff(tip, file.name).getOrThrow().contains("+two"))
                file.writeText("working\n")
                assertEquals(
                    file.name,
                    service
                        .status()
                        .getOrThrow()
                        .unstaged
                        .single()
                        .path,
                )
                assertTrue(service.diff(file.name, false).getOrThrow().contains("+working"))
                assertTrue(service.diff(file.name, true).isFailure)
                assertTrue(service.commitDetails("all()").isFailure)
            } finally {
                dir.deleteRecursively()
            }
        }
}
