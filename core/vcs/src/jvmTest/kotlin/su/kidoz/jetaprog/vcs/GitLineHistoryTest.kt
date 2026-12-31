package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitLineHistoryTest {
    private val root = Files.createTempDirectory("line-history").toFile()
    private val executor = JvmProcessExecutor()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private suspend fun git(vararg args: String) {
        val result =
            executor
                .execute(
                    listOf(
                        "git",
                        "-c",
                        "user.name=Demo",
                        "-c",
                        "user.email=demo@example.invalid",
                        "-c",
                        "commit.gpgSign=false",
                        *args,
                    ),
                    workingDirectory = root.path,
                ).getOrThrow()
        assertTrue(result.isSuccess, result.stderr)
    }

    @Test
    fun tracksOriginalNumbersAndPathsThroughRenames() =
        runBlocking {
            git("init")
            val old = root.resolve("old α [1].kt")
            val new = root.resolve("new β.kt")
            val lines = (1..15).map { "line $it" }.toMutableList()
            old.writeText(lines.joinToString("\n"))
            git("add", "--", old.name)
            git("commit", "-m", "Original")
            git("mv", old.name, new.name)
            lines[3] = "four"
            lines[8] = "nine"
            new.writeText(lines.joinToString("\n"))
            git("commit", "-am", "Change two lines")
            val origin = new.readText()
            new.writeText("intro\n$origin  \n")
            git("commit", "-am", "Shift")
            val snapshot = GitLineHistory.observe(executor, new).first().getOrThrow()
            assertEquals(new.readText(), snapshot.text)
            new.writeText("a local edit")
            val row = snapshot.blame(4..4).single()
            assertEquals("Change two lines", row.subject)
            assertEquals(3, row.originalLine)
            assertEquals(old.name, row.previous?.path)
            assertEquals(origin, snapshot.read(row.origin))
            assertEquals("line 4", snapshot.read(checkNotNull(row.previous)).lines()[3])
            assertEquals("a local edit", new.readText())
        }

    @Test
    fun reportsUnbornAndUntrackedFiles() =
        runBlocking {
            git("init")
            val file = root.resolve("new")
            file.writeText("draft")
            assertTrue(GitLineHistory.observe(executor, file).first().isFailure)
            git("commit", "--allow-empty", "-m", "Initial")
            assertTrue(GitLineHistory.observe(executor, file).first().isFailure)
        }

    @Test
    fun watchesHeadEvenWhenBothWorktreesAreClean() =
        runBlocking {
            git("init")
            val file = root.resolve("file")
            file.writeText("one")
            git("add", "file")
            git("commit", "-m", "First")
            val versions =
                withTimeout(15_000) {
                    GitLineHistory
                        .observe(executor, file)
                        .onEach { next ->
                            if (next.getOrThrow().text == "one") {
                                file.writeText("two")
                                git("commit", "-am", "Second")
                            }
                        }.take(2)
                        .toList()
                        .map { it.getOrThrow() }
                }
            assertEquals(listOf("one", "two"), versions.map { it.text })
            assertEquals(
                "First",
                versions
                    .first()
                    .blame(0..0)
                    .single()
                    .subject,
            )
            assertEquals(
                "Second",
                versions
                    .last()
                    .blame(0..0)
                    .single()
                    .subject,
            )
        }
}
