package su.kidoz.jetaprog.app.build

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DotNetSelectionUiTest {
    @Test
    fun switchesFrameworkInBothThemes() =
        runComposeUiTest {
            val app = DotNetTarget("/repo/App.csproj", "net10.0", true, false, "App", "14.0", "11.0.101")
            val next = app.copy(framework = "net11.0", language = "15.0")
            val model =
                DotNetWorkspace(listOf("/repo/App.slnx"), "/repo/App.slnx", listOf(app, next), app, evaluated = true)
            val state = mutableStateOf(model)
            val dark = mutableStateOf(true)
            val intents = mutableListOf<DotNetIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    DotNetSelection("/repo", state.value) {
                        intents += it
                        if (it is DotNetIntent.Startup) state.value = model.copy(startup = it.target)
                    }
                }
            }
            onNodeWithText("C# 14.0", substring = true).assertIsDisplayed()
            onRoot().saveUiArtifacts("dotnet-selection-dark")
            onNodeWithText("App.csproj · net10.0").performClick()
            onNodeWithText("App.csproj · net11.0").performClick()
            dark.value = false
            onNodeWithText("C# 15.0", substring = true).assertIsDisplayed()
            onNodeWithText("Sync .NET").performClick()
            assertEquals(listOf(DotNetIntent.Startup(next), DotNetIntent.Sync), intents)
            onRoot().saveUiArtifacts("dotnet-selection-light")
        }
}
