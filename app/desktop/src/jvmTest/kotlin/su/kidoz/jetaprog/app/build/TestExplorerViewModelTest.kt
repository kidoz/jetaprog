package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.DotNetTestCase
import su.kidoz.jetaprog.build.dotnet.DotNetTestRequest
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.TestOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class TestExplorerViewModelTest {
    private val app = DotNetTarget("/repo/App.csproj", "net10.0", true, false, "App", "14.0")
    private val suite = app.copy(path = "/repo/App.Tests.csproj", test = true, sources = setOf("/repo/Suite.cs"))
    private val workspace =
        DotNetWorkspace(
            entry = "/repo/App.slnx",
            evaluated = true,
            targets = listOf(app, suite, suite.copy(framework = "net11.0")),
        )
    private val passing =
        DotNetTest("Suite.Passes", cases = listOf(DotNetTestCase("Passes", TestOutcome.PASSED, 1, "")))
    private val failing =
        DotNetTest("Suite.Fails", cases = listOf(DotNetTestCase("Fails", TestOutcome.FAILED, 2, "Broken")))

    private class Session(
        workspace: DotNetWorkspace,
    ) : TestExplorerSession {
        override val state = MutableStateFlow(workspace)
        val calls = mutableListOf<Pair<TestTarget, DotNetTestRequest>>()
        var execute: suspend (TestTarget, DotNetTestRequest) -> List<DotNetTest> = { _, _ -> emptyList() }
        var syncs = 0

        override fun dispatch(intent: DotNetIntent) {
            assertEquals(DotNetIntent.Sync, intent)
            syncs++
        }

        override suspend fun executeTests(
            entry: String,
            key: TestTarget,
            request: DotNetTestRequest,
        ): List<DotNetTest> {
            calls.add(key to request)
            return execute(key, request)
        }
    }

    private fun exercise(block: suspend (Session, TestExplorerViewModel) -> Unit) =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val session = Session(workspace)
            val vm = TestExplorerViewModel(session)
            try {
                block(session, vm)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun reopeningCancelsExpiryAndLaterRestoresOnlyMatchingSolutionState() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val session = Session(workspace)
            val feature = testExplorerFeature(backgroundScope, session)
            try {
                val model = assertNotNull(feature.activate(showPanel = true))
                val target = workspace.testTargets().first()
                model.perform(TestExplorerIntent.Scope(target))
                model.perform(TestExplorerIntent.Query("Suite"))
                model.perform(TestExplorerIntent.ToggleFailed)
                session.execute = { _, _ -> listOf(failing) }
                model.perform(TestExplorerIntent.RunAll)
                feature.hidePanel()
                advanceTimeBy(119_999)
                assertSame(model, feature.activate(showPanel = true))
                advanceTimeBy(3.minutes)
                assertSame(model, feature.current.value)
                feature.hidePanel()
                advanceTimeBy(2.minutes)
                runCurrent()
                assertNull(feature.current.value)
                assertEquals(0, session.state.subscriptionCount.value)
                val next = assertNotNull(feature.activate(showPanel = true))
                assertNotSame(model, next)
                assertEquals(model.state.value, next.state.value)
                next.perform(TestExplorerIntent.RerunFailed)
                assertEquals(DotNetTestRequest.Selected(listOf(failing)), session.calls.last().second)
                feature.hidePanel()
                advanceTimeBy(2.minutes)
                runCurrent()
                session.state.value = workspace.copy(entry = "/repo/Other.sln")
                val changed = assertNotNull(feature.activate(showPanel = true))
                assertEquals(TestExplorerState(entry = "/repo/Other.sln"), changed.state.value)
            } finally {
                feature.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun hiddenRunGetsAFullIdleIntervalAfterCompletionAndShutdownCancelsImmediately() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val session = Session(workspace)
            val feature = testExplorerFeature(backgroundScope, session)
            try {
                val finish = CompletableDeferred<Unit>()
                session.execute = { _, _ ->
                    finish.await()
                    listOf(passing)
                }
                val model = assertNotNull(feature.activate(showPanel = true))
                model.perform(TestExplorerIntent.RunAll)
                feature.hidePanel()
                advanceTimeBy(3.minutes)
                assertSame(model, feature.current.value)
                assertEquals("Test Explorer (running)", feature.description("Test Explorer"))
                finish.complete(Unit)
                advanceTimeBy(119_999)
                assertSame(model, feature.current.value)
                advanceTimeBy(1)
                runCurrent()
                assertNull(feature.current.value)
                var cancelled = false
                session.execute = { _, _ ->
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                }
                assertNotNull(feature.activate(showPanel = true)).perform(TestExplorerIntent.Discover)
                feature.dispose()
                assertTrue(cancelled)
                assertNull(feature.current.value)
                assertNull(feature.activate(showPanel = true))
            } finally {
                feature.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun onlyRunsTrustedScopeAndKeepsOtherResultsOnRetry() =
        exercise { session, vm ->
            val (first, second) = workspace.testTargets()
            session.state.value = workspace.copy(evaluated = false)
            vm.perform(TestExplorerIntent.Discover)
            vm.perform(TestExplorerIntent.RunAll)
            assertTrue(session.calls.isEmpty())
            vm.perform(TestExplorerIntent.Sync)
            assertEquals(1, session.syncs)
            session.state.value = workspace
            session.execute = { target, _ -> if (target == first) listOf(passing, failing) else listOf(passing) }
            vm.perform(TestExplorerIntent.RunAll)
            assertEquals(listOf(first, second), session.calls.map { it.first })
            val fixed = failing.copy(cases = passing.cases)
            session.execute = { _, _ -> listOf(fixed) }
            vm.perform(TestExplorerIntent.RerunFailed)
            assertEquals(first to DotNetTestRequest.Selected(listOf(failing)), session.calls.last())
            assertEquals(listOf(passing, fixed), vm.state.value.tests[first])
            assertEquals(listOf(passing), vm.state.value.tests[second])
            vm.perform(TestExplorerIntent.Scope(second))
            vm.perform(TestExplorerIntent.Discover)
            assertEquals(second to DotNetTestRequest.Discover, session.calls.last())
            session.state.value = workspace.copy(entry = "/repo/Other.sln")
            assertTrue(
                vm.state.value.tests
                    .isEmpty(),
            )
            assertNull(vm.state.value.scope)
        }

    @Test
    fun debuggingOnlyRunsTheSelectedRowAndSupportsDebuggerStop() =
        exercise { session, vm ->
            val key = workspace.testTargets().first()
            val debug = TestExplorerIntent.Run(key, passing, debug = true)
            vm.perform(debug)
            assertTrue(session.calls.isEmpty())
            session.execute = { _, _ -> listOf(passing, failing) }
            vm.perform(TestExplorerIntent.RunAll)
            session.execute = { _, _ -> throw kotlinx.coroutines.CancellationException("Debugger Stop") }
            vm.perform(debug)
            assertEquals(key to DotNetTestRequest.Selected(listOf(passing), debug = true), session.calls.last())
            assertTrue(vm.state.value.stopped)
            assertNull(vm.state.value.active)
            assertEquals(listOf(passing, failing), vm.state.value.tests[key])
        }

    @Test
    fun partialFailureDoesNotHideOtherFrameworkAndStopCancelsActiveCommand() =
        exercise { session, vm ->
            val (first, second) = workspace.testTargets()
            session.execute = { target, _ -> if (target == first) error("Build failed") else listOf(passing) }
            vm.perform(TestExplorerIntent.Discover)
            assertEquals("Build failed", vm.state.value.errors[first])
            assertEquals(listOf(passing), vm.state.value.tests[second])
            var cancelled = false
            session.execute = { _, _ ->
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
            vm.perform(TestExplorerIntent.RunAll)
            assertEquals(first, vm.state.value.active)
            vm.perform(TestExplorerIntent.Stop)
            assertTrue(cancelled)
            assertNull(vm.state.value.active)
            assertTrue(vm.state.value.stopped)
            assertEquals(3, session.calls.size)
        }

    @Test
    fun editorDiscoversOnlyTheOwningTargetAndDebugsOnlyTheChosenClass() =
        exercise { session, vm ->
            val (key, other) = workspace.testTargets()
            val source =
                TestExplorerIntent.RunSource(
                    requireNotNull(workspace.entry),
                    key,
                    "/repo/Suite.cs",
                    CSharpTest("Suite", "Passes"),
                    false,
                )
            val unrelated = DotNetTest("SuiteExtra.Passes")
            session.execute = { _, request ->
                when (request) {
                    DotNetTestRequest.Discover -> listOf(passing, failing, unrelated)
                    is DotNetTestRequest.Selected -> request.tests
                    else -> error("Must never run the whole assembly")
                }
            }
            vm.perform(TestExplorerIntent.Scope(other))
            vm.perform(source.copy(entry = "stale"))
            vm.perform(source.copy(path = "stale"))
            assertTrue(session.calls.isEmpty())
            vm.perform(source)
            assertEquals(key, vm.state.value.scope)
            assertEquals(key to DotNetTestRequest.Discover, session.calls.first())
            assertEquals(key to DotNetTestRequest.Selected(listOf(passing)), session.calls.last())
            vm.perform(source.copy(test = CSharpTest("Suite", null), debug = true))
            assertEquals(
                key to DotNetTestRequest.Selected(listOf(passing, failing), debug = true),
                session.calls.last(),
            )
            assertEquals(4, session.calls.size)
            vm.perform(source.copy(test = CSharpTest("Unknown", "Passes")))
            assertEquals(key to DotNetTestRequest.Discover, session.calls.last())
            assertTrue(
                vm.state.value.errors
                    .getValue(key)
                    .contains("Unknown.Passes"),
            )
        }

    @Test
    fun dotPrologTestProjectsAreSelectableAlongsideCSharp() {
        val rules = suite.copy(path = "/repo/Rules.dplproj")
        val model = workspace.copy(targets = listOf(app, suite, rules, rules, app.copy(path = "/repo/App.dplproj")))
        val expected = listOf(TestTarget(suite.path, suite.framework), TestTarget(rules.path, rules.framework))
        assertEquals(expected, model.testTargets())
    }
}
