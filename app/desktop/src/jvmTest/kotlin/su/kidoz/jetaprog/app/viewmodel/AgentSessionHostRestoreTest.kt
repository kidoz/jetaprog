package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.agent.AgentCheckoutState
import su.kidoz.jetaprog.app.agent.AgentConversationView
import su.kidoz.jetaprog.app.agent.AgentDraft
import su.kidoz.jetaprog.app.agent.AgentHistoryMessage
import su.kidoz.jetaprog.app.agent.AgentHistoryRole
import su.kidoz.jetaprog.app.agent.AgentHistoryStore
import su.kidoz.jetaprog.app.agent.AgentNavigationState
import su.kidoz.jetaprog.app.agent.AgentNavigationStore
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentTaskNavigation
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.AgentWorktreeLauncher
import su.kidoz.jetaprog.app.ui.agent.ActivityTarget
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.SessionRestoration
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.agentAttentionSnapshot
import su.kidoz.jetaprog.app.ui.agent.openActivity
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentSessionHostRestoreTest {
    private val dispatcher = StandardTestDispatcher()
    private val directory = Files.createTempDirectory("jetaprog-host-restore").toFile()
    private val mainPath = File(directory, "main").apply { mkdirs() }.path
    private val tree = AgentWorktree(File(directory, "linked").apply { mkdirs() }.path, "task")
    private val fileSystem = JvmFileSystem()
    private val hosts = mutableListOf<AgentSessionHost>()
    private var launches = 0
    private var creations = 0

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun cleanup() {
        hosts.forEach { it.dispose() }
        dispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
        directory.deleteRecursively()
    }

    @Test
    fun issueDraftAndAlertBelongToTheirCheckoutEvenAfterClosingAndReopening() =
        runTest {
            val host = host(load = { Result.success(null) })
            host.restore()
            host.attach(tree, activate = false, initialDraft = "Review #42")
            val linked = assertNotNull(host.worktree.value)
            linked.awaitInitialization()
            advanceUntilIdle()
            val session = AgentAttentionSession(tree.path, "Task", linked.state)
            val alert = AgentDesktopEvent(session, agentAttentionSnapshot(linked.state.value))
            assertSame(host.main, host.active.value)
            assertEquals("", host.main.state.value.composerInput)
            assertEquals("Review #42", linked.state.value.composerInput)
            assertTrue(alert.open(host))
            assertSame(linked, host.active.value)
            host.closeWorktree(tree.path)
            host.attach(tree, activate = false, initialDraft = "Replacement")
            assertNotNull(host.worktree.value).awaitInitialization()
            advanceUntilIdle()
            assertFalse(alert.open(host))
            assertSame(host.main, host.active.value)
            assertEquals(
                "Review #42",
                host.worktree.value!!
                    .state.value.composerInput,
            )
            assertEquals(0, launches)
        }

    @Test
    fun notesSurvivePreviewAndRestartWithoutSendingOrChangingAnotherCheckout() =
        runTest {
            val first = host(load = { Result.success(null) })
            first.restore()
            val main = first.main
            main.dispatch(AgentIntent.AddReviewComment("A.kt", "", "Check EOF"))
            advanceUntilIdle()
            val note =
                main.state.value.reviewComments
                    .single()
            main.dispatch(AgentIntent.ComposeReviewFeedback)
            advanceUntilIdle()
            assertTrue("Check EOF" in main.state.value.composerInput)
            main.dispatch(AgentIntent.ResolveNote(note.id, true))
            advanceUntilIdle()
            first.attach(tree.copy(taskName = "Tests"), activate = false)
            advanceUntilIdle()
            assertSame(main, first.active.value)
            assertTrue(
                first.worktree.value!!
                    .state.value.reviewComments
                    .isEmpty(),
            )
            first.shutdown()
            val second = host(load = { Result.success(null) })
            second.restore()
            advanceUntilIdle()
            val restored = second.main.state.value
            assertEquals(note.copy(resolved = true), restored.reviewComments.single())
            assertTrue("Check EOF" in restored.composerInput)
            second.main.dispatch(AgentIntent.ResolveNote(note.id, false))
            advanceUntilIdle()
            assertEquals(
                note,
                second.main.state.value.reviewComments
                    .single(),
            )
            assertEquals(0, launches)
        }

    @Test
    fun restorationSkipsKeptWorktreesUntilTheAgentWindowNeedsThem() =
        runTest {
            val kept = AgentWorktree(File(directory, "kept").path, "jetaprog/kept")
            var listings = 0
            val inspected = mutableListOf<AgentWorktree>()
            val host =
                AgentSessionHost(
                    main = model(mainPath),
                    loadCheckouts = { Result.success(AgentCheckoutState(tree, true)) },
                    openWorktree = { model(it.path) },
                    listWorktrees = {
                        listings++
                        listOf(tree, kept)
                    },
                    leftoversOf = {
                        inspected += it
                        null
                    },
                ).also { hosts += it }
            host.restore()
            assertEquals(0, listings)
            assertSame(host.worktree.value, host.active.value)

            val git = MutableStateFlow(GitState())
            val visible = backgroundScope.launch { host.observeKept(git) }
            runCurrent()
            assertEquals(0, listings, "repository detection is pending")
            git.value = GitState(isRepository = false, repositoryChecked = true)
            runCurrent()
            assertEquals(0, listings)
            git.value = git.value.copy(isRepository = true)
            runCurrent()
            assertEquals(listOf(kept), inspected)
            assertEquals(listOf(kept), host.keptWorktrees.value.map { it.tree })
            git.value = git.value.copy(branch = "another")
            runCurrent()
            assertEquals(1, listings)
            git.value = git.value.copy(isRepository = false)
            runCurrent()
            assertTrue(host.keptWorktrees.value.isEmpty())
            visible.cancel()
            git.value = git.value.copy(isRepository = true)
            runCurrent()
            assertEquals(1, listings)
            backgroundScope.launch { host.observeKept(git) }
            runCurrent()
            assertEquals(2, listings)
        }

    @Test
    fun aSlowListingCannotPutAnOpenedTabBackIntoTheKeptList() =
        runTest {
            val inspecting = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val host =
                AgentSessionHost(
                    main = model(mainPath),
                    openWorktree = { model(it.path) },
                    listWorktrees = { listOf(tree) },
                    leftoversOf = {
                        inspecting.complete(Unit)
                        release.await()
                        null
                    },
                ).also { hosts += it }
            host.restore()
            val listing = launch { host.refreshKept() }
            inspecting.await()
            host.attach(tree)
            runCurrent()
            release.complete(Unit)
            listing.join()
            assertTrue(host.keptWorktrees.value.isEmpty())
        }

    @Test
    fun emptyProjectDoesNotProbeForWorktreesAtStartup() =
        runTest {
            val host =
                AgentSessionHost(
                    main = model(mainPath),
                    openWorktree = { error("No saved tabs") },
                    listWorktrees = { error("Opening the project must not list worktrees") },
                ).also { hosts += it }
            host.restore()
            assertFalse(host.restoring.value)
        }

    @Test
    fun restoredPairKeepsDraftsSeparateReusesWorktreeAndDoesNotLaunchAgents() =
        runTest {
            AgentNavigationStore(
                fileSystem,
                mainPath,
            ).save(AgentNavigationState(newChatDraft = AgentDraft("Main draft")))
            AgentNavigationStore(
                fileSystem,
                tree.path,
            ).save(AgentNavigationState(newChatDraft = AgentDraft("Linked draft")))
            val saved = mutableListOf<AgentCheckoutState>()
            val host = host(load = { Result.success(AgentCheckoutState(tree, true)) }, save = { saved += it })
            host.restore()
            assertFalse(host.restoring.value)
            val linked = host.worktree.value!!
            assertSame(linked, host.active.value)
            assertEquals("Main draft", host.main.state.value.composerInput)
            assertEquals("Linked draft", linked.state.value.composerInput)
            host.showMain()
            host.showWorktree(tree.path)
            assertSame(linked, host.active.value)
            assertEquals(0, creations)
            assertEquals(0, launches)
            host.showMain()
            host.shutdown()
            assertEquals(
                AgentCheckoutState(
                    worktree = tree,
                    worktreeActive = false,
                    worktrees = listOf(tree),
                    activeWorktreePath = null,
                ),
                saved.last(),
            )

            val reopened = host(load = { Result.success(saved.last()) })
            reopened.restore()
            assertSame(reopened.main, reopened.active.value)
            assertNotNull(reopened.worktree.value)
            assertEquals(
                "Linked draft",
                reopened.worktree.value!!
                    .state.value.composerInput,
            )
        }

    @Test
    fun unavailableWorktreeLeavesMainOpenAndPreservesSavedConfigurationForRetry() =
        runTest {
            val saved = mutableListOf<AgentCheckoutState>()
            val host =
                host(
                    load = {
                        Result.failure(
                            IllegalStateException("Saved worktree is missing. Main checkout is open."),
                        )
                    },
                    save = { saved += it },
                )
            host.restore()
            assertSame(host.main, host.active.value)
            assertNull(host.worktree.value)
            assertTrue(
                host.main.state.value.worktreeNotice!!
                    .contains("missing"),
            )
            assertFalse(host.restoring.value)
            host.shutdown()
            assertTrue(saved.isEmpty())
            assertEquals(0, launches)
        }

    @Test
    fun userAttachmentWinsOverASlowRestore() =
        runTest {
            val release = CompletableDeferred<Unit>()
            val host =
                host(load = {
                    release.await()
                    Result.success(AgentCheckoutState(tree, true))
                })
            val restore = launch { host.restore() }
            runCurrent()
            assertTrue(host.restoring.value)
            val other = AgentWorktree(File(directory, "new-linked").apply { mkdirs() }.path, "new")
            host.attach(other)
            host.showMain()
            release.complete(Unit)
            restore.join()
            assertSame(host.main, host.active.value)
            assertEquals(
                other.path,
                host.worktree.value!!
                    .state.value.workspacePath,
            )
            assertFalse(host.restoring.value)
        }

    @Test
    fun shutdownCancelsValidationAndFlushesTheLastSelectedCheckout() =
        runTest {
            val release = CompletableDeferred<Unit>()
            val saved = mutableListOf<AgentCheckoutState>()
            val host =
                host(load = {
                    release.await()
                    Result.success(AgentCheckoutState(tree, true))
                }, save = { saved += it })
            val restore = launch { host.restore() }
            runCurrent()
            host.attach(tree)
            host.showMain()
            host.showWorktree()
            runCurrent()
            host.shutdown()
            release.complete(Unit)
            advanceUntilIdle()
            assertTrue(restore.isCancelled)
            assertEquals(
                AgentCheckoutState(
                    worktree = tree,
                    worktreeActive = true,
                    worktrees = listOf(tree),
                    activeWorktreePath = tree.path,
                ),
                saved.last(),
            )
            assertEquals(0, launches)
        }

    @Test
    fun eachCheckoutRestoresItsSelectedTranscriptDraftAndReadingPositionWithoutLaunchingAgents() =
        runTest {
            val recordId = "same-id-in-each-checkout"
            for ((path, label) in listOf(mainPath to "Main", tree.path to "Linked")) {
                AgentHistoryStore(fileSystem, path).save(
                    AgentSessionRecord(
                        id = recordId,
                        projectPath = path,
                        messages = listOf(AgentHistoryMessage(AgentHistoryRole.USER, "$label question")),
                    ),
                )
                AgentNavigationStore(fileSystem, path).save(
                    AgentNavigationState(
                        tasks =
                            mapOf(
                                recordId to
                                    AgentTaskNavigation(
                                        draft = AgentDraft("$label draft"),
                                        view = AgentConversationView(label, 1, 15, false),
                                    ),
                            ),
                        selectedRecordId = recordId,
                    ),
                )
            }
            val host = host(load = { Result.success(AgentCheckoutState(tree, true)) })
            host.restore()
            assertSame(host.worktree.value, host.active.value)
            for ((vm, label) in listOf(host.main to "Main", host.worktree.value!! to "Linked")) {
                assertEquals(recordId, vm.state.value.activeRecordId)
                assertEquals(SessionRestoration.Pending, vm.state.value.restoration)
                assertEquals(
                    "$label question",
                    (
                        vm.state.value.turns
                            .single() as Turn.User
                    ).text,
                )
                assertEquals("$label draft", vm.state.value.composerInput)
                assertEquals(
                    label,
                    vm.state.value.taskNavigation.tasks
                        .getValue(recordId)
                        .view.turnId,
                )
            }
            host.showMain()
            host.showWorktree()
            host.shutdown()
            val reopened = host(load = { Result.success(AgentCheckoutState(tree, true)) })
            reopened.restore()
            assertEquals("Main draft", reopened.main.state.value.composerInput)
            assertEquals("Linked draft", reopened.active.value.state.value.composerInput)
            assertEquals(0, launches)
        }

    @Test
    fun hostsMultipleConcurrentWorktreesAndClosesIndividually() =
        runTest {
            val secondTree = AgentWorktree(File(directory, "linked-two").apply { mkdirs() }.path, "task-two")
            val closedPaths = mutableListOf<String>()
            val saved = mutableListOf<AgentCheckoutState>()
            val main = model(mainPath)
            val host =
                AgentSessionHost(
                    main = main,
                    saveCheckouts = { saved += it },
                    onWorktreeClosed = { closedPaths += it },
                    openWorktree = { model(it.path) },
                ).also { hosts += it }

            host.attach(tree)
            host.attach(secondTree)
            assertEquals(2, host.worktrees.value.size)
            assertEquals(secondTree.path, host.active.value.state.value.workspacePath)

            host.showWorktree(tree.path)
            assertEquals(tree.path, host.active.value.state.value.workspacePath)

            host.closeWorktree(tree.path)
            assertEquals(listOf(tree.path), closedPaths)
            assertEquals(listOf(secondTree), host.worktrees.value.map { it.tree })
            assertSame(host.main, host.active.value)

            host.shutdown()
            assertEquals(listOf(tree.path, secondTree.path), closedPaths)
            assertEquals(listOf(secondTree), saved.last().allWorktrees())
        }

    @Test
    fun cyclingVisitsMainThenEachWorktreeAndWrapsAround() =
        runTest {
            val secondTree = AgentWorktree(File(directory, "linked-two").apply { mkdirs() }.path, "task-two")
            val saved = mutableListOf<AgentCheckoutState>()
            val host =
                AgentSessionHost(
                    main = model(mainPath),
                    saveCheckouts = { saved += it },
                    openWorktree = { model(it.path) },
                ).also { hosts += it }

            host.cycleActive(forward = true)
            assertSame(host.main, host.active.value, "Main alone has nothing to switch to")
            assertTrue(saved.isEmpty())

            host.attach(tree)
            host.attach(secondTree)
            val (first, second) = host.worktrees.value.map { it.session }

            host.cycleActive(forward = true)
            assertSame(host.main, host.active.value)
            host.cycleActive(forward = true)
            assertSame(first, host.active.value)
            host.cycleActive(forward = true)
            assertSame(second, host.active.value)
            host.cycleActive(forward = true)
            assertSame(host.main, host.active.value, "the order wraps around")

            host.cycleActive(forward = false)
            assertSame(second, host.active.value)
            host.cycleActive(forward = false)
            assertSame(first, host.active.value)
            host.cycleActive(forward = false)
            assertSame(host.main, host.active.value)
            host.cycleActive(forward = false)
            assertSame(second, host.active.value, "going back from Main lands on the last worktree")
            runCurrent()
            assertEquals(secondTree.path, saved.last().activeWorktreePath)

            host.closeWorktree(secondTree.path)
            host.cycleActive(forward = true)
            assertSame(first, host.active.value)
            assertEquals(0, launches)
        }

    @Test
    fun taskLinksAreScopedToTheLiveCheckoutAndNeverLaunchAnAgent() =
        runTest {
            val host = host(load = { Result.success(null) })
            host.restore()
            host.attach(tree, activate = false, initialDraft = "Review taxes")
            val linked = assertNotNull(host.worktree.value)
            linked.awaitInitialization()
            advanceUntilIdle()
            val pulls = mutableListOf<String>()

            fun open(target: ActivityTarget) = host.openActivity(tree.path, target) { pulls += it }

            assertTrue(open(ActivityTarget.GITHUB))
            assertSame(host.main, host.active.value)
            assertEquals(listOf(tree.path), pulls)
            assertTrue(open(ActivityTarget.REVIEW))
            runCurrent()
            assertTrue(linked.state.value.reviewVisible)
            host.showMain()
            assertTrue(open(ActivityTarget.CHECKS))
            runCurrent()
            assertSame(linked, host.active.value)
            assertTrue(linked.state.value.revealChecks)
            assertFalse(linked.state.value.reviewVisible)
            assertFalse(host.main.state.value.revealChecks)
            assertEquals("Review taxes", linked.state.value.composerInput)
            host.closeWorktree(tree.path)
            ActivityTarget.entries.forEach { assertFalse(open(it)) }
            assertSame(host.main, host.active.value)
            assertEquals(listOf(tree.path), pulls)
            assertEquals(0, launches)
        }

    @Test
    fun revealShowsTheSessionOfAPathAndCanOpenItsReview() =
        runTest {
            val main = model(mainPath)
            val linked = model(tree.path)
            val host = AgentSessionHost(main = main, openWorktree = { linked }).also { hosts += it }
            host.attach(tree)
            linked.awaitInitialization()
            host.showMain()

            host.reveal(tree.path, openReview = true)
            assertSame(linked, host.active.value)
            runCurrent()
            assertTrue(linked.state.value.reviewVisible)

            host.reveal(mainPath)
            assertSame(main, host.active.value)
            assertFalse(main.state.value.reviewVisible)

            host.reveal("/a/path/no/session/edits", openReview = true)
            assertSame(main, host.active.value, "an unknown path changes nothing")
        }

    private fun host(
        load: suspend () -> Result<AgentCheckoutState?>,
        save: suspend (AgentCheckoutState) -> Unit = {},
    ): AgentSessionHost {
        lateinit var host: AgentSessionHost
        val main = model(mainPath, onTree = { host.attach(it) })
        host = AgentSessionHost(main, loadCheckouts = load, saveCheckouts = save, openWorktree = { model(it.path) })
        hosts += host
        return host
    }

    private fun model(
        path: String,
        onTree: (AgentWorktree) -> Unit = {},
    ): AgentSessionViewModel =
        AgentSessionViewModel(
            path,
            fileSystem,
            transportFactory = {
                launches++
                error("Restoring tabs must not launch an agent")
            },
            discoverAgents = { emptyList() },
            discoverCatalog = { emptyList() },
            worktreeLauncher =
                AgentWorktreeLauncher {
                    creations++
                    Result.success(tree)
                },
            onWorktreeReady = onTree,
        )
}
