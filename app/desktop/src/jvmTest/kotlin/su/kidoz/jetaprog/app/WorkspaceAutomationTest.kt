package su.kidoz.jetaprog.app

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.viewmodel.AgentSessionViewModel
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceAutomationTest {
    @Test
    fun trustedWorkflowsStopOnFailureRetryCancelAndPersistOnlySummaries() =
        runBlocking {
            val root = createTempDirectory("workspace automation").toFile().canonicalFile
            val checkout = root.resolve("linked checkout").apply { mkdir() }
            val path = checkout.path

            fun store() = WorkspaceRecoveryStore(path, JvmFileSystem(), root.resolve("data"))
            val storage = store()
            val owner = mockk<AgentSessionViewModel>()
            val binding = MutableStateFlow<WorkflowBinding?>(null)
            every { owner.workflow } returns binding
            every { owner.state } returns MutableStateFlow(AgentUiState(workspacePath = path))
            every { owner.workflowGeneration } returns 1
            var trusted = false
            val errors = mutableListOf<String>()
            val automation =
                WorkspaceAutomation(
                    this,
                    storage.state,
                    JvmProcessExecutor(),
                    { trusted },
                    { if (it == path) owner else null },
                    { errors += it },
                )
            val template =
                WorkflowTemplate("Verify", checks = "echo first\nexit 7\necho unreachable > leaked", review = false)

            suspend fun result(count: Int) =
                withTimeout(10000) {
                    storage.state
                        .first { it.workflowHistory.size == count }
                        .workflowHistory
                        .first()
                }
            try {
                assertFalse(automation.start(path, template))
                trusted = true
                assertFalse(automation.start(root.path, template))
                assertTrue(automation.start(path, template))
                assertFalse(automation.start(path, template))
                val failed = result(1)
                assertEquals(WorkflowStatus.FAILED, failed.status)
                assertTrue(failed.log.orEmpty().contains("code 7"))
                assertFalse(checkout.resolve("leaked").exists())
                assertEquals(1, errors.size)
                assertTrue(automation.start(path, checkNotNull(failed.template)))
                assertEquals(WorkflowStatus.FAILED, result(2).status)
                val slow = if (File.separatorChar == '/') "sleep 30" else "ping -n 30 127.0.0.1"
                val setup = template.copy(setup = "echo ready > marker\n$slow", automatic = true)
                automation.apply(owner, setup, newTree = true)
                withTimeout(10000) { automation.running.first { it.singleOrNull()?.log?.contains("ready") == true } }
                checkNotNull(binding.value).verify()
                automation.cancel(path)?.join()
                assertEquals(WorkflowStatus.CANCELLED, result(3).status)
                assertNull(binding.value)
                assertTrue(automation.running.value.isEmpty())
                val ok = setup.copy(setup = "echo ready > marker", checks = "echo private-output")
                storage.state.value = storage.state.value.copy(templates = listOf(ok))
                automation.apply(owner, ok, newTree = true)
                checkNotNull(binding.value).verify()
                val checked = result(5)
                assertEquals("ready", checkout.resolve("marker").readText().trim())
                assertTrue(checked.log.orEmpty().contains("private-output"))
                assertEquals(WorkflowStatus.PASSED, checked.status)
                assertFalse(checked.setup)
                assertTrue(storage.save())
                val restored = store()
                restored.load()
                assertEquals(listOf(ok), restored.state.value.templates)
                val history = restored.state.value.workflowHistory
                assertEquals(5, history.size)
                assertTrue(history.all { it.log == null && it.template == null })
                assertFalse(root.resolve("data/workspace-recovery.json").readText().contains("unreachable"))
            } finally {
                automation.shutdown()
                root.deleteRecursively()
            }
        }
}
