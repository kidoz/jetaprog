package su.kidoz.jetaprog.app.dotnet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.build.DotNetInspection
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.DotNetSettingsPanel
import su.kidoz.jetaprog.app.ui.panels.SolutionExplorer
import su.kidoz.jetaprog.app.ui.panels.SolutionView
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.dotnet.DotNetCoverageReport
import su.kidoz.jetaprog.build.dotnet.DotNetEndpoint
import su.kidoz.jetaprog.build.dotnet.DotNetFileCoverage
import su.kidoz.jetaprog.build.dotnet.DotNetToolInstallResult
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.NuGetAuditPackage
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DotNetWorkbenchUiTest {
    private fun sampleState(tab: DotNetWorkbenchTab): DotNetWorkbenchState =
        DotNetWorkbenchState(
            tab = tab,
            message = "Ready",
            projects = listOf("/repo/App/App.csproj"),
            entryPath = "/repo/App.slnx",
            outdated =
                listOf(
                    NuGetAuditPackage("Serilog", "3.0.0", "3.0.0", "3.1.1", false, false, emptyList()),
                ),
            efProjectPath = "/repo/App/App.csproj",
            coverageReport =
                DotNetCoverageReport(
                    listOf(DotNetFileCoverage("src/Calc.cs", mapOf(1 to 2, 4 to 0))),
                ),
            watchLines = listOf("watch : Hot reload of changes", "Starting program..."),
            watchRunning = true,
            endpoints =
                listOf(
                    DotNetEndpoint("GET", "/api/items", "/repo/App/ItemsController.cs", 12, "Minimal API"),
                ),
            httpStatus = 200,
            httpResponseBody = "{\"ok\":true}",
        )

    @Test
    fun workbenchTabsRenderAndInteractInDarkAndLight() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val selectedTab = mutableStateOf(DotNetWorkbenchTab.Packages)
            val opened = mutableListOf<Pair<String, Int>>()
            val intents = mutableListOf<DotNetWorkbenchIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    val bg = LocalIntelliJColors.current.toolWindowBackground
                    Box(Modifier.background(bg).padding(Spacing.sm.dp).fillMaxSize()) {
                        DotNetWorkbenchContent(
                            state = sampleState(selectedTab.value),
                            onIntent = { intent ->
                                intents += intent
                                if (intent is DotNetWorkbenchIntent.SelectTab) selectedTab.value = intent.tab
                            },
                            onOpenFile = { path, line -> opened += path to line },
                        )
                    }
                }
            }

            onNodeWithText("Scan outdated").assertIsDisplayed()
            onRoot().saveUiArtifacts("dotnet-workbench-packages-dark")

            selectedTab.value = DotNetWorkbenchTab.EfCore
            onNodeWithText("Add migration").assertIsDisplayed()

            selectedTab.value = DotNetWorkbenchTab.Coverage
            dark.value = false
            onNodeWithText("Run coverage").assertIsDisplayed()
            onNodeWithText("src/Calc.cs", substring = true).performClick()
            assertEquals(listOf("src/Calc.cs" to 3), opened)
            onRoot().saveUiArtifacts("dotnet-workbench-coverage-light")

            selectedTab.value = DotNetWorkbenchTab.Watch
            onNodeWithText("Start watch run").assertIsDisplayed()

            selectedTab.value = DotNetWorkbenchTab.Endpoints
            onNodeWithText("Scan endpoints").assertIsDisplayed()
            onNodeWithText("Open in HTTP").performClick()
            assertTrue(intents.any { it is DotNetWorkbenchIntent.OpenInHttp })

            selectedTab.value = DotNetWorkbenchTab.Http
            dark.value = true
            onNodeWithText("Send HTTP request").assertIsDisplayed()
            onRoot().saveUiArtifacts("dotnet-workbench-http-dark")
        }

    @Test
    fun dotPrologSettingsAreVisibleInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val settings = DotNetToolSettings()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DotNetSettingsPanel(
                            saved = settings,
                            settings = settings,
                            onIntent = {},
                            inspect = { DotNetInspection(DotNetToolchain(), emptyList(), null) },
                        )
                    }
                }
                waitForIdle()
                onNodeWithText("DotProlog language server").performScrollTo().assertIsDisplayed()
                onNodeWithText("Use strict ISO mode for loose Prolog files").performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun settingsPanelInstallButtonsUpdateToolPaths() =
        runComposeUiTest {
            val initial = DotNetToolSettings()
            val settings = mutableStateOf(initial)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DotNetSettingsPanel(
                        saved = initial,
                        settings = settings.value,
                        onIntent = { intent ->
                            if (intent is SettingsIntent.SetDotNetTools) settings.value = intent.settings
                        },
                        inspect = {
                            DotNetInspection(
                                DotNetToolchain(cli = "/usr/local/bin/dotnet"),
                                listOf("10.0.405"),
                                null,
                                false,
                                false,
                            )
                        },
                        installRoslyn = { _ ->
                            kotlin.Result.success(DotNetToolInstallResult("/tmp/managed/roslyn", "Roslyn installed ok"))
                        },
                        installDebugger = { _ ->
                            kotlin.Result.success(
                                DotNetToolInstallResult("/tmp/managed/netcoredbg", "Debugger ready ok"),
                            )
                        },
                    )
                }
            }
            waitForIdle()
            onNodeWithText("Install Roslyn").performClick()
            waitUntil(timeoutMillis = 5_000) { settings.value.roslyn == "/tmp/managed/roslyn" }
            waitForIdle()
            onNodeWithText("Roslyn installed ok").assertIsDisplayed()

            onNodeWithText("Download netcoredbg").performClick()
            waitUntil(timeoutMillis = 5_000) { settings.value.debugger == "/tmp/managed/netcoredbg" }
            waitForIdle()
            onNodeWithText("Debugger ready ok").assertIsDisplayed()
            assertEquals("/tmp/managed/roslyn", settings.value.roslyn)
        }

    @Test
    fun solutionExplorerShowsRoslynWarningBanner() =
        runComposeUiTest {
            var clicked = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    SolutionExplorer(
                        root = "/tmp",
                        workspace = DotNetWorkspace(),
                        view = remember { SolutionView() },
                        activePath = null,
                        dispatch = {},
                        open = {},
                        toolWarning = "Roslyn language server not found.",
                        onToolWarningAction = { clicked = true },
                    )
                }
            }
            onNodeWithText("Roslyn language server not found.").assertIsDisplayed()
            onNodeWithText("Configure .NET tools").performClick()
            assertTrue(clicked)
        }
}
