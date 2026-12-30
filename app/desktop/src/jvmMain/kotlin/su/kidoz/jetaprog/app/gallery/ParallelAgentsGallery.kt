package su.kidoz.jetaprog.app.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.WorktreePlan
import su.kidoz.jetaprog.app.ui.agent.AgentOption
import su.kidoz.jetaprog.app.ui.agent.MainCopyDialog
import su.kidoz.jetaprog.app.ui.agent.ParallelMonitor
import su.kidoz.jetaprog.app.ui.agent.ParallelNavigation
import su.kidoz.jetaprog.app.ui.agent.ParallelSetup
import su.kidoz.jetaprog.app.ui.agent.ProjectRun
import su.kidoz.jetaprog.app.ui.agent.ProjectRunList
import su.kidoz.jetaprog.app.ui.agent.RetryAlternative
import su.kidoz.jetaprog.app.ui.agent.ReviewTask
import su.kidoz.jetaprog.app.ui.agent.ReviewVersion
import su.kidoz.jetaprog.app.ui.agent.RunEvidence
import su.kidoz.jetaprog.app.ui.agent.RunHistory
import su.kidoz.jetaprog.app.ui.agent.RunPage
import su.kidoz.jetaprog.app.ui.agent.TaskVersion
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.viewmodel.MainCopy
import su.kidoz.jetaprog.app.viewmodel.ParallelBatch
import su.kidoz.jetaprog.app.viewmodel.ParallelPreview
import su.kidoz.jetaprog.app.viewmodel.ParallelSlot
import su.kidoz.jetaprog.app.viewmodel.RunPhase

internal val parallelExample =
    ParallelPreview(
        listOf("8f2eda42", "61bc39e1", "f2012039").map { id ->
            val tree = AgentWorktree("/shop.worktrees/$id", "jetaprog/$id")
            WorktreePlan("/shop", tree, mapOf("HEAD" to "3291c01d75", "refs/heads/main" to "3291c01d75"), emptyList())
        },
        listOf(AgentOption("claude", "Claude"), AgentOption("codex", "Codex")),
    )

internal fun sampleEvidence(index: Int): RunEvidence {
    val tree = parallelExample.plans[index].tree
    val original = "fun read(input: String?) {\n    parse(input!!)\n}"
    val guard = listOf("input ?: return", "requireNotNull(input)", "input.orEmpty()")[index]
    val version = ReviewVersion("fun read(input: String?) {\n    val text = $guard\n    parse(text)\n}")
    val files = mapOf("src/Reader.kt" to TaskVersion(version, original))
    val checks = listOf("Command passed", "Not run", "Command failed")[index]
    val message = listOf("Empty input returns early.", "A missing value now fails fast.", "Uses a blank fallback.")
    val task = ReviewTask(tree.path, "Task ${'A' + index}", tree.branch, checks, null, files)
    return RunEvidence(task, reply = message[index])
}

internal fun measuredEvidence(index: Int): RunEvidence {
    val sample = sampleEvidence(index)
    val report =
        when (index) {
            0 -> AgentUsageReport(1L, "Claude", null, 14820, 200000, 0.21, "USD")
            1 -> AgentUsageReport(1L, "Codex", null, 9430, 128000, 0.14, "USD")
            else -> null
        }
    return sample.copy(usage = report, eligible = listOf("src/Reader.kt"))
}

@Composable
internal fun ParallelAgentsSpecimen() {
    var current by remember { mutableStateOf<ParallelBatch?>(null) }
    var retry by remember { mutableStateOf<String?>(null) }
    var copy by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(emptyList<ParallelBatch>()) }
    val navigation: ParallelNavigation = { page, back ->
        if (page == RunPage.PROJECTS) {
            val reports =
                current
                    ?.slots
                    .orEmpty()
                    .indices
                    .map(::measuredEvidence)
            val shop = ProjectRun("shop", "/shop", current, history.size, reports, back)
            val docs = ProjectRun("docs", "/docs", null, 0, emptyList(), back)
            ProjectRunList(listOf(shop, docs), back)
        } else {
            RunHistory(history, false, { saved ->
                history = listOfNotNull(current) + (history - saved)
                current = saved
                back()
            }, { history = history - it }, back)
        }
    }
    Box(Modifier.size(Dimensions.dialogSettingsWidth.dp, Dimensions.dialogSettingsHeight.dp)) {
        val batch = current
        if (batch == null) {
            ParallelSetup(parallelExample, { ref, prompt, options, limits ->
                val slots =
                    options.mapIndexed { i, option ->
                        ParallelSlot(parallelExample.plans[i].tree, option, RunPhase.DONE)
                    }
                current =
                    ParallelBatch(
                        prompt,
                        ref,
                        parallelExample.plans
                            .first()
                            .bases
                            .getValue(ref),
                        slots,
                        limits = limits,
                    )
                null
            }, {}, navigation)
        } else {
            val reports = batch.slots.indices.map(::measuredEvidence)
            val index = batch.slots.indexOfFirst { it.tree.path == retry }
            val pick = batch.slots.indexOfFirst { it.tree.path == copy }
            when {
                index >= 0 -> {
                    RetryAlternative(batch, index, parallelExample, { option ->
                        val slots = batch.slots.toMutableList()
                        slots[index] = slots[index].copy(option = option, attempt = slots[index].attempt + 1)
                        current = batch.copy(slots = slots, preferred = batch.preferred?.takeUnless { it == retry })
                        null
                    }, { retry = null })
                }

                pick >= 0 -> {
                    val tree = batch.slots[pick].tree
                    MainCopyDialog(tree.branch, reports[pick].eligible, { file ->
                        val version = checkNotNull(reports[pick].task).files.getValue(file)
                        MainCopy(tree.path, file, version.original, checkNotNull(version.version).text, 0, null)
                    }, {}, { copy = null }, { copy = null })
                }

                else -> {
                    ParallelMonitor(batch, reports, {}, {}, { path ->
                        current = batch.copy(preferred = path.takeUnless { batch.preferred == it })
                    }, {
                        history = listOf(batch) + history
                        current = null
                    }, { _, _ -> }, { current = null }, { retry = it }, { copy = it }, navigation = navigation)
                }
            }
        }
    }
}
