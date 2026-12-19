package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpConcurrencyTest {
    @Test
    fun queuedDecisionsRemainIndependentAcrossCancellation() =
        runTest {
            val approvals = McpApprovalRequests()
            val first = async(start = CoroutineStart.UNDISPATCHED) { approvals.confirm("Edit", "one") }
            val visible = approvals.requests.filterNotNull().first()
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { approvals.confirm("Edit", "two") }
            val last = async(start = CoroutineStart.UNDISPATCHED) { approvals.confirm("Run", "three") }
            waiting.cancelAndJoin()
            assertEquals(visible, approvals.requests.value)
            first.cancelAndJoin()
            val third = approvals.requests.filterNotNull().first()
            assertEquals("three", third.message)
            visible.allow()
            assertFalse(last.isCompleted)
            third.deny()
            assertFalse(last.await())
            assertNull(approvals.requests.value)
        }

    @Test
    fun explicitReviewRechecksTheRunPolicyAfterTheUserAnswers() =
        runTest {
            var policy = PermissionPolicy.AUTO
            var asked = 0
            val gate =
                McpActionAuthorizer(
                    permissions = { mapOf(PermissionKind.RUN to policy) },
                    fullAccess = { true },
                    ask = {
                        asked++
                        policy = PermissionPolicy.NEVER
                        true
                    },
                )
            assertFalse(gate.allow(McpSensitiveAction.REVIEW_RUN, "Run"))
            assertFalse(gate.allow(McpSensitiveAction.REVIEW_RUN, "Run"))
            assertEquals(1, asked)
        }

    @Test
    fun independentFilesystemsCommitOnlyOneReplacementOfTheSameBase() =
        runBlocking {
            val dir = Files.createTempDirectory("reviewed-edits").toFile()
            try {
                val file = dir.resolve("notes.txt")
                file.writeText("base")
                val writes =
                    List(12) { index ->
                        async(Dispatchers.IO) {
                            val fs = JvmFileSystem()
                            val replacement = "updated $index"
                            if (index % 2 == 0) {
                                fs.writeReviewedText(file.path, replacement, "base")
                            } else {
                                fs.replaceExistingText(file.path, replacement, "base")
                            }.getOrThrow()
                        }
                    }
                assertEquals(1, writes.awaitAll().count { it })
                val saved = file.readText()
                assertTrue(saved.startsWith("updated "))
                val fs = JvmFileSystem()
                assertFalse(fs.writeReviewedText(file.path, "lost", saved) { false }.getOrThrow())
                assertEquals(saved, file.readText())
                assertEquals(listOf(file), dir.listFiles()?.toList())
            } finally {
                dir.deleteRecursively()
            }
        }
}
