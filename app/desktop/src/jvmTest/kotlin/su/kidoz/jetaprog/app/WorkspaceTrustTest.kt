package su.kidoz.jetaprog.app

import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.plugin.ProjectLanguageServers
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WorkspaceTrustTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun restrictedLanguagesWaitBeforeResolvingCommandsAndShareTheDecision() =
        runTest {
            val temp = Files.createTempDirectory("trust-languages").toRealPath().toFile()
            try {
                val root = temp.resolve("repo").apply { mkdir() }
                val languages = listOf("python", "rust", "typescript", "java", "kotlin")
                val documents = languages.associateBy { root.resolve(it).toURI().toString() }
                val registry = mockk<LanguageRegistry>(relaxed = true)
                every { registry.openDocuments } returns MutableStateFlow(documents)
                var decisions = 0
                val trust = WorkspaceTrust(root.path, { ++decisions == 2 }, temp.resolve("private"))
                val resolved = mutableSetOf<String>()
                val observers =
                    languages.map { language ->
                        ProjectLanguageServers<String>(
                            registry = registry,
                            idleMillis = MutableStateFlow(1000L),
                            languages = listOf(language),
                            rootOf = { it },
                            resolveDocument = { _, _ ->
                                resolved.add(language)
                                root.path
                            },
                            configurations = { listOf(LspServerConfig(language, language, listOf("fake"))) },
                        ).start(backgroundScope, trust::awaitTrusted)
                    }
                runCurrent()
                assertEquals(1, decisions)
                assertTrue(resolved.isEmpty())
                coVerify(exactly = 0) { registry.registerLspServer(any(), any(), any()) }
                assertTrue(trust.allow(reconsider = true))
                runCurrent()
                assertEquals(languages.toSet(), resolved)
                coVerify(exactly = languages.size) { registry.registerLspServer(any(), any(), any()) }
                observers.forEach { it.cancel() }
                runCurrent()
            } finally {
                temp.deleteRecursively()
            }
        }

    @Test
    fun trustIsSharedAcrossServicesAndStoredOutsideTheCheckout() =
        runBlocking {
            val temp = Files.createTempDirectory("trust-settings").toFile()
            try {
                val root = temp.resolve("repo").apply { mkdir() }
                val storage = temp.resolve("private")
                var prompts = 0
                val trust = WorkspaceTrust(root.path, { ++prompts == 2 }, storage)
                val processes = ProjectProcesses(io.mockk.mockk(), trust)
                assertTrue(processes.execute(listOf("git", "status"), root.path).isFailure)
                assertTrue(
                    processes
                        .start(
                            su.kidoz.jetaprog.platform.process
                                .ProcessConfig(listOf("demo")),
                        ).isFailure,
                )
                assertTrue(prompts == 1)
                assertTrue(trust.allow(reconsider = true))
                assertTrue(WorkspaceTrust(root.path, { error("Repeated trust prompt") }, storage).allow())
                assertTrue(root.listFiles().orEmpty().isEmpty())
            } finally {
                temp.deleteRecursively()
            }
        }

    @Test
    fun openingRepositoryRequestsTrustBeforeBackgroundStatus() =
        runBlocking {
            val root = Files.createTempDirectory("repo-trust").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                root.resolve(".git/refs/heads").mkdirs()
                root.resolve(".git/objects").mkdirs()
                root.resolve(".git/HEAD").writeText("ref: refs/heads/main\n")
                root.resolve(".jetaprog").mkdir()
                root.resolve(".jetaprog/trust.json").writeText("true")
                app.openProject(root.path)
                val request =
                    withTimeoutOrNull(3000) {
                        app.gradleApprovals.requests
                            .filterNotNull()
                            .first()
                    }
                assertNotNull(request)
                assertTrue(request.title.contains("Trust"))
                assertTrue(request.message.contains(root.path))
                request.deny()
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
