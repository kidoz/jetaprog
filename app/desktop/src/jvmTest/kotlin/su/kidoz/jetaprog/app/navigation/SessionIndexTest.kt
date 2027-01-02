package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbolIndex
import kotlin.io.path.createTempFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SessionIndexTest {
    @Test
    fun powerSamplingIsLazyAndThrottled() =
        runTest {
            val clock = kotlin.time.TestTimeSource()
            var probes = 0
            val power = IndexPower(clock) { ++probes == 1 }
            assertEquals(0, probes)
            assertTrue(power.onBattery())
            clock += 29.seconds
            assertTrue(power.onBattery())
            clock += 1.seconds
            assertFalse(power.onBattery())
            assertEquals(2, probes)
        }

    @Test
    fun batteryStopsWarmupButStillAllowsARequestedWalk() =
        runTest {
            var count = 0
            val index =
                SessionIndex(backgroundScope, scan = { publish ->
                    assertEquals(1, kotlinx.coroutines.currentCoroutineContext()[ScanBudget]?.workers())
                    repeat(17) { publish("$it.py") { count++ } }
                }, update = {}, clearIfIdle = { true }, onBattery = { true })
            index.warm { false }
            assertFalse(index.started)
            index.prepare(null)
            assertEquals(17, count)
        }

    @Test
    fun busyBudgetWaitsBeforeReadingAndCapsRequestedWork() =
        runTest {
            var speculative = true
            val budget = ScanBudget({ speculative }, { true }, { false })
            val read = async { budget.beforeRead(1024L * 1024) }
            advanceTimeBy(200)
            assertFalse(read.isCompleted)
            speculative = false
            runCurrent()
            assertFalse(read.isCompleted)
            assertEquals(1, budget.workers())
            advanceTimeBy(9)
            assertTrue(read.isCompleted)
        }

    @Test
    fun idleWarmupIndexesOpenTabsBeforeDiscoveryAndSkipsLateDiskResults() =
        runTest {
            val order = mutableListOf<String>()
            val index =
                SessionIndex(
                    backgroundScope,
                    scan = { publish ->
                        for (file in listOf("other", "active", "open")) publish(file) { order.add(file) }
                    },
                    update = { order.add(it) },
                    clearIfIdle = { true },
                )
            index.warm(listOf("active", "open")) { false }
            assertEquals(listOf("active", "open", "other"), order)
        }

    @Test
    fun openFilesAndBoundedDependenciesRunBeforeDiscoveryAndYieldToNavigation() =
        runTest {
            val indexReady = CompletableDeferred<Unit>()
            val order = mutableListOf<String>()
            val index =
                SessionIndex(
                    backgroundScope,
                    scan = { publish ->
                        val budget = checkNotNull(kotlinx.coroutines.currentCoroutineContext()[ScanBudget])
                        indexReady.await()
                        budget.beforeRead(0)
                        publish("rest") { order.add("rest") }
                    },
                    update = { order.add(it) },
                    clearIfIdle = { true },
                    clock = testScheduler.timeSource,
                    dependencies = { listOf("missing") + List(20) { "dep$it" } },
                    eligible = { it != "missing" },
                )
            val warm = async { index.warm(listOf("open")) { false } }
            runCurrent()
            assertEquals(listOf("open") + List(12) { "dep$it" }, order)
            index.prepare("interactive")
            indexReady.complete(Unit)
            advanceTimeBy(200)
            assertEquals("interactive", order.last())
            warm.await()
            assertEquals("rest", order.last())
        }

    @Test
    fun failedWalkCanBeRetried() =
        runTest {
            var attempts = 0
            val owner = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val index = SessionIndex(owner, { check(++attempts > 1) }, {}, { true })
                assertFailsWith<IllegalStateException> { index.prepare(null) }
                index.prepare(null)
                index.prepare(null)
                assertEquals(2, attempts)
            } finally {
                owner.cancel()
            }
        }

    @Test
    fun emptyIndexesLeaveNoScheduledWakeups() =
        runTest {
            val index = SessionIndex(backgroundScope, {}, {}, { true }, testScheduler.timeSource)
            val monitor = launch { monitorIndexPressure(index) { false } }
            // advanceUntilIdle stops when only background work remains. Bound a regressed polling loop.
            backgroundScope.launch {
                delay(1.minutes)
                monitor.cancel()
            }
            advanceUntilIdle()
            assertEquals(0L, testScheduler.currentTime)
            index.prepare("Open.java")
            runCurrent()
            assertTrue(index.releaseIfIdle(Duration.ZERO))
            advanceUntilIdle()
            assertEquals(0L, testScheduler.currentTime)
            monitor.cancelAndJoin()
        }

    @Test
    fun samplingStartsWithTheFirstIndexAndResetsAfterTheLastRelease() =
        runTest {
            val workspace = SessionIndex(backgroundScope, {}, {}, { true }, testScheduler.timeSource)
            val kotlin = SessionIndex(backgroundScope, {}, {}, { true }, testScheduler.timeSource)
            val samples = mutableListOf<Long>()
            backgroundScope.launch {
                monitorIndexPressure(workspace, kotlin) {
                    samples.add(testScheduler.currentTime)
                    false
                }
            }

            advanceTimeBy(6.seconds)
            workspace.prepare("Open.java")
            advanceTimeBy(5.seconds)
            kotlin.prepare(null)
            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(listOf(16_000L), samples)

            assertTrue(workspace.releaseIfIdle(Duration.ZERO))
            advanceTimeBy(12.seconds)
            assertTrue(kotlin.releaseIfIdle(Duration.ZERO))
            advanceTimeBy(45.seconds)
            workspace.prepare(null)
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(listOf(16_000L, 26_000L, 83_000L), samples)
        }

    @Test
    fun directKotlinWritesWakeTheMonitorAndReceiveAnIdleGracePeriod() =
        runTest {
            val file = createTempFile(suffix = ".kt").toFile()
            try {
                file.writeText("class Sample")
                val symbols = KotlinSymbolIndex()
                val index =
                    SessionIndex(
                        backgroundScope,
                        scan = { error("Unexpected scan") },
                        update = { error("Unexpected update") },
                        clearIfIdle = symbols::clearIfIdle,
                        clock = testScheduler.timeSource,
                        externalFiles = symbols.indexedFilesPresent,
                    )
                var pressure = false
                backgroundScope.launch { monitorIndexPressure(index) { pressure } }
                runCurrent()
                symbols.indexFile(file.absolutePath)
                // Start pressure after real file I/O, which can run alongside the virtual clock.
                pressure = true
                assertTrue(index.resident)
                assertFalse(index.started)
                // Two high samples start the grace period for files the server indexed directly.
                advanceTimeBy(79.seconds)
                runCurrent()
                assertTrue(symbols.hasIndexedFiles)
                advanceTimeBy(1.seconds)
                runCurrent()
                assertFalse(symbols.hasIndexedFiles)
                assertFalse(index.resident)
            } finally {
                file.delete()
            }
        }

    @Test
    fun customHeapThresholdAndIdlePeriodAreBothRequired() =
        runTest {
            val index = SessionIndex(backgroundScope, {}, {}, { true }, testScheduler.timeSource)
            index.prepare(null)
            monitorIndexPressure(index, idleMinutes = 0) { error("Disabled monitor sampled the heap") }
            backgroundScope.launch {
                monitorIndexPressure(index, idleMinutes = 2, heapPercent = 65) { percent ->
                    assertFalse(heapUnderPressure(649, 1000, percent))
                    heapUnderPressure(650, 1000, percent)
                }
            }
            advanceTimeBy(119.seconds)
            runCurrent()
            assertTrue(index.started)
            advanceTimeBy(1.seconds)
            runCurrent()
            assertFalse(index.started)
        }

    @Test
    fun onlySustainedPressureReleasesIdleIndexesAndRebuildsOnce() =
        runTest {
            var walks = 0
            var releases = 0
            var samples = 0
            var pressure = false
            val index =
                SessionIndex(backgroundScope, { walks++ }, {}, {
                    releases++
                    true
                }, testScheduler.timeSource)
            backgroundScope.launch {
                monitorIndexPressure(index) {
                    samples++
                    pressure
                }
            }
            assertFalse(heapUnderPressure(799, 1000))
            assertTrue(heapUnderPressure(800, 1000))
            assertFalse(heapUnderPressure(0, -1))
            advanceTimeBy(1.minutes)
            runCurrent()
            assertEquals(0, samples)
            index.prepare(null)
            advanceTimeBy(2.minutes)
            runCurrent()
            assertTrue(index.started)
            pressure = true
            advanceTimeBy(10.seconds)
            runCurrent()
            pressure = false
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(0, releases)
            pressure = true
            advanceTimeBy(20.seconds)
            runCurrent()
            assertEquals(1, releases)
            assertFalse(index.resident)
            assertFalse(index.started)
            val one = async { index.prepare(null) }
            val two = async { index.prepare(null) }
            one.await()
            two.await()
            assertEquals(2, walks)
            advanceTimeBy(50.seconds)
            runCurrent()
            assertEquals(1, releases)
            index.prepare(null)
            advanceTimeBy(50.seconds)
            runCurrent()
            assertTrue(index.started)
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(2, releases)
        }

    @Test
    fun fileCacheCanBeReleasedWithoutStartingAWorkspaceWalk() =
        runTest {
            val updates = mutableListOf<String>()
            val index = SessionIndex(backgroundScope, { error("Unexpected scan") }, { updates.add(it) }, { true })
            index.prepare("Open.java")
            assertFalse(index.started)
            assertTrue(index.releaseIfIdle(Duration.ZERO))
            assertFalse(index.releaseIfIdle(Duration.ZERO))
            index.changed("Open.java")
            assertEquals(1, updates.size)
            index.prepare("Open.java")
            assertEquals(2, updates.size)
        }

    @Test
    fun readersHoldTheTablesUntilResultsHaveBeenCopied() =
        runTest {
            val resume = CompletableDeferred<Unit>()
            val workspace = InMemorySymbolIndex(prepareRead = { resume.await() })
            val kotlin = KotlinSymbolIndex(prepareRead = { resume.await() })
            val symbol = IndexedSymbol("Demo", "Demo", NavigationSymbolKind.CLASS, "Demo.java", 0)
            workspace.indexFile("Demo.java", listOf(symbol))
            val symbols = async { workspace.findByName("Demo") }
            val classes = async { kotlin.findByName("Demo") }
            runCurrent()
            assertFalse(workspace.clearIfIdle())
            assertFalse(kotlin.clearIfIdle())
            classes.cancelAndJoin()
            assertTrue(kotlin.clearIfIdle())
            resume.complete(Unit)
            assertEquals(listOf(symbol), symbols.await())
            assertTrue(workspace.clearIfIdle())
            assertEquals(0, workspace.fileCount)
            assertEquals(0, workspace.symbolCount)
            assertTrue(workspace.findByName("Demo").isEmpty())
        }

    @Test
    fun idleCheckSkipsFileUpdatesAndRetriesWhenTheBackingIndexIsBusy() =
        runTest {
            val updated = CompletableDeferred<Unit>()
            var ready = false
            val index = SessionIndex(backgroundScope, {}, { updated.await() }, { ready })
            index.prepare(null)
            val update = async { index.changed("New.kt") }
            runCurrent()
            ready = true
            assertFalse(index.releaseIfIdle(Duration.ZERO))
            updated.complete(Unit)
            update.await()
            ready = false
            assertFalse(index.releaseIfIdle(Duration.ZERO))
            assertTrue(index.started)
            ready = true
            assertTrue(index.releaseIfIdle(Duration.ZERO))
        }

    @Test
    fun changesOnlyTouchRequestedFilesUntilTheFirstWorkspaceQuery() =
        runTest {
            var walks = 0
            val updates = mutableListOf<String>()
            val index = SessionIndex(backgroundScope, { walks++ }, { updates.add(it) }, { true })
            index.changed("Unseen.java")
            index.prepare("Open.java")
            index.prepare("Open.java")
            index.changed("Open.java")
            assertEquals(listOf("Open.java", "Open.java"), updates)
            assertFalse(index.started)
            index.prepare(null)
            index.changed("Unseen.java")
            index.prepare(null)
            assertEquals(1, walks)
            assertEquals("Unseen.java", updates.last())
        }

    @Test
    fun cancellingASearchDoesNotCancelTheSharedWalkOrLoseAConcurrentEdit() =
        runTest {
            val scanning = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var walks = 0
            val updates = mutableListOf<String>()
            val index =
                SessionIndex(
                    backgroundScope,
                    scan = {
                        walks++
                        scanning.complete(Unit)
                        finish.await()
                    },
                    update = { updates.add(it) },
                    clearIfIdle = { true },
                )
            val first = async { index.prepare(null) }
            scanning.await()
            first.cancelAndJoin()
            assertFalse(index.releaseIfIdle(Duration.ZERO))
            val second = async { index.prepare(null) }
            val change = async { index.changed("Updated.kt") }
            assertTrue(updates.isEmpty())
            finish.complete(Unit)
            second.await()
            change.await()
            assertEquals(1, walks)
            assertEquals(listOf("Updated.kt"), updates)
        }

    @Test
    fun fileLookupCompletesWhileScanIsBlocked() =
        runTest {
            val scanning = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val updates = mutableListOf<String>()
            val index =
                SessionIndex(backgroundScope, {
                    scanning.complete(Unit)
                    finish.await()
                }, { updates.add(it) }, { true })
            val project = async { index.prepare(null) }
            scanning.await()
            val file = async { index.prepare("Open.py") }
            runCurrent()
            val ready = file.isCompleted
            finish.complete(Unit)
            project.await()
            file.await()
            assertTrue(ready)
            assertEquals(listOf("Open.py"), updates)
        }

    @Test
    fun lateResultsCannotRestoreDeletedFilesOrOverwriteLiveText() =
        runTest {
            val scanned = CompletableDeferred<Unit>()
            val publishNow = CompletableDeferred<Unit>()
            val data = mutableMapOf<String, String>()
            val index =
                SessionIndex(
                    backgroundScope,
                    scan = { publish ->
                        scanned.complete(Unit)
                        publishNow.await()
                        for (file in listOf("a.py", "b.py", "old/c.py", "d.py")) {
                            publish(file) { data[file] = "stale" }
                        }
                    },
                    update = { data.remove(it) },
                    clearIfIdle = { true },
                    dirtyFiles = { mapOf("a.py" to "live") },
                    indexLive = { path, text -> data[path] = text },
                )
            val search = async { index.prepare(null) }
            scanned.await()
            index.prepare("a.py")
            index.changed("b.py")
            index.subtree("old") { data.remove("old/c.py") }
            publishNow.complete(Unit)
            search.await()
            assertEquals(mapOf("a.py" to "live", "d.py" to "stale"), data)
        }

    @Test
    fun projectQueryPromotesAPausedWarmupWithoutAnotherWalk() =
        runTest {
            var count = 0
            var busy = true
            val index =
                SessionIndex(backgroundScope, scan = { publish ->
                    repeat(32) { i -> publish("$i.py") { count++ } }
                }, update = {}, clearIfIdle = { true })
            index.warm { busy }
            assertFalse(index.started)
            busy = false
            val warm = async { index.warm { busy } }
            runCurrent()
            busy = true
            advanceTimeBy(200)
            assertFalse(warm.isCompleted)
            val query = async { index.prepare(null) }
            query.await()
            warm.await()
            assertEquals(32, count)
        }
}
