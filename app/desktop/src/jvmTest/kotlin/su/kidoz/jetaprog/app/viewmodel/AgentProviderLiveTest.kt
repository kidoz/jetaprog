package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.agent.AgentChoice
import su.kidoz.jetaprog.app.agent.AgentLaunch
import su.kidoz.jetaprog.app.agent.installedLaunches
import su.kidoz.jetaprog.app.agent.scanAgentCatalog
import su.kidoz.jetaprog.app.ui.agent.AgentConnection
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.time.TimeSource

/** Explicit opt-in only. Uses the real desktop session path and no IDE tools or checkout data. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentProviderLiveTest {
    @Test
    fun verifySelectedProviders() =
        runBlocking {
            val installed = scanAgentCatalog().installedLaunches().associateBy { it.id }
            val selected =
                System
                    .getProperty("jetaprog.agent.probe")
                    .split(',')
                    .map { it.trim() }
                    .distinct()
            println("PROBE installed=${installed.keys.joinToString()}")
            require(selected.all { it in installed }) { "Choose installed provider IDs with -PagentProbe=id[,id]" }
            val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
            Dispatchers.setMain(dispatcher)
            try {
                val failed =
                    withContext(dispatcher) {
                        selected.filterNot { probe(installed.getValue(it)) }
                    }
                check(failed.isEmpty()) { "Provider checks failed for $failed" }
            } finally {
                Dispatchers.resetMain()
                dispatcher.close()
            }
        }

    private suspend fun probe(launch: AgentLaunch): Boolean {
        val root = createTempDirectory("agent-echo").toFile().canonicalFile
        val vm =
            AgentSessionViewModel(
                root.path,
                JvmFileSystem(),
                agentChoice = AgentChoice(launch),
                discoverAgents = { listOf(launch) },
            )
        val start = TimeSource.Monotonic.markNow()
        val id = launch.id
        var phase = "connect"
        try {
            withTimeout(45000) {
                vm.dispatch(AgentIntent.EnsureConnected)
                val connected = vm.state.first { it.connection == AgentConnection.CONNECTED || it.error != null }
                check(connected.connection == AgentConnection.CONNECTED && connected.agent?.id == id)
                println("PROBE $id connectedMs=${start.elapsedNow().inWholeMilliseconds}")
                for (kind in PermissionKind.entries) {
                    vm.dispatch(AgentIntent.SetPermission(kind, PermissionPolicy.NEVER))
                }
                vm.state.first { state ->
                    PermissionKind.entries.all { state.permissions[it] == PermissionPolicy.NEVER }
                }
            }
            phase = "reply"
            val send = TimeSource.Monotonic.markNow()
            val result =
                withTimeout(90000) {
                    vm
                        .dispatch(
                            AgentIntent.Send("Reply with only JETA_OK_42. Do not use any tools or access any files."),
                        )
                    vm.state.first { it.error != null || (!it.isStreaming && it.turns.isNotEmpty()) }
                }
            check(result.error == null && !result.interrupted)
            val blocks = result.turns.filterIsInstance<Turn.Agent>().flatMap { it.blocks }
            check(blocks.none { it is Block.Tool || it is Block.Approval || it is Block.Diff })
            val answer = blocks.filterIsInstance<Block.Text>().filterNot { it.thought }.joinToString("") { it.text }
            check(answer.trim() == "JETA_OK_42")
            check(result.activeRecordId != null && result.composerInput.isEmpty())
            println("PROBE $id replyMs=${send.elapsedNow().inWholeMilliseconds} exact=true")
            return true
        } catch (failure: Exception) {
            val error =
                vm.state.value.error
                    .orEmpty()
                    .lowercase()
            val reason =
                when {
                    "no models" in error || "no available models" in error -> "no-model"

                    listOf("login", "log in", "authentic", "sign in", "api key", "unauthorized")
                        .any { it in error } -> "auth"

                    listOf("quota", "limit", "credit", "balance").any { it in error } -> "quota"

                    "model" in error -> "model"

                    "network" in error || "connection" in error -> "connection"

                    else -> failure.javaClass.simpleName
                }
            println("PROBE $id phase=$phase issue=$reason elapsedMs=${start.elapsedNow().inWholeMilliseconds}")
            return false
        } finally {
            try {
                vm.shutdown()
            } finally {
                root.deleteRecursively()
            }
        }
    }
}
