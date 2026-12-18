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
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.NuGetChange
import su.kidoz.jetaprog.build.dotnet.NuGetHit
import su.kidoz.jetaprog.build.dotnet.NuGetResults
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

private class TestNuGetSession(
    workspace: DotNetWorkspace,
    private val search: suspend (String, Boolean, Boolean) -> NuGetResults,
) : NuGetSession {
    override val state = MutableStateFlow(workspace)
    val writes = mutableListOf<NuGetChange>()
    var writing: CompletableDeferred<Unit>? = null

    override fun dispatch(intent: DotNetIntent): Unit = error("Unexpected $intent")

    override suspend fun searchPackages(
        term: String,
        prerelease: Boolean,
        exact: Boolean,
    ) = search(term, prerelease, exact)

    override suspend fun applyPackage(
        change: NuGetChange,
        dirty: (String) -> Boolean,
    ) {
        writes.add(change)
        writing?.await()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NuGetViewModelTest {
    @Test
    fun reviewProtectsDirtyFilesAndRequiresConfirmation() =
        runTest {
            val workspace = packageFixture()
            val session =
                TestNuGetSession(workspace) { term, prerelease, exact ->
                    assertEquals("Serilog", term)
                    assertTrue(prerelease && exact)
                    NuGetResults(listOf(NuGetHit("Serilog", "4.2.0", "Local")), emptyList())
                }
            val central = "/repo/Directory.Packages.props"
            val project = workspace.targets.first().path
            var dirty: String? = central
            val reloaded = mutableListOf<String>()
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val model = NuGetViewModel(session, { it == dirty }, { reloaded.addAll(it) })
            try {
                assertEquals("4.0.0", model.perform(NuGetIntent.Open(project, "Serilog")).version)
                model.perform(NuGetIntent.Prerelease(true))
                model.perform(NuGetIntent.Search(true))
                val hit = assertNotNull(model.state.value.results).single()
                model.perform(NuGetIntent.Select(hit.id, hit.version))
                val blocked = model.perform(NuGetIntent.Review(false))
                assertNull(blocked.review)
                assertTrue(central in blocked.error.orEmpty())
                dirty = null
                val change = assertNotNull(model.perform(NuGetIntent.Review(false)).review)
                model.perform(NuGetIntent.CancelReview)
                model.perform(NuGetIntent.Apply)
                assertTrue(session.writes.isEmpty())
                model.perform(NuGetIntent.Review(false))
                model.perform(NuGetIntent.Apply)
                assertEquals(listOf(change), session.writes)
                assertEquals(listOf(project, central), reloaded)
                assertFalse(model.state.value.writing)
                assertNull(model.state.value.review)
            } finally {
                model.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun newReferenceUsesSharedPinUnlessAnExactVersionWasChosen() =
        runTest {
            val workspace = packageFixture()
            val web = workspace.targets.first().copy(packages = emptyList())
            val adjusted = workspace.copy(targets = listOf(web, workspace.targets.last()))
            val session =
                TestNuGetSession(adjusted) { _, _, _ ->
                    NuGetResults(listOf(NuGetHit("Serilog", "4.2.0", "Local")), emptyList())
                }
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val model = NuGetViewModel(session, { false }, {})
            try {
                model.perform(NuGetIntent.Open(web.path))
                val selection = NuGetIntent.Select("Serilog", "4.2.0")
                assertEquals("4.0.0", model.perform(selection).version)
                model.perform(NuGetIntent.Search(true))
                assertEquals("4.2.0", model.perform(selection).version)
                val change = assertNotNull(model.perform(NuGetIntent.Review(false)).review)
                assertEquals("Install", change.action)
                assertEquals(listOf("/repo/Worker.csproj"), change.consumers)
            } finally {
                model.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun hiddenDialogExpiresAndRestoresInputsWithoutRestoringApproval() =
        runTest {
            val session = TestNuGetSession(packageFixture()) { _, _, _ -> error("Unexpected search") }
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val packages = nuGetFeature(backgroundScope, session, { false }, {})
            val project = "/repo/Web.csproj"
            try {
                assertNull(packages.current.value)
                val model = assertNotNull(packages.activate())
                model.perform(NuGetIntent.Open(project, "Serilog"))
                model.perform(NuGetIntent.Query("log"))
                model.perform(NuGetIntent.Prerelease(true))
                model.perform(NuGetIntent.Version("4.2.0"))
                assertNotNull(model.perform(NuGetIntent.Review(false)).review)
                advanceTimeBy(3.minutes)
                assertSame(model, packages.current.value)
                model.perform(NuGetIntent.Close)
                advanceTimeBy(119_999)
                assertSame(model, packages.current.value)
                advanceTimeBy(1)
                runCurrent()
                assertNull(packages.current.value)
                assertNull(packages.description("NuGet"))
                val next = assertNotNull(packages.activate())
                assertNotSame(model, next)
                val restored = next.perform(NuGetIntent.Open(null))
                assertEquals(project, restored.project)
                assertEquals("log", restored.term)
                assertTrue(restored.prerelease)
                assertNull(restored.review)
                assertNull(restored.selected)
                next.perform(NuGetIntent.Apply)
                assertTrue(session.writes.isEmpty())
                next.perform(NuGetIntent.Close)
                session.state.value = packageFixture().copy(entry = "/repo/Other.slnx")
                assertEquals("", next.perform(NuGetIntent.Open(project)).term)
            } finally {
                packages.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun packageWriteSurvivesDismissalAndIdleTimeout() =
        runTest {
            val session = TestNuGetSession(packageFixture()) { _, _, _ -> error("Unexpected search") }
            val finish = CompletableDeferred<Unit>()
            session.writing = finish
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val packages = nuGetFeature(backgroundScope, session, { false }, {})
            try {
                val model = assertNotNull(packages.activate())
                model.perform(NuGetIntent.Open("/repo/Web.csproj", "Serilog"))
                model.perform(NuGetIntent.Version("4.2.0"))
                model.perform(NuGetIntent.Review(false))
                model.perform(NuGetIntent.Apply)
                model.perform(NuGetIntent.Close)
                advanceTimeBy(3.minutes)
                assertSame(model, packages.current.value)
                assertEquals("NuGet (running)", packages.description("NuGet"))
                finish.complete(Unit)
                assertFalse(model.state.value.writing)
                assertEquals(1, session.writes.size)
                model.perform(NuGetIntent.Close)
                advanceTimeBy(2.minutes)
                runCurrent()
                assertNull(packages.current.value)
            } finally {
                packages.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun closingCancelsActiveSearch() =
        runTest {
            var cancelled = false
            val session =
                TestNuGetSession(packageFixture()) { _, _, _ ->
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                }
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val model = NuGetViewModel(session, { false }, {})
            try {
                model.perform(NuGetIntent.Open("/repo/Web.csproj"))
                model.perform(NuGetIntent.Query("widget"))
                model.perform(NuGetIntent.Search())
                assertTrue(model.state.value.searching)
                model.perform(NuGetIntent.Close)
                assertEquals(NuGetState(), model.state.value)
                assertTrue(cancelled)
            } finally {
                model.dispose()
                Dispatchers.resetMain()
            }
        }
}
