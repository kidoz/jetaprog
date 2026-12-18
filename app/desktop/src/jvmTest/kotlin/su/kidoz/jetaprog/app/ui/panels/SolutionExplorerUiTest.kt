package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.build.DotNetIntent
import su.kidoz.jetaprog.app.ui.components.ActivityBar
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SolutionExplorerUiTest {
    @Test
    fun activityBarOffersSolutionWhenEnabled() =
        runComposeUiTest {
            val available = mutableStateOf(false)
            val chosen = mutableListOf<ActivityBarItem>()
            setContent {
                JetaProgTheme {
                    ActivityBar(null, { chosen.add(it) }, showSolution = available.value)
                }
            }
            onNodeWithContentDescription("Solution Explorer").assertDoesNotExist()
            available.value = true
            onNodeWithContentDescription("Solution Explorer").performClick()
            assertEquals(listOf(ActivityBarItem.SOLUTION), chosen)
        }

    @Test
    fun navigatesSourcesAndReferencesAndChangesStartupAndSolution() =
        runComposeUiTest {
            val model = explorerFixture()
            val workspace = mutableStateOf(model)
            val dark = mutableStateOf(true)
            val view = SolutionView()
            val intents = mutableListOf<DotNetIntent>()
            val opened = mutableListOf<String>()
            var packageSelection: Pair<String?, String?>? = null
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    SolutionExplorer(
                        root = "/repo",
                        workspace = workspace.value,
                        activePath = null,
                        view = view,
                        dispatch = {
                            intents.add(it)
                            if (it is DotNetIntent.Startup) workspace.value = model.copy(startup = it.target)
                        },
                        open = { opened.add(it) },
                        managePackages = { path, id -> packageSelection = path to id },
                        modifier = Modifier.width(Dimensions.toolWindowDefaultWidth.dp).fillMaxHeight(),
                    )
                }
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("NuGet").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("Sync .NET").performClick()
            onNodeWithContentDescription("Open Shop.slnx").performClick()
            onNodeWithText("Web.csproj").performClick()
            onNodeWithText("Projects").performClick()
            onAllNodesWithText("Core.csproj")[1].performClick()
            onNodeWithText("NuGet").performClick()
            onNodeWithText("Serilog").performClick()
            onNodeWithContentDescription("Manage NuGet packages").performClick()
            assertEquals("/repo/src/Web/Web.csproj" to "Serilog", packageSelection)
            onNodeWithText("Last restored 4.2.0", substring = true).assertIsDisplayed()
            val tree = onNode(isRoot() and hasAnyDescendant(hasText("Web.csproj")))
            tree.saveUiArtifacts("solution-explorer-dark")
            onNodeWithText("Models").performClick()
            onNodeWithText("Price.cs").performClick()
            dark.value = false
            tree.saveUiArtifacts("solution-explorer-light")
            onNodeWithContentDescription("Set Web.csproj net10.0 as startup").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Program.cs").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("Collapse all").performClick()
            onNodeWithText("Web.csproj").assertDoesNotExist()
            onNodeWithContentDescription("Filter solution").performClick()
            onNode(hasSetTextAction()).performTextReplacement("leg")
            onNodeWithText("Legacy").assertIsDisplayed()
            onNodeWithText("NuGet").performClick()
            onNodeWithText("Legacy").assertDoesNotExist()
            onNodeWithText("NuGet").performClick()
            onNode(hasSetTextAction()).performClick().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Legacy").assertIsFocused()
            onNodeWithText("Legacy").performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("NuGet").assertIsFocused()
            onNodeWithContentDescription("Close tree filter").performClick()
            onNodeWithText("Web.csproj").assertDoesNotExist()
            onNodeWithText("Shop.slnx").performClick()
            onNodeWithText("Other.sln").performClick()
            assertEquals(
                listOf(
                    "/repo/Shop.slnx",
                    "/repo/src/Web/Web.csproj",
                    "/repo/src/Core/Core.csproj",
                    "/repo/Shared/Value.cs",
                ),
                opened,
            )
            assertEquals(
                listOf(
                    DotNetIntent.Sync,
                    DotNetIntent.Startup(model.targets.first()),
                    DotNetIntent.Open("/repo/Other.sln"),
                ),
                intents,
            )
        }
}
