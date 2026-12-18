package su.kidoz.jetaprog.app.build

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.firstSettingMatch
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.DotNetSettingsPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DotNetToolsUiTest {
    @Test
    fun detectsOnOpenAndChecksDraftOnlyOnRequest() =
        runComposeUiTest {
            val saved = DotNetToolSettings()
            val settings = mutableStateOf(saved)
            val dark = mutableStateOf(true)
            val checks = mutableListOf<DotNetToolSettings>()
            val tools = DotNetToolchain(cli = "/usr/local/bin/dotnet")
            val path = File("custom tools/dotnet").absolutePath
            assertEquals(SettingsIntent.SelectSubItem(".NET", SettingsCategory.LANGUAGES), firstSettingMatch("Roslyn"))
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    val background = LocalIntelliJColors.current.toolWindowBackground
                    Box(Modifier.background(background).padding(Spacing.lg.dp)) {
                        DotNetSettingsPanel(
                            saved,
                            settings.value,
                            onIntent = { settings.value = (it as SettingsIntent.SetDotNetTools).settings },
                            inspect = {
                                checks.add(it)
                                DotNetInspection(tools, listOf("10.0.405", "11.0.101"), null, false, false)
                            },
                        )
                    }
                }
            }
            onNodeWithText("10.0.405", substring = true).assertIsDisplayed()
            onRoot().saveUiArtifacts("dotnet-tools-dark")
            onNodeWithContentDescription(".NET CLI").performTextReplacement(path)
            waitForIdle()
            assertEquals(listOf(saved), checks)
            onNodeWithText("Check tools").performClick()
            dark.value = false
            onNodeWithText("11.0.101", substring = true).assertIsDisplayed()
            assertEquals(listOf(saved, saved.copy(cli = path)), checks)
            onRoot().saveUiArtifacts("dotnet-tools-light")
        }
}
