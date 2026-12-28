package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.dotnet.prolog.DotPrologAction
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotPrologActionsTest {
    private val first = DotNetTarget("/work/A.dplproj", "net10.0", true, false, "A", null)
    private val second = first.copy(path = "/work/B.dplproj")
    private val workspace = MutableStateFlow(DotNetWorkspace(entry = "/work/App.slnx", targets = listOf(first, second)))
    private val source = File("folder with spaces/main.pl").absolutePath
    private var active: String? = source
    private var tools = DotNetToolchain(cli = "/bin/dotnet", dotPrologMode = "strict-iso")
    private var saved = true
    private var tab: TerminalIntent.CreateTerminal? = null
    private var launch: RunConfiguration? = null
    private val actions =
        DotPrologActions(
            root = "/work",
            activePath = { active },
            workspace = workspace,
            tools = { tools },
            save = { saved },
            terminal = { tab = it },
            debug = { launch = it },
            restart = {},
        )

    @Test
    fun projectAnalysisUsesOnlySelectedMembersAndFallsBackToLooseMode() {
        val model = workspace.value.copy(entries = listOf("/outside.dplproj"))
        assertNull(model.dotPrologProject())
        assertEquals(first.path, model.copy(startup = first).dotPrologProject())
        assertEquals(second.path, model.copy(targets = listOf(second, second)).dotPrologProject())
        assertTrue(tools.prologServers(first.path).isEmpty())
        val servers = tools.copy(dotPrologServer = "/bin/dotprolog-lsp").prologServers(first.path)
        assertEquals(listOf("--project", first.path, "--configuration", "Debug"), servers.first().command.drop(1))
        assertEquals("dotprolog-contract", servers.first().languageIdOverrides["dplmap"])
        assertEquals(listOf("--mode", "strict-iso"), servers.last().command.drop(1))
    }

    @Test
    fun fileCommandsRequireAnActivePrologSourceAndAcceptPro() =
        runTest {
            active = null
            actions.execute(DotPrologAction.RUN_FILE)
            assertNull(tab)
            active = File("rules.PRO").absolutePath
            actions.execute(DotPrologAction.RUN_FILE)
            assertEquals(
                active,
                tab
                    ?.profile
                    ?.arguments
                    ?.lines()
                    ?.last(),
            )
        }

    @Test
    fun looseLaunchHonorsSaveAndKeepsPathsInOneArgument() =
        runTest {
            saved = false
            actions.execute(DotPrologAction.RUN_FILE)
            assertNull(tab)
            saved = true
            actions.execute(DotPrologAction.RUN_FILE)
            assertEquals(listOf("prolog", "run", "--mode", "strict-iso", source), tab?.profile?.arguments?.lines())
            tools = tools.copy(dotPrologServer = "/tools/prolog server.dll")
            actions.execute(DotPrologAction.CONSULT)
            val args = listOf("/tools/prolog server.dll", "--repl", "--file", source, "--mode", "strict-iso")
            assertEquals(args, tab?.profile?.arguments?.lines())
            assertEquals(tools.cli, tab?.profile?.executable)
        }

    @Test
    fun projectDebugDoesNotGuessAndFileDebugBypassesTheProject() =
        runTest {
            tools = tools.copy(dotPrologServer = "/bin/dotprolog-lsp")
            actions.execute(DotPrologAction.DEBUG_PROJECT)
            assertNull(launch)
            workspace.value = workspace.value.copy(startup = first)
            actions.execute(DotPrologAction.DEBUG_PROJECT)
            val settings = launch?.settings as ConfigurationSettings.DotNetDebug
            assertTrue(settings.dotPrologSource)
            assertEquals(first.path, settings.projectPath)
            assertNull(settings.programPath)
            actions.execute(DotPrologAction.DEBUG_FILE)
            val loose = launch?.settings as ConfigurationSettings.DotNetDebug
            assertEquals(source, loose.programPath)
            assertNull(loose.projectPath)
        }

    @Test
    fun offlineSnippetsRespectDeclarationFormatAndExistingDirective() =
        runTest {
            val context = CompletionContext(CompletionTriggerKind.Invoked)
            val mapping = SnapshotTextDocument.of("/src/models.dplmap", LanguageId.DOTPROLOG, ":- clr_")
            val items = DotPrologSnippets.provideCompletionItems(mapping, TextPosition(0, 7), context)
            val record = requireNotNull(items).items.single()
            assertTrue(record.insertText.startsWith("clr_record("))
            assertTrue(record.insertTextIsSnippet)
            val comment = SnapshotTextDocument.of("/src/main.pl", LanguageId.DOTPROLOG, "% main")
            assertNull(DotPrologSnippets.provideCompletionItems(comment, TextPosition(0, 6), context))
        }
}
