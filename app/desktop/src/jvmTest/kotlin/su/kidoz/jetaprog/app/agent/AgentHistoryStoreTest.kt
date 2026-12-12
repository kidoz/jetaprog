package su.kidoz.jetaprog.app.agent

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests for the per-project agent conversation store (JSON files, newest first). */
class AgentHistoryStoreTest {
    private val projectDir: File = Files.createTempDirectory("jetaprog-agent-history").toFile()
    private val store = AgentHistoryStore(JvmFileSystem(), projectDir.absolutePath)

    @BeforeTest
    fun setUp() {
        File(projectDir, ".jetaprog").mkdirs()
    }

    @AfterTest
    fun tearDown() {
        projectUserData(projectDir.path).deleteRecursively()
        projectDir.deleteRecursively()
    }

    @Test
    fun saveAndListRoundTrip() =
        runTest {
            val record =
                AgentSessionRecord(
                    id = "session-1",
                    title = "Fix the parser",
                    projectPath = projectDir.absolutePath,
                    savedAtEpochMillis = 100,
                    messages =
                        listOf(
                            AgentHistoryMessage(AgentHistoryRole.USER, "Fix the parser"),
                            AgentHistoryMessage(AgentHistoryRole.AGENT, "Done, tests pass."),
                        ),
                    addedLines = 4,
                    removedLines = 1,
                    status = AgentSessionStatus.FAILED,
                    pendingReviews = listOf(AgentPendingReview("/proj/Reader.kt", "Reader.kt", "/proj")),
                    failure = "Agent process exited",
                    interrupted = true,
                )
            store.save(record)

            val listed = store.list()
            assertEquals(listOf(record), listed)
        }

    @Test
    fun interruptedOverwriteRecoversThePreviousCompleteRecord() =
        runTest {
            val previous = AgentSessionRecord(id = "recovery", title = "First snapshot")
            store.save(previous)
            store.save(previous.copy(title = "Next snapshot"))
            File(projectUserData(projectDir.path), "agent-history/recovery.json").writeText("{\"id\":")

            assertEquals(listOf(previous), store.list())
            store.save(previous.copy(title = "Recovered"))
            assertEquals("Recovered", store.list().single().title)
            // Repair must not replace the valid fallback with the corrupt current file.
            File(projectUserData(projectDir.path), "agent-history/recovery.json").delete()
            assertEquals(listOf(previous), store.list())
        }

    @Test
    fun completeCurrentRecordWinsAndDeleteRemovesItsBackup() =
        runTest {
            val previous = AgentSessionRecord(id = "recovery", savedAtEpochMillis = 200)
            val current = previous.copy(title = "Latest write", savedAtEpochMillis = 100)
            store.save(previous)
            store.save(current)
            assertEquals(listOf(current), store.list())
            store.remove(current.id)
            assertTrue(store.list().isEmpty())
            assertTrue(File(projectUserData(projectDir.path), "agent-history").listFiles()!!.isEmpty())
        }

    @Test
    fun backupFailureLeavesCurrentRecordUntouched() =
        runTest {
            val previous = AgentSessionRecord(id = "recovery", title = "Do not lose this")
            store.save(previous)
            File(projectUserData(projectDir.path), "agent-history/recovery.json.bak").mkdir()
            store.save(previous.copy(title = "Cannot safely overwrite"))
            assertEquals(listOf(previous), store.list())
        }

    @Test
    fun cancelledWriteDoesNotContinueSaving() =
        runTest {
            val interrupted = mockk<FileSystem>()
            coEvery { interrupted.exists(any()) } throws CancellationException("Stopped")
            assertFailsWith<CancellationException> {
                AgentHistoryStore(interrupted, projectDir.path).save(AgentSessionRecord())
            }
        }

    @Test
    fun listIsSortedBySavedAtDescending() =
        runTest {
            store.save(AgentSessionRecord(id = "old", title = "Old", savedAtEpochMillis = 1))
            store.save(AgentSessionRecord(id = "new", title = "New", savedAtEpochMillis = 2))

            assertEquals(listOf("new", "old"), store.list().map { it.id })
        }

    @Test
    fun removeDeletesTheRecord() =
        runTest {
            store.save(AgentSessionRecord(id = "session-1", savedAtEpochMillis = 1))
            store.remove("session-1")

            assertTrue(store.list().isEmpty())
            assertNull(store.list().firstOrNull { it.id == "session-1" })
        }

    @Test
    fun listIsWhenNoHistoryExists() =
        runTest {
            assertTrue(store.list().isEmpty())
        }

    @Test
    fun legacyRecordWithoutCountsLoadsAsIdle() =
        runTest {
            val dir = File(projectDir, ".jetaprog/agent-history")
            dir.mkdirs()
            File(dir, "legacy.json").writeText(
                """{"id":"legacy","title":"Legacy","savedAtEpochMillis":5,"messages":[]}""",
            )

            val listed = store.list().single()
            assertEquals(false, File(dir, "legacy.json").exists())
            assertTrue(projectUserData(projectDir.path).resolve("agent-history/legacy.json").isFile)
            assertEquals("legacy", listed.id)
            assertEquals(0, listed.addedLines)
            assertEquals(0, listed.removedLines)
            assertEquals(AgentSessionStatus.IDLE, listed.status)
            assertNull(listed.goal)
            assertEquals(emptyList(), listed.checkpoints)
            assertEquals(emptyList(), listed.checkpointDisk)
            assertNull(listed.agentId)
            assertTrue(listed.pendingReviews.isEmpty())
            assertNull(listed.failure)
            assertEquals(false, listed.interrupted)
        }

    @Test
    fun goalRoundTripsWithTheSession() =
        runTest {
            val goal =
                AgentGoal(
                    objective = "Make tests pass",
                    status = AgentGoalStatus.PAUSED,
                    startedAtEpochMillis = 10,
                    elapsedMillis = 90_000,
                    iteration = 4,
                )
            store.save(
                AgentSessionRecord(
                    id = "goal",
                    title = "Make tests pass",
                    savedAtEpochMillis = 10,
                    goal = goal,
                ),
            )

            assertEquals(goal, store.list().single().goal)
        }

    @Test
    fun checkpointsRoundTripWithTheUserTurn() =
        runTest {
            store.save(
                AgentSessionRecord(
                    id = "checkpoint",
                    title = "Build it",
                    savedAtEpochMillis = 20,
                    messages =
                        listOf(
                            AgentHistoryMessage(AgentHistoryRole.USER, "Build it", id = "usr-1"),
                            AgentHistoryMessage(AgentHistoryRole.AGENT, "Done"),
                        ),
                    checkpoints =
                        listOf(
                            AgentMessageCheckpoint(
                                turnId = "usr-1",
                                files =
                                    listOf(
                                        AgentCheckpointFile(
                                            path = "/proj/src/Reader.kt",
                                            existed = true,
                                            content = "old",
                                        ),
                                    ),
                                commandRan = true,
                            ),
                        ),
                    checkpointDisk =
                        listOf(
                            AgentCheckpointFile(path = "/proj/src/Reader.kt", existed = true, content = "old"),
                            AgentCheckpointFile(path = "/proj/src/Reader.kt", existed = true, content = "new"),
                        ),
                ),
            )

            val loaded = store.list().single()
            assertEquals("usr-1", loaded.messages.first().id)
            assertNull(loaded.messages.last().id)
            assertEquals(
                "old",
                loaded.checkpoints
                    .single()
                    .files
                    .single()
                    .content,
            )
            assertTrue(loaded.checkpoints.single().commandRan)
            assertEquals(listOf("old", "new"), loaded.checkpointDisk.map { it.content })
        }

    @Test
    fun privateHistoryAndBackupRemainOwnerOnly() =
        runTest {
            if ("posix" !in projectDir.toPath().fileSystem.supportedFileAttributeViews()) return@runTest
            val entry = AgentSessionRecord(id = "private")
            store.save(entry)
            store.save(entry.copy(title = "Updated"))
            val dir = projectUserData(projectDir.path).resolve("agent-history").toPath()
            assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(dir))
            for (name in listOf("private.json", "private.json.bak")) {
                assertEquals(
                    PosixFilePermissions.fromString("rw-------"),
                    Files.getPosixFilePermissions(dir.resolve(name)),
                )
            }
        }
}
