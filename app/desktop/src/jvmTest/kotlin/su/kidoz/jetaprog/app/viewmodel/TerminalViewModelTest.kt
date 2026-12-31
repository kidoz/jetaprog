package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.TerminalLocation
import su.kidoz.jetaprog.app.TerminalLocations
import su.kidoz.jetaprog.app.locations
import su.kidoz.jetaprog.app.remote.RemoteAgent
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.remote.agentTerminals
import su.kidoz.jetaprog.app.remote.command
import su.kidoz.jetaprog.app.terminal.TerminalBackend
import su.kidoz.jetaprog.app.terminal.TerminalBackendOutput
import su.kidoz.jetaprog.app.terminal.codexUpload
import su.kidoz.jetaprog.app.terminal.kittyCommand
import su.kidoz.jetaprog.settings.model.TerminalOptions
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.TerminalTabTitle
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalViewModelTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun movingATerminalKeepsTheActiveIdentityAndPersistsTheNewOrder() {
        val model = TerminalViewModel()
        try {
            model.restore(TerminalLocations(listOf(TerminalLocation("/a"), TerminalLocation("/b")), 1))
            val tabs = model.state.value.tabs
            model.dispatch(TerminalIntent.MoveTab(tabs.last().id, tabs.first().id))
            assertEquals(tabs.last(), model.state.value.activeTab)
            assertEquals(
                listOf("/b", "/a"),
                model.state.value
                    .locations()
                    .tabs
                    .map { it.directory },
            )
            assertEquals(0, model.state.value.activeTabIndex)
        } finally {
            model.dispose()
        }
    }

    @Test
    fun restoredSessionsStayDormantUntilExplicitRestartInTheRecordedDirectory() =
        runTest {
            val backend = FakeTerminalBackend()
            val launched = mutableListOf<String>()
            val model =
                TerminalViewModel(
                    backendFactory = {
                        launched += it
                        Result.success(backend)
                    },
                    ioDispatcher = UnconfinedTestDispatcher(),
                )
            val path = File(".").canonicalPath
            model.restore(TerminalLocations(listOf(TerminalLocation(path), TerminalLocation(path, "Tests")), 1))
            model.dispatch(TerminalIntent.SetVisibility(true))
            model.dispatch(TerminalIntent.EnsureTerminal)
            model.dispatch(TerminalIntent.SendInput("ignored"))
            assertTrue(launched.isEmpty())
            val id = checkNotNull(model.state.value.activeTab).id
            repeat(2) { model.dispatch(TerminalIntent.StartRestored(id)) }
            assertEquals(listOf(path), launched)
            assertTrue(backend.writes.isEmpty())
            assertEquals(
                "Tests",
                model.state.value.activeTab
                    ?.customName,
            )
            assertTrue(
                model.state.value.tabs
                    .first()
                    .restored,
            )
            assertTrue(
                model.state.value.tabs
                    .last()
                    .isRunning,
            )
            model.dispose()
        }

    @Test
    fun backendFinishedAfterTabCloseIsDisposedWithoutBeingCollected() =
        runTest {
            val backend = FakeTerminalBackend()
            val factoryStarted = CountDownLatch(1)
            val finishFactory = CountDownLatch(1)
            val viewModel =
                TerminalViewModel(
                    defaultWorkingDirectory = ".",
                    backendFactory = {
                        factoryStarted.countDown()
                        assertTrue(finishFactory.await(5, TimeUnit.SECONDS))
                        Result.success(backend)
                    },
                )

            viewModel.dispatch(TerminalIntent.CreateTerminal())
            assertTrue(factoryStarted.await(5, TimeUnit.SECONDS))
            viewModel.dispatch(TerminalIntent.CloseTerminal(1))
            finishFactory.countDown()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    while (backend.disposeCount == 0) delay(10)
                }
            }

            assertEquals(1, backend.disposeCount)
            assertEquals(0, backend.collectorCount)
            val state = viewModel.state.value
            assertTrue(state.tabs.isEmpty())
            viewModel.dispose()
            assertEquals(1, backend.disposeCount)
        }

    @Test
    fun shutdownDuringStartupReleasesTheBackendBeforeItCanCollectOutput() =
        runTest {
            val backend = FakeTerminalBackend()
            lateinit var model: TerminalViewModel
            model =
                TerminalViewModel(
                    backendFactory = {
                        model.dispose()
                        Result.success(backend)
                    },
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )
            model.dispatch(TerminalIntent.EnsureTerminal)
            runCurrent()
            assertEquals(1, backend.disposeCount)
            assertEquals(0, backend.collectorCount)
        }

    @Test
    fun repeatedOpenRequestsReuseTheShellAndNewTerminalStillAddsATab() =
        runTest {
            val first = FakeTerminalBackend()
            val second = FakeTerminalBackend()
            val model = viewModelWith(first, second)
            repeat(2) { model.dispatch(TerminalIntent.EnsureTerminal) }
            val opened = model.state.value
            assertEquals(".", opened.tabs.single().workingDirectory)
            assertEquals(1, first.collectorCount)
            assertEquals(0, second.collectorCount)

            model.dispatch(TerminalIntent.CreateTerminal(name = "Build", workingDirectory = "src"))
            val active = model.state.value.activeTab
            assertEquals("Build 2", active?.name)
            assertEquals("src", active?.workingDirectory)
            assertEquals(1, second.collectorCount)
            model.dispose()
            assertEquals(1, first.disposeCount)
            assertEquals(1, second.disposeCount)
        }

    @Test
    fun closingLastTerminalClearsTheOutputFilter() =
        runTest {
            val backend = FakeTerminalBackend()
            val viewModel = viewModelWith(backend)
            viewModel.dispatch(TerminalIntent.CreateTerminal())
            viewModel.dispatch(TerminalIntent.ToggleSearch)
            viewModel.dispatch(TerminalIntent.SetSearchQuery("missing"))
            viewModel.dispatch(
                TerminalIntent.CloseTerminal(
                    viewModel.state.value.tabs
                        .single()
                        .id,
                ),
            )
            assertEquals("", viewModel.state.value.searchQuery)
            assertFalse(viewModel.state.value.isSearchVisible)
            viewModel.dispose()
        }

    @Test
    fun closingBackgroundTabKeepsActiveTerminalIdentity() =
        runTest {
            val first = FakeTerminalBackend()
            val second = FakeTerminalBackend()
            val third = FakeTerminalBackend()
            val viewModel = viewModelWith(first, second, third)
            repeat(3) { viewModel.dispatch(TerminalIntent.CreateTerminal()) }
            val initialState = viewModel.state.value
            val activeId = initialState.activeTab?.id
            val tabIds = initialState.tabs.map { it.id }

            viewModel.dispatch(TerminalIntent.CloseTerminal(tabIds.first()))

            val state = viewModel.state.value
            assertEquals(tabIds.last(), state.activeTab?.id)
            assertEquals(activeId, state.activeTab?.id)
            assertEquals(1, state.activeTabIndex)
            assertEquals(tabIds.drop(1), state.tabs.map { it.id })
            assertEquals(1, first.disposeCount)
            assertEquals(0, second.disposeCount)
            assertEquals(0, third.disposeCount)
            viewModel.dispose()
        }

    @Test
    fun forcedKillStopsTabAndCollectsSingleExit() =
        runTest {
            val backend = FakeTerminalBackend()
            val viewModel = viewModelWith(backend)
            viewModel.dispatch(TerminalIntent.CreateTerminal())

            viewModel.dispatch(TerminalIntent.KillProcess)

            val killedState = viewModel.state.value
            assertEquals(false, killedState.activeTab?.isRunning)
            assertEquals(1, backend.killCount)
            assertEquals(1, backend.collectorCount)
            assertEquals(0, backend.disposeCount)

            backend.emit(TerminalBackendOutput.Exited(137))

            val state = viewModel.state.value
            assertEquals(false, state.activeTab?.isRunning)
            assertEquals(137, state.activeTab?.exitCode)
            assertEquals(1, backend.disposeCount)
            viewModel.dispose()
            assertEquals(1, backend.disposeCount)
        }

    @Test
    fun terminalGraphicsAndRepliesStayWithTheirOriginatingTab() =
        runTest {
            val first = FakeTerminalBackend()
            val second = FakeTerminalBackend()
            val model = viewModelWith(first, second)
            try {
                repeat(2) { model.dispatch(TerminalIntent.CreateTerminal()) }
                val icon =
                    checkNotNull(
                        TerminalViewModelTest::class.java.getResourceAsStream("/icon.png"),
                    ).use { it.readBytes() }
                val query = kittyCommand("a=q,i=31,t=d,f=24,s=1,v=1", "AAAA")
                first.emit(TerminalBackendOutput.Text(query + codexUpload(icon)))
                assertEquals(listOf(kittyCommand("i=31", "OK")), first.writes)
                assertTrue(second.writes.isEmpty())

                fun activeImages() = checkNotNull(model.state.value.activeTab).images
                assertTrue(activeImages().isEmpty())
                model.dispatch(TerminalIntent.SwitchTerminal(0))
                assertEquals(1, activeImages().size)
                model.dispatch(TerminalIntent.ClearOutput)
                assertTrue(activeImages().isEmpty())
                model.dispatch(TerminalIntent.CloseTerminal(1))
                assertTrue(activeImages().isEmpty())
            } finally {
                model.dispose()
            }
        }

    @Test
    fun busyTerminalLetsAnotherProjectWriteBeforeTheOutputDrains() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val producer = FakeTerminalBackend()
            val background = viewModelWith(producer)
            var revisionAtWrite = 0L
            val shell =
                FakeTerminalBackend {
                    revisionAtWrite = checkNotNull(background.state.value.activeTab).revision
                }
            val foreground = viewModelWith(shell)
            try {
                background.dispatch(TerminalIntent.CreateTerminal())
                foreground.dispatch(TerminalIntent.CreateTerminal())
                runCurrent()
                val initial = checkNotNull(background.state.value.activeTab).revision
                val lines = List(2_048) { "line $it" }
                lines.forEach { producer.emit(TerminalBackendOutput.Text("$it\r\n")) }
                producer.emit(TerminalBackendOutput.Exited(0))
                foreground.dispatch(TerminalIntent.SendInput("x"))
                runCurrent()

                assertEquals(listOf("x"), shell.writes)
                assertTrue(revisionAtWrite in (initial + 1) until (initial + lines.size))
                val completed = checkNotNull(background.state.value.activeTab)
                assertEquals(lines + "", completed.lines)
                assertEquals(0, completed.exitCode)
            } finally {
                background.dispose()
                foreground.dispose()
                runCurrent()
            }
        }

    @Test
    fun outputChunksRemainOrderedAcrossExit() =
        runTest {
            val backend = FakeTerminalBackend()
            val viewModel = viewModelWith(backend)
            viewModel.dispatch(TerminalIntent.CreateTerminal())

            backend.emit(TerminalBackendOutput.Text("hello"))
            backend.emit(TerminalBackendOutput.Text(" ✅"))
            backend.emit(TerminalBackendOutput.Exited(0))

            val state = viewModel.state.value
            assertEquals("hello ✅", state.activeTab?.lines?.single())
            assertEquals(0, state.activeTab?.exitCode)
            assertEquals(false, state.activeTab?.isRunning)
            assertEquals(1, backend.disposeCount)
            viewModel.dispose()
        }

    @Test
    fun optionsLimitScrollbackAndCanIgnoreShellMarkers() =
        runTest {
            val backend = FakeTerminalBackend()
            val options = TerminalOptions(scrollbackLines = 2, shellIntegration = false)
            val model =
                TerminalViewModel(
                    settings = { TerminalSettings(options = options) },
                    backendFactory = { Result.success(backend) },
                    ioDispatcher = UnconfinedTestDispatcher(),
                )
            model.dispatch(TerminalIntent.CreateTerminal())
            model.dispatch(TerminalIntent.ResizeTerminal(80, 5))
            backend.emit(TerminalBackendOutput.Text("\u001b]9;9;D:\\Work\u0007" + "line\r\n".repeat(12)))
            val tab = checkNotNull(model.state.value.activeTab)
            assertEquals(7, tab.lines.size)
            assertEquals(4, tab.cursorRow)
            assertEquals(null, tab.reportedDirectory)
            model.dispose()
        }

    @Test
    fun newTabsReadCurrentPreferencesWithoutChangingPreviousSessions() =
        runTest {
            val root = File("project").absolutePath
            var settings = TerminalSettings()
            val started = mutableListOf<String>()
            val model =
                TerminalViewModel(
                    defaultWorkingDirectory = root,
                    settings = { settings },
                    backendFactory = {
                        started += it
                        Result.success(FakeTerminalBackend())
                    },
                    ioDispatcher = UnconfinedTestDispatcher(),
                )
            model.dispatch(TerminalIntent.CreateTerminal())
            settings = settings.withProfile(TerminalProfile(directory = "src"))
            model.dispatch(TerminalIntent.CreateTerminal())
            model.dispatch(TerminalIntent.CreateTerminal(profile = TerminalProfile(directory = "tools")))
            assertEquals(listOf(root, File(root, "src").path, File(root, "tools").path), started)
            assertEquals(
                started,
                model.state.value.tabs
                    .map { it.workingDirectory },
            )
            model.dispose()
        }

    @Test
    fun startupInputStaysWithItsTabAndIsDiscardedOnKill() =
        runTest {
            val first = FakeTerminalBackend()
            val second = FakeTerminalBackend()
            val pending = ArrayDeque(listOf(first, second))
            val model =
                TerminalViewModel(
                    backendFactory = { Result.success(pending.removeFirst()) },
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )
            model.dispatch(TerminalIntent.CreateTerminal())
            model.dispatch(TerminalIntent.SendInput("echo first"))
            model.dispatch(TerminalIntent.SendInput("\r"))
            model.dispatch(TerminalIntent.CreateTerminal())
            model.dispatch(TerminalIntent.SendInput("never run"))
            model.dispatch(TerminalIntent.KillProcess)
            runCurrent()
            assertEquals(listOf("echo first", "\r"), first.writes)
            assertTrue(second.writes.isEmpty())
            assertEquals(1, second.disposeCount)
            assertEquals(0, second.collectorCount)
            model.dispose()
        }

    @Test
    fun delayedWritePreservesInputAndReplyOrderWithoutBlockingOtherTabs() =
        runTest {
            val release = CompletableDeferred<Unit>()
            val first = FakeTerminalBackend(beforeWrite = { if (it == "a") release.await() })
            val second = FakeTerminalBackend()
            val model = viewModelWith(first, second)
            model.dispatch(TerminalIntent.CreateTerminal())
            val letters = ('a'..'z').map { it.toString() }
            letters.forEach { model.dispatch(TerminalIntent.SendInput(it)) }
            first.emit(TerminalBackendOutput.Text("\u001b[6n"))
            model.dispatch(TerminalIntent.SendInput("\r"))
            model.dispatch(TerminalIntent.CreateTerminal())
            model.dispatch(TerminalIntent.SendInput("other"))
            assertEquals(listOf("other"), second.writes)
            assertTrue(first.writes.isEmpty())
            release.complete(Unit)
            assertEquals(letters + listOf("\u001b[1;1R", "\r"), first.writes)
            model.dispose()
        }

    @Test
    fun titleModesRespectTheApplicationProgramAndShellFallbacks() {
        val tab =
            TerminalTab(
                id = 1,
                name = "Terminal 1",
                workingDirectory = ".",
                shellName = "powershell.exe",
                reportedDirectory = "D:\\projects\\jetaprog\\",
                terminalTitle = "Fix login tests",
                runningProgram = "codex.exe",
            )

        fun label(mode: TerminalTabTitle) = tab.copy(options = TerminalOptions(tabTitle = mode)).displayName

        assertEquals("Codex · Fix login tests", label(TerminalTabTitle.AUTOMATIC))
        assertEquals("Fix login tests", label(TerminalTabTitle.APPLICATION_TITLE))
        assertEquals("Codex", label(TerminalTabTitle.RUNNING_PROGRAM))
        assertEquals("PowerShell 1 · jetaprog", label(TerminalTabTitle.SHELL_AND_DIRECTORY))
        assertEquals("codex · working", tab.copy(terminalTitle = "codex · working").displayName)
        assertEquals("Codex", tab.copy(terminalTitle = null).displayName)
        assertEquals("PowerShell 1 · jetaprog", tab.copy(terminalTitle = null, runningProgram = null).displayName)
    }

    @Test
    fun commandPromptDoesNotExposeCommandArgumentsAsAnApplicationTitle() =
        runTest {
            val backend = FakeTerminalBackend(shellName = "cmd.exe")
            val model = viewModelWith(backend)
            model.dispatch(TerminalIntent.CreateTerminal())
            val shellTitle = "C:\\WINDOWS\\system32\\cmd.exe - codex --example private"
            backend.emit(TerminalBackendOutput.Text("\u001b]0;$shellTitle\u0007"))
            assertEquals(
                "Command Prompt 1",
                model.state.value.activeTab
                    ?.displayName,
            )
            backend.emit(TerminalBackendOutput.Text("\u001b]0;Review changes\u0007"))
            assertEquals(
                "Review changes",
                model.state.value.activeTab
                    ?.displayName,
            )
            model.dispose()
        }

    @Test
    fun sshAgentIdentitySurvivesRenamingAndExpiresOnExit() =
        runTest {
            val backend = FakeTerminalBackend()
            val model = viewModelWith(backend)
            val target = SshEndpoint("studio", "/srv/cart")
            val command = RemoteAgent.CODEX.command(target, "codex")
            val profile = target.terminal(command)
            try {
                model.dispatch(TerminalIntent.CreateTerminal(profile = profile, sshAgent = command.agent?.label))
                val agent =
                    model.state.value
                        .agentTerminals()
                        .single()
                assertEquals("Codex", agent.agent)
                model.dispatch(TerminalIntent.RenameTerminal(agent.tab, "Build"))
                assertEquals(
                    agent,
                    model.state.value
                        .agentTerminals()
                        .single(),
                )
                backend.emit(TerminalBackendOutput.Exited(0))
                assertTrue(
                    model.state.value
                        .agentTerminals()
                        .isEmpty(),
                )
            } finally {
                model.dispose()
            }
        }

    @Test
    fun profileTracksTitlesUntilRenamedAndResetsAtThePrompt() =
        runTest {
            val backend = FakeTerminalBackend(shellName = "powershell.exe")
            val model = viewModelWith(backend)
            val profile = TerminalProfile("ps", "Windows PowerShell", "powershell.exe")
            model.dispatch(TerminalIntent.CreateTerminal(profile = profile))

            fun title() =
                model.state.value.activeTab
                    ?.displayName

            backend.emit(TerminalBackendOutput.Text("\u001b]9;9;D:\\work\u0007\u001b]2;Codex · Fix tests\u0007"))
            assertEquals("Codex · Fix tests", title())
            model.dispatch(TerminalIntent.RenameTerminal(1, "Review"))
            backend.emit(TerminalBackendOutput.Text("\u001b]0;Claude · Review\u0007"))
            assertEquals("Review", title())
            model.dispatch(TerminalIntent.RenameTerminal(1, ""))
            assertEquals("Claude · Review", title())
            backend.emit(TerminalBackendOutput.Text("\u001b]133;A\u0007"))
            assertEquals("Windows PowerShell 1 · work", title())
            backend.emit(TerminalBackendOutput.Text("\u001b]2;Again\u0007"))
            backend.emit(TerminalBackendOutput.Exited(0))
            assertEquals("Windows PowerShell 1 · work", title())
            model.dispose()
        }

    @Test
    fun explicitTabNamesSurviveShellStartupAndTitleUpdates() =
        runTest {
            val backend = FakeTerminalBackend(shellName = "cmd.exe")
            val model = viewModelWith(backend)
            model.dispatch(TerminalIntent.CreateTerminal(name = "Build"))
            backend.emit(TerminalBackendOutput.Text("\u001b]0;Windows\u0007"))
            val initial = model.state.value.activeTab
            assertEquals("Build 1", initial?.displayName)
            model.dispatch(TerminalIntent.RenameTerminal(1, "Tools"))
            val renamed = model.state.value.activeTab
            assertEquals("Tools", renamed?.displayName)
            model.dispose()
        }

    @Test
    fun writeFailureIsVisibleInTerminalErrors() =
        runTest {
            val backend = FakeTerminalBackend(writeFailure = IOException("broken pipe"))
            val viewModel = viewModelWith(backend)
            viewModel.dispatch(TerminalIntent.CreateTerminal())

            viewModel.dispatch(TerminalIntent.SendInput("input"))

            val state = viewModel.state.value
            assertEquals(
                listOf("Terminal write failed: broken pipe"),
                state.activeTab?.errorMessages,
            )
            viewModel.dispose()
        }

    @Test
    fun backendFailureIsVisibleInTerminalErrors() =
        runTest {
            val backend = FakeTerminalBackend()
            val viewModel = viewModelWith(backend)
            viewModel.dispatch(TerminalIntent.CreateTerminal())

            backend.emit(TerminalBackendOutput.Error("read failed"))

            val state = viewModel.state.value
            assertEquals(listOf("read failed"), state.activeTab?.errorMessages)
            viewModel.dispose()
        }

    private fun viewModelWith(vararg backends: FakeTerminalBackend): TerminalViewModel {
        var index = 0
        return TerminalViewModel(
            defaultWorkingDirectory = ".",
            backendFactory = { Result.success(backends[index++]) },
            ioDispatcher = UnconfinedTestDispatcher(),
        )
    }
}

internal class FakeTerminalBackend(
    private val writeFailure: IOException? = null,
    override val shellName: String? = null,
    private val beforeWrite: suspend (String) -> Unit = {},
) : TerminalBackend {
    private val events = Channel<TerminalBackendOutput>(Channel.UNLIMITED)

    override val output: Flow<TerminalBackendOutput> = events.receiveAsFlow().onStart { collectorCount += 1 }

    override var isAlive: Boolean = true
        private set

    var collectorCount: Int = 0
        private set
    var killCount: Int = 0
        private set
    var disposeCount: Int = 0
        private set

    val writes = mutableListOf<String>()

    override suspend fun write(bytes: ByteArray) {
        writeFailure?.let { throw it }
        val text = bytes.decodeToString()
        beforeWrite(text)
        writes += text
    }

    override fun resize(
        columns: Int,
        rows: Int,
    ) = Unit

    override fun kill() {
        killCount += 1
        isAlive = false
    }

    override fun dispose() {
        disposeCount += 1
        isAlive = false
        events.close()
    }

    fun emit(event: TerminalBackendOutput) {
        events.trySend(event).getOrThrow()
    }
}
