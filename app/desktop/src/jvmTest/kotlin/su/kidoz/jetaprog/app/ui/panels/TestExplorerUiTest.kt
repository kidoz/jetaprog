package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.build.TestExplorerIntent
import su.kidoz.jetaprog.app.build.TestExplorerState
import su.kidoz.jetaprog.app.build.testTargets
import su.kidoz.jetaprog.app.ui.components.ActivityBar
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.DotNetTestCase
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.TestOutcome
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TestExplorerUiTest {
    @Test
    fun stripeIsScopedToDotNetWorkspaces() =
        runComposeUiTest {
            val available = mutableStateOf(false)
            val chosen = mutableListOf<ActivityBarItem>()
            setContent {
                JetaProgTheme {
                    ActivityBar(null, { chosen.add(it) }, showSolution = available.value)
                }
            }
            onNodeWithContentDescription("Test Explorer").assertDoesNotExist()
            available.value = true
            onNodeWithContentDescription("Test Explorer").performClick()
            assertEquals(listOf(ActivityBarItem.TEST_EXPLORER), chosen)
        }

    @Test
    fun discoverRunInspectFilterAndRerun() =
        runComposeUiTest {
            val source = "/repo/Store/CartTests.cs"
            val target =
                DotNetTarget(
                    "/repo/Store.Tests.csproj",
                    "net11.0",
                    false,
                    true,
                    "Store.Tests",
                    "15.0",
                    sources = setOf(source),
                )
            val workspace = DotNetWorkspace(entry = "/repo/Store.slnx", evaluated = true, targets = listOf(target))
            val key = workspace.testTargets().single()
            val state = mutableStateOf(TestExplorerState(entry = workspace.entry))
            val dark = mutableStateOf(true)
            val events = mutableListOf<TestExplorerIntent>()
            val navigated = mutableListOf<Pair<String, Int>>()
            val failed =
                DotNetTest(
                    "CartTests.Discount",
                    cases =
                        listOf(
                            DotNetTestCase(
                                "Discount",
                                TestOutcome.FAILED,
                                14,
                                "Expected 12, got 15\n   at Store.CartTests.Discount() in $source:line 23",
                            ),
                        ),
                )
            val passed =
                DotNetTest("CartTests.AddItem", cases = listOf(DotNetTestCase("AddItem", TestOutcome.PASSED, 3, "")))
            val skipped =
                DotNetTest(
                    "CartTests.Shipping",
                    cases = listOf(DotNetTestCase("Shipping", TestOutcome.SKIPPED, 0, "Later")),
                )
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    TestExplorer(
                        "/repo",
                        workspace,
                        state.value,
                        { events.add(it) },
                        { path, line -> navigated.add(path to line) },
                        Modifier.width(Dimensions.toolWindowDefaultWidth.dp).fillMaxHeight(),
                    )
                }
            }
            onNodeWithContentDescription("Discover tests").performClick()
            assertEquals(TestExplorerIntent.Discover, events.last())
            onNodeWithContentDescription("Run all tests").performClick()
            assertEquals(TestExplorerIntent.RunAll, events.last())
            state.value = state.value.copy(active = key)
            onNodeWithContentDescription("Stop tests").performClick()
            assertEquals(TestExplorerIntent.Stop, events.last())
            state.value = state.value.copy(active = null, tests = mapOf(key to listOf(passed, failed, skipped)))
            onNodeWithText("1 passed · 1 failed · 1 skipped").assertIsDisplayed()
            onNodeWithContentDescription("Run CartTests.Discount").performClick()
            assertEquals(TestExplorerIntent.Run(key, failed), events.last())
            onNodeWithContentDescription("Debug CartTests.Discount").performClick()
            assertEquals(TestExplorerIntent.Run(key, failed, debug = true), events.last())
            onNodeWithText(failed.name).performClick()
            onNodeWithText("Expected 12", substring = true).assertIsDisplayed()
            val panel = onNode(isRoot() and hasAnyDescendant(hasText("Test Explorer")))
            panel.saveUiArtifacts("dotnet-tests-dark")
            onNodeWithContentDescription("Open failure location").performClick()
            assertEquals(listOf(source to 22), navigated)
            onNodeWithContentDescription("Rerun failed tests").performClick()
            assertEquals(TestExplorerIntent.RerunFailed, events.last())
            onNodeWithContentDescription("Show failed tests").performClick()
            assertEquals(TestExplorerIntent.ToggleFailed, events.last())
            dark.value = false
            state.value = state.value.copy(failedOnly = true)
            onNodeWithText(passed.name).assertDoesNotExist()
            onNodeWithText(failed.name).performClick()
            onNodeWithText("Expected 12", substring = true).assertIsDisplayed()
            panel.saveUiArtifacts("dotnet-tests-light")
            onNodeWithContentDescription("Filter tests").performTextReplacement("Cart")
            assertEquals(TestExplorerIntent.Query("Cart"), events.last())
        }
}
