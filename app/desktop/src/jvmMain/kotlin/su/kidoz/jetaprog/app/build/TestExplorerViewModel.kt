package su.kidoz.jetaprog.app.build

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.FeatureLifecycleManager
import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.DotNetTestRequest
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.TestOutcome
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State

@Immutable
internal data class TestTarget(
    val path: String,
    val framework: String?,
)

internal fun DotNetWorkspace.testTargets(): List<TestTarget> =
    targets
        .filter { it.test && (it.path.endsWith(".csproj", true) || it.path.endsWith(".dplproj", true)) }
        .map { TestTarget(it.path, it.framework) }
        .distinct()

internal interface TestExplorerSession {
    val state: StateFlow<DotNetWorkspace>

    fun dispatch(intent: DotNetIntent)

    suspend fun executeTests(
        entry: String,
        key: TestTarget,
        request: DotNetTestRequest,
    ): List<DotNetTest>
}

@Immutable
internal data class TestExplorerState(
    val entry: String? = null,
    val scope: TestTarget? = null,
    val tests: Map<TestTarget, List<DotNetTest>> = emptyMap(),
    val errors: Map<TestTarget, String> = emptyMap(),
    val active: TestTarget? = null,
    val discovering: Boolean = false,
    val debugging: Boolean = false,
    val query: String = "",
    val failedOnly: Boolean = false,
    val stopped: Boolean = false,
) : State {
    fun includes(target: TestTarget): Boolean = scope == null || scope == target

    fun failures(target: TestTarget): List<DotNetTest> =
        tests[target].orEmpty().filter { it.outcome == TestOutcome.FAILED && it.selector != null }
}

internal sealed interface TestExplorerIntent : Intent {
    data object Sync : TestExplorerIntent

    data object Discover : TestExplorerIntent

    data object RunAll : TestExplorerIntent

    data object RerunFailed : TestExplorerIntent

    data object Stop : TestExplorerIntent

    data object ToggleFailed : TestExplorerIntent

    data class Scope(
        val target: TestTarget?,
    ) : TestExplorerIntent

    data class Query(
        val value: String,
    ) : TestExplorerIntent

    data class RunSource(
        val entry: String,
        val target: TestTarget,
        val path: String,
        val test: CSharpTest,
        val debug: Boolean,
    ) : TestExplorerIntent

    data class Run(
        val target: TestTarget,
        val test: DotNetTest,
        val debug: Boolean = false,
    ) : TestExplorerIntent
}

internal fun testExplorerFeature(
    scope: CoroutineScope,
    session: TestExplorerSession,
) = FeatureLifecycleManager(
    scope = scope,
    create = { saved: TestExplorerState? -> TestExplorerViewModel(session, saved) },
    save = { it.state.value },
    changes = { it.state },
    busy = { it.state.value.active != null },
)

private fun DotNetWorkspace.restoreTests(saved: TestExplorerState?): TestExplorerState {
    if (saved == null || saved.entry != entry) return TestExplorerState(entry = entry)
    if (!evaluated || loading || problem != null) return saved
    return saved.retainTargets(testTargets())
}

private fun TestExplorerState.retainTargets(targets: List<TestTarget>): TestExplorerState =
    copy(
        scope = scope?.takeIf { it in targets },
        tests = tests.filterKeys { it in targets },
        errors = errors.filterKeys { it in targets },
    )

internal class TestExplorerViewModel(
    private val session: TestExplorerSession,
    saved: TestExplorerState? = null,
) : MviViewModel<TestExplorerIntent, TestExplorerState, Effect>(session.state.value.restoreTests(saved)) {
    private var running: Job? = null

    init {
        viewModelScope.launch {
            session.state.collect { workspace ->
                val targets = workspace.testTargets()
                if (workspace.entry != currentState.entry) {
                    running?.cancel()
                    updateState { TestExplorerState(entry = workspace.entry) }
                } else if (workspace.evaluated && !workspace.loading && workspace.problem == null) {
                    if (currentState.active?.let { it !in targets } == true) stop()
                    updateState { retainTargets(targets) }
                }
            }
        }
    }

    override suspend fun handleIntent(intent: TestExplorerIntent) {
        when (intent) {
            TestExplorerIntent.Sync -> {
                session.dispatch(DotNetIntent.Sync)
            }

            TestExplorerIntent.Stop -> {
                stop()
            }

            TestExplorerIntent.ToggleFailed -> {
                updateState { copy(failedOnly = !failedOnly) }
            }

            is TestExplorerIntent.Query -> {
                updateState { copy(query = intent.value) }
            }

            is TestExplorerIntent.Scope -> {
                if (currentState.active == null) {
                    updateState { copy(scope = intent.target, failedOnly = false) }
                }
            }

            else -> {
                start(intent)
            }
        }
    }

    private fun stop() {
        running?.cancel()
        updateState { copy(active = null, debugging = false, stopped = true) }
    }

    private fun start(intent: TestExplorerIntent) {
        val state = currentState
        val workspace = session.state.value
        val entry = workspace.entry ?: return
        if (state.active != null || state.entry != entry || !workspace.evaluated || workspace.loading ||
            workspace.problem != null
        ) {
            return
        }
        val source = intent as? TestExplorerIntent.RunSource
        if (source != null && !source.belongsTo(workspace)) return
        val targets = if (source != null) listOf(source.target) else workspace.testTargets().filter(state::includes)
        val jobs =
            targets.mapNotNull { target ->
                val request =
                    when (intent) {
                        TestExplorerIntent.Discover -> {
                            DotNetTestRequest.Discover
                        }

                        TestExplorerIntent.RunAll -> {
                            DotNetTestRequest.All
                        }

                        TestExplorerIntent.RerunFailed -> {
                            state.failures(target).takeIf { it.isNotEmpty() }?.let {
                                DotNetTestRequest.Selected(it)
                            }
                        }

                        is TestExplorerIntent.RunSource -> {
                            val matches = intent.test.select(state.tests[target].orEmpty())
                            // Re-discover a VSTest class so newly added methods and data cases aren't skipped.
                            // Platform IDs can come exclusively from an earlier TRX run.
                            if (matches.isEmpty() || (intent.test.method == null && !matches.first().platform)) {
                                DotNetTestRequest.Discover
                            } else {
                                DotNetTestRequest.Selected(matches, intent.debug)
                            }
                        }

                        is TestExplorerIntent.Run -> {
                            if (target == intent.target && intent.test.selector != null &&
                                intent.test in state.tests[target].orEmpty()
                            ) {
                                DotNetTestRequest.Selected(listOf(intent.test), debug = intent.debug)
                            } else {
                                null
                            }
                        }

                        else -> {
                            null
                        }
                    }
                request?.let { target to it }
            }
        if (jobs.isEmpty()) return
        updateState {
            copy(
                active = jobs.first().first,
                scope = source?.target ?: scope,
                query = if (source != null) "" else query,
                discovering = jobs.first().second == DotNetTestRequest.Discover,
                debugging = source?.debug ?: (intent is TestExplorerIntent.Run && intent.debug),
                stopped = false,
                failedOnly = if (source != null || intent == TestExplorerIntent.Discover) false else failedOnly,
            )
        }
        running =
            viewModelScope.launch {
                for ((target, request) in jobs) {
                    currentCoroutineContext().ensureActive()
                    updateState { copy(active = target, errors = errors - target) }
                    try {
                        val resolved =
                            if (source != null &&
                                request == DotNetTestRequest.Discover
                            ) {
                                discover(source)
                            } else {
                                request
                            }
                        val results = session.executeTests(entry, target, resolved)
                        currentCoroutineContext().ensureActive()
                        updateState {
                            val updated =
                                if (resolved is DotNetTestRequest.Selected) {
                                    val replacements = results.associateBy { it.selector }
                                    tests[target].orEmpty().map { replacements[it.selector] ?: it }
                                } else {
                                    results
                                }
                            copy(tests = tests + (target to updated))
                        }
                    } catch (_: CancellationException) {
                        // Debugger Stop cancels the host scope. An outer cancellation already updated state.
                        currentCoroutineContext().ensureActive()
                        updateState { copy(active = null, debugging = false, stopped = true) }
                        return@launch
                    } catch (failure: Exception) {
                        currentCoroutineContext().ensureActive()
                        updateState {
                            val message = failure.message ?: "Test command failed."
                            copy(errors = errors + (target to message))
                        }
                    }
                }
                updateState { copy(active = null, debugging = false) }
            }
    }

    private fun TestExplorerIntent.RunSource.belongsTo(workspace: DotNetWorkspace): Boolean =
        entry == workspace.entry &&
            workspace.targets.any {
                it.test && it.path == target.path && it.framework == target.framework && path in it.sources
            }

    private suspend fun discover(source: TestExplorerIntent.RunSource): DotNetTestRequest.Selected {
        val found = session.executeTests(source.entry, source.target, DotNetTestRequest.Discover)
        currentCoroutineContext().ensureActive()
        check(source.belongsTo(session.state.value)) { "The test project changed. Sync .NET again." }
        updateState {
            val previous = tests[source.target].orEmpty().associateBy { it.selector }
            val rows =
                found.map { row ->
                    val prior = row.selector?.let(previous::get)
                    if (prior != null && prior.platform == row.platform && prior.name == row.name) prior else row
                }
            copy(tests = tests + (source.target to rows), discovering = false)
        }
        val matches = source.test.select(found)
        check(matches.isNotEmpty()) {
            "Cannot identify ${source.test.label} safely. Select a test in Test Explorer. " +
                "Some adapters need a project run to report test IDs and class names."
        }
        return DotNetTestRequest.Selected(matches, source.debug)
    }
}
