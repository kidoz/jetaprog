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
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.gallery.ParallelAgentsSpecimen
import su.kidoz.jetaprog.app.gallery.measuredEvidence
import su.kidoz.jetaprog.app.gallery.parallelExample
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.Alternative
import su.kidoz.jetaprog.app.viewmodel.CopyDecision
import su.kidoz.jetaprog.app.viewmodel.MainCopy
import su.kidoz.jetaprog.app.viewmodel.ParallelBatch
import su.kidoz.jetaprog.app.viewmodel.ParallelLimits
import su.kidoz.jetaprog.app.viewmodel.ParallelSlot
import su.kidoz.jetaprog.app.viewmodel.RunPhase
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ParallelAgentBrowserUiTest {
    private val slots =
        listOf("Return early.", "Fail fast.").mapIndexed { i, approach ->
            ParallelSlot(
                parallelExample.plans[i].tree,
                Alternative(parallelExample.agents[i], approach),
                RunPhase.DONE,
                usage = measuredEvidence(i).usage,
                elapsedMillis = 34_000,
            )
        }
    private val batch =
        ParallelBatch(
            "Handle missing input in Reader.kt",
            "refs/heads/main",
            "3291c01d75",
            slots,
            slots.first().tree.path,
            startedAt = 1781100000000L,
            limits = ParallelLimits(10, 0.5),
        )

    @Test
    fun dashboardFocusesTheOwningWindowAndRoutesOnlyToThatSession() {
        val root = Files.createTempDirectory("parallel-windows").toRealPath().toFile()
        val windows = ProjectWindows()
        val first = windows.open.single()
        windows.newWindow()
        val second = windows.open.last()
        var focused = 0
        var dismissed = 0
        second.focus = { focused++ }
        try {
            runBlocking {
                first.initialize()
                first.requestOpen(root.resolve("parser").apply { mkdir() }.path)
                second.initialize()
                second.requestOpen(root.resolve("docs").apply { mkdir() }.path)
            }
            val manager = checkNotNull(first.app.session.value).parallelAgents
            runDesktopComposeUiTest(950, 740) {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        RunBrowser(first, manager, { dismissed++ }, RunPage.PROJECTS, {})
                    }
                }
                onNodeWithText("parser").assertIsDisplayed()
                onNodeWithText("docs").assertIsDisplayed()
                onNodeWithContentDescription("Find project").performTextInput("docs")
                onNodeWithText("Set up").performClick()
                assertEquals(1, focused)
                assertEquals(1, dismissed)
                assertTrue(first.parallelRequests.tryReceive().isFailure)
                assertSame(second.app.session.value, second.parallelRequests.tryReceive().getOrThrow())
            }
        } finally {
            runBlocking { windows.open.forEach { it.app.shutdown() } }
            root.deleteRecursively()
        }
    }

    @Test
    fun movingBetweenProjectsHistoryAndSetupPreservesTheDraft() =
        runDesktopComposeUiTest(950, 740) {
            setContent { JetaProgTheme(darkTheme = true) { ParallelAgentsSpecimen() } }
            onNodeWithContentDescription("Shared task").performTextInput(batch.prompt)
            onNodeWithText("Projects").performClick()
            onNodeWithText("shop").assertIsDisplayed()
            onNodeWithText("Back").performClick()
            onNodeWithText("History").performClick()
            onNodeWithText("No archived runs yet").assertIsDisplayed()
            onNodeWithText("Back").performClick()
            onNodeWithText("Run 2 agents").performScrollTo().performClick()
            onNodeWithText(batch.prompt).assertIsDisplayed()
            onNodeWithText("New run").performScrollTo().performClick()
            onNodeWithText("History").performClick()
            onNodeWithText("Open run").performScrollTo().performClick()
            onNodeWithText(batch.prompt).assertIsDisplayed()
        }

    @Test
    fun limitsValidateAndReachTheLaunchCallback() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(950, 740) {
                val requests = mutableListOf<ParallelLimits>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        ParallelSetup(parallelExample, { _, _, _, limits ->
                            requests += limits
                            null
                        }, {}, navigation = { _, _ -> })
                    }
                }
                onNodeWithContentDescription("Shared task").performTextInput(batch.prompt)
                onNodeWithText("Per-agent limits", substring = true).performScrollTo().performClick()
                onNodeWithContentDescription("Minutes").performTextReplacement("1441")
                onNodeWithText("Run 2 agents").assertIsNotEnabled()
                onNodeWithContentDescription("Minutes").performTextReplacement("10")
                onNodeWithContentDescription("Cost").performTextReplacement("NaN")
                onNodeWithText("Run 2 agents").assertIsNotEnabled()
                onNodeWithContentDescription("Cost").performTextReplacement("0.50")
                onNodeWithText("Run 2 agents").performScrollTo().assertIsEnabled()
                onRoot().saveUiArtifacts("parallel-limits-$dark")
                onNodeWithText("Run 2 agents").performClick()
                assertEquals(listOf(batch.limits), requests)
            }
        }
    }

    @Test
    fun historyMatchesAcrossAttemptsAndRequiresConfirmationToForget() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(950, 740) {
                val earlier = slots.first().copy(tree = parallelExample.plans.last().tree, phase = RunPhase.STOPPED)
                val saved =
                    batch.copy(
                        slots = listOf(slots.first().copy(attempt = 2), slots.last()),
                        previous = listOf(earlier),
                    )
                val busy = mutableStateOf(true)
                val events = mutableListOf<ParallelBatch>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        RunHistory(listOf(saved), busy.value, { events += it }, { events += it }, {})
                    }
                }
                onNodeWithText("Open run").assertIsNotEnabled()
                onNodeWithContentDescription("Search runs").performTextInput("other task")
                onNodeWithText("No matching runs").assertIsDisplayed()
                busy.value = false
                onNodeWithContentDescription("Search runs").performTextReplacement("reader STOPPED")
                onNodeWithText("Previous attempts (1)").performClick()
                onNodeWithText("Open run").performScrollTo().performClick()
                onRoot().saveUiArtifacts("parallel-history-$dark")
                onNodeWithText("Forget…").performScrollTo().performClick()
                assertEquals(listOf(saved), events)
                onNodeWithText("Forget run").performScrollTo().performClick()
                assertEquals(listOf(saved, saved), events)
            }
        }
    }

    @Test
    fun dashboardPrioritizesRequestsAndOpensTheFilteredProject() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(950, 740) {
                val waiting =
                    AgentCheckoutSummary(
                        AgentCheckout.WORKTREE,
                        "B",
                        status = AgentSessionStatus.WAITING_APPROVAL,
                        statusLabel = "Waiting for approval",
                    )
                val active = batch.copy(slots = slots.map { it.copy(phase = RunPhase.ACTIVE) }, preferred = null)
                val opened = mutableListOf<String>()
                val reports = slots.indices.map(::measuredEvidence)
                val live = listOf(reports.first().copy(activity = SessionActivity(waiting)), reports.last())
                val rows =
                    listOf(
                        ProjectRun("docs", "/work/docs", null, 0, emptyList()) { opened += "docs" },
                        ProjectRun("store", "/work/store", batch.copy(prompt = "Test the cart"), 4, reports) {
                            opened += "store"
                        },
                        ProjectRun("parser", "/work/parser", active, 2, live) { opened += "parser" },
                    )
                setContent { JetaProgTheme(darkTheme = dark) { ProjectRunList(rows, {}) } }
                onNodeWithText("3 open projects  ·  2 active  ·  1 waiting", substring = true).assertIsDisplayed()
                onRoot().saveUiArtifacts("parallel-projects-$dark")
                onNodeWithContentDescription("Find project").performTextInput("reader")
                onNodeWithText("Open monitor").performClick()
                assertEquals(listOf("parser"), opened)
                onNodeWithContentDescription("Find project").performTextReplacement("docs")
                onNodeWithText("Set up").performClick()
                assertEquals(listOf("parser", "docs"), opened)
            }
        }
    }

    @Test
    fun conflictingFilesRequireAChoiceAndOnlySelectedResultsAreSubmitted() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(990, 770) {
                val tree = slots.first().tree
                val reader =
                    MainCopy(
                        tree.path,
                        "src/Reader.kt",
                        "val text = raw.trim()",
                        "val text = raw.orEmpty()",
                        0,
                        null,
                        "Main changed since the run began.",
                    )
                val test = MainCopy(tree.path, "test/ReaderTest.kt", null, "check(read(null).isEmpty())", 0, null)
                val plans = listOf(reader, test).associateBy { it.relative }
                val copies = mutableListOf<CopyDecision>()
                val merged = "val text = raw.orEmpty().trim()"
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        MainCopyDialog(
                            tree.branch,
                            plans.keys.toList(),
                            { plans.getValue(it) },
                            { copies += it },
                            {},
                            {},
                        )
                    }
                }
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Use preferred").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Bring 0 files").assertIsNotEnabled()
                onNodeWithText("Use preferred").performClick()
                onNodeWithText("Keep Main").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Include file").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Bring 0 files").assertIsNotEnabled()
                onNodeWithText("Include file").performClick()
                onNodeWithText("Next file").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Edit result").fetchSemanticsNodes().isNotEmpty()
                }
                onRoot().saveUiArtifacts("parallel-conflict-$dark")
                onNodeWithText("Edit result").performClick()
                onNodeWithContentDescription("Result in Main").performTextReplacement(merged)
                onNodeWithText("Use edited text").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Edited result").fetchSemanticsNodes().isNotEmpty()
                }
                onRoot().saveUiArtifacts("parallel-resolved-$dark")
                assertTrue(copies.isEmpty())
                onNodeWithText("Bring 2 files").performClick()
                waitUntil(timeoutMillis = 5000) { copies.size == 2 }
                assertEquals(listOf(CopyDecision(test), CopyDecision(reader, merged)), copies)
            }
        }
    }
}
