package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.gallery.measuredEvidence
import su.kidoz.jetaprog.app.gallery.parallelExample
import su.kidoz.jetaprog.app.gallery.sampleEvidence
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.Alternative
import su.kidoz.jetaprog.app.viewmodel.CopyDecision
import su.kidoz.jetaprog.app.viewmodel.MainCopy
import su.kidoz.jetaprog.app.viewmodel.ParallelBatch
import su.kidoz.jetaprog.app.viewmodel.ParallelSlot
import su.kidoz.jetaprog.app.viewmodel.RunPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ParallelAgentsUiTest {
    private val prompt = "Handle a missing input in Reader.kt and cover the behavior with a test."
    private val approaches =
        listOf("Return early for missing input.", "Fail fast with a clear error.", "Use a fallback.")
    private val slots =
        parallelExample.plans.mapIndexed { i, plan ->
            ParallelSlot(plan.tree, Alternative(parallelExample.agents[i % 2], approaches[i]), RunPhase.DONE)
        }

    @Test
    fun opensSetupFromGitTabStripAndRequiresAnExplicitRun() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(950, 740) {
                val visible = mutableStateOf(false)
                val requests = mutableListOf<List<Alternative>>()
                val main = AgentCheckoutSummary(AgentCheckout.MAIN, "Main", active = true)
                val actions = AgentWorkspaceSwitcherActions({}, onParallelAgents = { visible.value = true })
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSessionTabs(AgentWorkspaceSwitcherState(main), actions)
                        if (visible.value) {
                            ParallelSetup(parallelExample, { ref, task, options, _ ->
                                assertEquals("HEAD", ref)
                                assertEquals(prompt, task)
                                requests += options
                                null
                            }, { visible.value = false })
                        }
                    }
                }
                onNodeWithContentDescription("Parallel agents").performClick()
                onNodeWithText("Run 2 agents").assertIsNotEnabled()
                onNodeWithContentDescription("Shared task").performTextInput(prompt)
                onNodeWithContentDescription("Approach A").performTextReplacement(approaches.first())
                onNodeWithContentDescription("Approach B").performTextReplacement(approaches[1])
                onRoot().saveUiArtifacts("parallel-setup-$dark")
                onNodeWithText("Add third agent").performClick()
                onNodeWithContentDescription("Approach C").performScrollTo().assertIsDisplayed()
                onNodeWithText("Remove third agent").performScrollTo().performClick()
                assertTrue(requests.isEmpty())
                onNodeWithText("Run 2 agents").performScrollTo().performClick()
                assertEquals(slots.take(2).map { it.option }, requests.single())
            }
        }
    }

    @Test
    fun monitorShowsRequestsAndTargetsOnlyTheSelectedSlot() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(960, 760) {
                val waiting =
                    AgentCheckoutSummary(
                        AgentCheckout.WORKTREE,
                        "B",
                        status = AgentSessionStatus.WAITING_APPROVAL,
                        statusLabel = "Waiting for approval",
                        activitySummary = "Run ./gradlew test in this worktree?",
                    )
                val active = slots[1].copy(phase = RunPhase.ACTIVE)
                val batch = mutableStateOf(ParallelBatch(prompt, "HEAD", "3291c01d75", listOf(slots.first(), active)))
                val reports =
                    mutableStateOf(
                        listOf(
                            sampleEvidence(0),
                            sampleEvidence(1).copy(activity = SessionActivity(waiting)),
                        ),
                    )
                val actions = mutableListOf<String>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        ParallelMonitor(
                            batch.value,
                            reports.value,
                            { actions += "stop $it" },
                            { actions += "all" },
                            { batch.value = batch.value.copy(preferred = it) },
                            { actions += "reset" },
                            { path, target -> actions += "$path $target" },
                            { actions += "close" },
                        )
                    }
                }
                onNodeWithText("Waiting for approval").assertIsDisplayed()
                onRoot().saveUiArtifacts("parallel-monitor-$dark")
                onNodeWithText("View request B").performClick()
                onNodeWithText("Stop B").performClick()
                onNodeWithText("Stop all").performClick()
                val path = active.tree.path
                assertEquals(listOf("$path CHAT", "stop $path", "all"), actions)
                batch.value = batch.value.copy(slots = slots.take(2))
                reports.value = listOf(sampleEvidence(0), sampleEvidence(1))
                onNodeWithText("Prefer A").performClick()
                onNodeWithText("Preferred A").assertIsDisplayed()
                onRoot().saveUiArtifacts("parallel-choice-$dark")
                onNodeWithText("Compare A + B").performClick()
                onNodeWithText("Compare tasks").assertIsDisplayed()
                onRoot().saveUiArtifacts("parallel-compare-$dark")
                reports.value = listOf(sampleEvidence(0), RunEvidence(unavailable = "Closed"))
                onNodeWithText("Two open checkouts are required.").assertIsDisplayed()
                onNodeWithText("Close").performClick()
                onNodeWithText("Closed").assertIsDisplayed()
                onNodeWithText("Compare A + B").assertDoesNotExist()
                onNodeWithText("Prefer B").assertDoesNotExist()
                assertEquals(3, actions.size)
            }
        }
    }

    @Test
    fun compactSetupExposesIncludedFilesAndThirdAgent() =
        runDesktopComposeUiTest(380, 540) {
            val preview = parallelExample.copy(plans = parallelExample.plans.map { it.copy(included = listOf(".env")) })
            var started = 0
            setContent {
                JetaProgTheme {
                    ParallelSetup(preview, { _, _, options, _ ->
                        started = options.size
                        null
                    }, {})
                }
            }
            onNodeWithText(".env", substring = true).performScrollTo().assertIsDisplayed()
            onNodeWithContentDescription("Shared task").performTextInput(prompt)
            onNodeWithText("Add third agent").performScrollTo().performClick()
            onNodeWithText("Run 3 agents").performScrollTo().assertIsDisplayed()
            onRoot().saveUiArtifacts("parallel-narrow")
            onNodeWithText("Run 3 agents").performClick()
            assertEquals(3, started)
        }

    @Test
    fun usageAndPreferredFileActionsAreScopedToOneSlot() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(950, 740) {
                val path = slots.first().tree.path
                val first = slots.first().copy(elapsedMillis = 38000)
                val second = slots[1].copy(elapsedMillis = 23000, attempt = 2)
                val batch = ParallelBatch(prompt, "HEAD", "3291c01d75", listOf(first, second), preferred = path)
                val events = mutableListOf<String>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        ParallelMonitor(
                            batch,
                            listOf(measuredEvidence(0), measuredEvidence(1)),
                            {},
                            {},
                            {},
                            {},
                            { _, _ -> },
                            {},
                            retry = { events += "retry $it" },
                            integrate = { events += "bring $it" },
                        )
                    }
                }
                onNodeWithText("0.350 USD", substring = true).assertIsDisplayed()
                onNodeWithText("14,820 / 200,000", substring = true).assertIsDisplayed()
                onNodeWithText("23 s", substring = true).assertIsDisplayed()
                onRoot().saveUiArtifacts("parallel-usage-$dark")
                onNodeWithText("Retry B…").performScrollTo().performClick()
                onNodeWithText("Bring to Main…").performScrollTo().performClick()
                assertEquals(listOf("retry ${second.tree.path}", "bring $path"), events)
            }
        }
    }

    @Test
    fun mixedCostsKeepCreditsAndDollarsSeparateAndMissingReportsUnknown() =
        runDesktopComposeUiTest(520, 670) {
            val group = ParallelBatch(prompt, "HEAD", "3291c01d75", slots)
            val report = measuredEvidence(1)
            val credits = report.copy(usage = checkNotNull(report.usage).copy(unit = "credits"))
            setContent {
                JetaProgTheme {
                    ParallelMonitor(
                        group,
                        listOf(measuredEvidence(0), credits, measuredEvidence(2)),
                        {},
                        {},
                        {},
                        {},
                        { _, _ -> },
                        {},
                    )
                }
            }
            onNodeWithText("0.210 USD + 0.140 credits", substring = true).assertIsDisplayed()
            onNodeWithText("Cost · Not reported", substring = true).performScrollTo().assertIsDisplayed()
        }

    @Test
    fun retryPreservesTaskAndRequiresThePinnedBase() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(820, 650) {
                val group = ParallelBatch(prompt, "HEAD", "3291c01d75", slots.take(2))
                val selected = mutableListOf<Alternative>()
                val next = parallelExample.copy(plans = listOf(parallelExample.plans.last()))
                val preview = mutableStateOf(next)
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        RetryAlternative(group, 1, preview.value, {
                            selected += it
                            null
                        }, {})
                    }
                }
                onNodeWithText(prompt).assertIsDisplayed()
                onNodeWithContentDescription("Approach B").performTextReplacement("Validate at the call site.")
                onRoot().saveUiArtifacts("parallel-retry-$dark")
                assertTrue(selected.isEmpty())
                onNodeWithText("Run B again").performClick()
                assertEquals("Validate at the call site.", selected.single().approach)
                val moved = next.plans.first().copy(bases = mapOf("HEAD" to "different"))
                preview.value = next.copy(plans = listOf(moved))
                onNodeWithText("Run B again").assertIsNotEnabled()
            }
        }
    }

    @Test
    fun integrationPreviewsDiskTextAndBlocksStaleWritesUntilRefresh() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(970, 740) {
                val slot = slots.first()
                val file = "src/Reader.kt"
                val version = checkNotNull(sampleEvidence(0).task).files.getValue(file)
                val plan = MainCopy(slot.tree.path, file, version.original, checkNotNull(version.version).text, 0, null)
                var fresh = false
                var copied = 0
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        MainCopyDialog(slot.tree.branch, listOf(file), { plan }, {
                            assertEquals(listOf(CopyDecision(plan)), it)
                            check(fresh) { "Main changed" }
                        }, {}, { copied++ })
                    }
                }
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Disk preview · Read-only").fetchSemanticsNodes().isNotEmpty()
                }
                onRoot().saveUiArtifacts("parallel-integrate-$dark")
                onNodeWithText("Replace in Main").performClick()
                onNodeWithText("Main changed").assertIsDisplayed()
                onNodeWithText("Replace in Main").assertIsNotEnabled()
                assertEquals(0, copied)
                fresh = true
                onNodeWithText("Refresh").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Disk preview · Read-only").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Replace in Main").assertIsEnabled().performClick()
                waitUntil(timeoutMillis = 5000) { copied == 1 }
            }
        }
    }

    @Test
    fun threeWayMonitorComparesTheChosenPairAndKeepsMainOut() =
        runDesktopComposeUiTest(1000, 770) {
            val batch = ParallelBatch(prompt, "HEAD", "3291c01d75", slots)
            setContent {
                JetaProgTheme {
                    ParallelMonitor(batch, slots.indices.map(::sampleEvidence), {}, {}, {}, {}, { _, _ -> }, {})
                }
            }
            onNodeWithText("Compare B + C").performScrollTo().performClick()
            onNodeWithText(slots[1].tree.path).assertIsDisplayed()
            onNodeWithText(slots[2].tree.path).assertIsDisplayed()
            onNodeWithText(slots[0].tree.path).assertDoesNotExist()
        }
}
