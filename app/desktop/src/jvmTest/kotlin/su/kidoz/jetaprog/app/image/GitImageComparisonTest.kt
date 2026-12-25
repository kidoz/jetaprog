package su.kidoz.jetaprog.app.image

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.vcs.VcsChange
import su.kidoz.jetaprog.vcs.VcsChangeType
import su.kidoz.jetaprog.vcs.VcsRevision
import su.kidoz.jetaprog.vcs.VcsRevisionFile
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GitImageComparisonTest {
    @Test
    fun realGitReadsHeadIndexWorkingTreeAndHistoryIndependently() =
        runBlocking {
            val root = Files.createTempDirectory("image-review").toFile()
            val executor = JvmProcessExecutor()

            suspend fun git(vararg args: String): String {
                val result =
                    executor
                        .execute(
                            listOf(
                                "git",
                                "-c",
                                "user.name=Test",
                                "-c",
                                "user.email=t@example.org",
                                "-c",
                                "commit.gpgsign=false",
                            ) + args,
                            workingDirectory = root.path,
                        ).getOrThrow()
                check(result.isSuccess) { result.stderr }
                return result.stdout.trim()
            }
            val file = root.resolve("logo sample.png")

            fun write(width: Int) = ImageIO.write(BufferedImage(width, 8, BufferedImage.TYPE_INT_ARGB), "png", file)

            suspend fun widths(state: VcsState): List<Int> {
                val images = requireNotNull(state.imageComparison()).load()
                return try {
                    images.map { it.width }
                } finally {
                    images.forEach(ImagePreview::close)
                }
            }
            val change = VcsChange(file.name, VcsChangeType.MODIFIED, true)
            val staged = VcsState(repositoryPath = root.path, selected = change)
            val working = staged.copy(selected = change.copy(staged = false))
            try {
                git("init", "-b", "main")
                write(11)
                assertFailsWith<ImagePreviewException> { decodeImage(file.readBytes(), pixelBudget = 87) }
                decodeImage(file.readBytes(), pixelBudget = 88).use { assertEquals(11, it.width) }
                assertEquals(
                    listOf(11),
                    widths(working.copy(selected = change.copy(type = VcsChangeType.UNTRACKED, staged = false))),
                )
                git("add", file.name)
                git("commit", "-m", "old")
                write(22)
                git("add", file.name)
                write(33)
                assertEquals(listOf(11, 22), widths(staged))
                assertEquals(listOf(22, 33), widths(working))
                git("commit", "-m", "new")
                val hash = git("rev-parse", "HEAD")
                val history =
                    staged.copy(
                        selected = null,
                        selectedCommit = VcsRevision(hash, hash.take(8), "new", "t", "t", "now"),
                        selectedCommitFile = VcsRevisionFile(file.name, VcsChangeType.MODIFIED),
                    )
                assertEquals(listOf(11, 22), widths(history))
                file.writeText("broken")
                assertFailsWith<Exception> { widths(working) }
                file.delete()
                assertEquals(
                    listOf(22),
                    widths(working.copy(selected = change.copy(type = VcsChangeType.DELETED, staged = false))),
                )
            } finally {
                root.deleteRecursively()
            }
        }
}
