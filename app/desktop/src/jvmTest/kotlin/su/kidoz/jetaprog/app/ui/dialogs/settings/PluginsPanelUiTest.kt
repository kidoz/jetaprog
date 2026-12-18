package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.plugin.BundledPluginCatalog
import su.kidoz.jetaprog.app.plugin.METADATA_ID
import su.kidoz.jetaprog.app.plugin.PYTHON_ID
import su.kidoz.jetaprog.app.plugin.PluginReport
import su.kidoz.jetaprog.app.plugin.PluginStatus
import su.kidoz.jetaprog.app.plugin.ServerUsage
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.PluginsPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.settings.model.PluginsSettings
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PluginsPanelUiTest {
    @Test
    fun projectActivityUpdatesInDarkTheme() = checkPanel(true)

    @Test
    fun projectActivityUpdatesInLightTheme() = checkPanel(false)

    private fun checkPanel(dark: Boolean) =
        runComposeUiTest {
            val idle =
                BundledPluginCatalog.plugins.map {
                    PluginStatus(
                        it.id,
                        it.name,
                        false,
                        "Inactive · No current demand",
                    )
                }
            val metadata = PluginStatus(METADATA_ID, "Python metadata", true, "Active · Open pyproject.toml")
            val reports =
                MutableStateFlow(
                    PluginReport(
                        idle + metadata,
                        emptyList(),
                        42,
                        listOf("Test Explorer (running)", "NuGet (idle, unloads after 2 min)"),
                    ),
                )
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    PluginsPanel(
                        PluginsSettings(),
                        {},
                        modifier = Modifier.background(LocalIntelliJColors.current.toolWindowBackground),
                        reports = reports,
                    )
                }
            }
            onNodeWithText("1 of ${idle.size + 1} plugins active · IDE heap 42 MiB").assertIsDisplayed()
            onNodeWithText("No external language servers running").assertIsDisplayed()
            val loaded = "Loaded features · Test Explorer (running), NuGet (idle, unloads after 2 min)"
            onNodeWithText(loaded).assertIsDisplayed()
            val theme = if (dark) "dark" else "light"
            onRoot().saveUiArtifacts("plugins-features-$theme")
            val active =
                idle.single { it.id == PYTHON_ID }.copy(
                    active = true,
                    detail = "Active · Open Python document · Started in 120 ms",
                )
            runOnIdle {
                reports.value =
                    PluginReport(
                        idle.filterNot { it.id == PYTHON_ID } + active + metadata,
                        listOf(
                            ServerUsage("pyright · /repo/api", 123, 80),
                            ServerUsage("pyright · /repo/jobs", 456, 29),
                        ),
                        43,
                    )
            }
            onNodeWithText("${active.name}, Python metadata").assertIsDisplayed()
            val processes =
                "pyright · /repo/api · PID 123 · 80 ms CPU time\n" +
                    "pyright · /repo/jobs · PID 456 · 29 ms CPU time"
            onNodeWithText(processes).assertIsDisplayed()
            onNodeWithText(loaded).assertDoesNotExist()
            onRoot().saveUiArtifacts("plugins-$theme")
            onNodeWithText("pyproject.toml · Active · Open pyproject.toml").performScrollTo().assertIsDisplayed()
            onNodeWithText(active.detail).assertIsDisplayed()
            onRoot().saveUiArtifacts("plugins-python-$theme")
        }
}
