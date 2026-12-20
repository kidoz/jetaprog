package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.build.TestExplorerIntent
import su.kidoz.jetaprog.app.build.TestExplorerState
import su.kidoz.jetaprog.app.build.TestTarget
import su.kidoz.jetaprog.app.build.csharpRunPoints
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.DotNetTestCase
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.TestOutcome
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.editor.state.EditorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CSharpGutterUiTest {
    private val source = "/repo/App.cs"
    private val target =
        DotNetTarget("/repo/App.csproj", "net11.0", true, false, "App", "15.0", sources = setOf(source))
    private val workspace = DotNetWorkspace(entry = target.path, targets = listOf(target), evaluated = true)

    @Test
    fun playExecutesOnceAndSecondaryAndKeyboardMenusChooseDebug() =
        runComposeUiTest {
            val text = "class Program {\n    static void Main() {}\n}"
            val launches = mutableListOf<ConfigurationIntent.EditorTarget>()
            val markers =
                csharpRunPoints(
                    text,
                ).gutterTargets(source, "/repo", workspace, ConfigurationState(), null, launches::add, {
                    error("Test")
                })
            val breaks = mutableListOf<Int>()
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        EditorState(content = text),
                        onContentChange = { error("Edit") },
                        runTargets = markers,
                        debug = EditorDebugInfo(emptySet(), null, emptyMap(), false, breaks::add),
                    )
                }
            }
            val play = onNodeWithContentDescription("Run App.csproj · net11.0")
            play.performMouseInput { click() }
            runOnIdle { assertEquals(listOf(false), launches.map { it.debug }) }
            play.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Debug").performClick()
            play.requestFocus().performKeyInput { pressKey(Key.Menu) }
            onNodeWithText("Run").performClick()
            runOnIdle {
                assertEquals(listOf(false, true, false), launches.map { it.debug })
                assertTrue(breaks.isEmpty())
            }
            onNodeWithContentDescription("Set breakpoint on line 2").performMouseInput { click() }
            runOnIdle { assertEquals(listOf(2), breaks) }
        }

    @Test
    fun testClassAndMethodHaveSeparateActionsAndAccessibleResults() =
        runComposeUiTest {
            val text =
                """
                using Xunit;

                public class ArithmeticTests
                {
                    [Fact]
                    public void Sum() => Assert.Equal(4, 2 + 2);

                    [Fact]
                    public void Difference() => Assert.Equal(2, 5 - 2);

                    [Fact(Skip = "Later")]
                    public void Product() => Assert.Equal(6, 2 * 3);
                }
                """.trimIndent()
            val test = target.copy(test = true)
            val key = TestTarget(test.path, test.framework)
            val names = listOf("Sum", "Difference", "Product")
            val rows =
                names.zip(listOf(TestOutcome.PASSED, TestOutcome.FAILED, TestOutcome.SKIPPED)).map { (name, status) ->
                    DotNetTest("ArithmeticTests.$name", cases = listOf(DotNetTestCase(name, status, 1, "")))
                }
            val launches = mutableListOf<TestExplorerIntent.RunSource>()
            val points = csharpRunPoints(text)
            val dark = mutableStateOf(true)
            val results = mutableStateOf(TestExplorerState(entry = workspace.entry))
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    val markers =
                        points.gutterTargets(
                            source,
                            "/repo",
                            workspace.copy(targets = listOf(test)),
                            ConfigurationState(),
                            results.value,
                            { error("Run") },
                            launches::add,
                        )
                    Box(Modifier.fillMaxSize().testTag("tests")) {
                        CodeEditor(
                            EditorState(content = text),
                            onContentChange = { error("Edit") },
                            runTargets = markers,
                        )
                    }
                }
            }
            val suffix = " · App.csproj · net11.0"
            onNodeWithTag("tests").saveUiArtifacts("csharp-play-dark")
            onNodeWithContentDescription("Run test ArithmeticTests.Sum$suffix").performMouseInput { click() }
            runOnIdle { results.value = results.value.copy(tests = mapOf(key to rows)) }
            val group = onNodeWithContentDescription("Run all tests ArithmeticTests$suffix (failed)")
            val method = onNodeWithContentDescription("Run test ArithmeticTests.Sum$suffix (passed)")
            onNodeWithContentDescription("Run test ArithmeticTests.Product$suffix (skipped)").assertIsDisplayed()
            onNodeWithTag("tests").saveUiArtifacts("csharp-tests-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("tests").saveUiArtifacts("csharp-tests-light")
            method.assertIsDisplayed()
            group.performMouseInput { click() }
            group.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Debug all tests").performClick()
            runOnIdle {
                assertEquals(listOf("Sum", null, null), launches.map { it.test.method })
                assertEquals(listOf(false, false, true), launches.map { it.debug })
            }
        }

    @Test
    fun multiTargetLaunchRequiresAnExplicitChoiceAndWorksWithHiddenLineNumbers() =
        runComposeUiTest {
            val text = "System.Console.WriteLine(42);"
            val launches = mutableListOf<ConfigurationIntent.EditorTarget>()
            val markers =
                csharpRunPoints(text).gutterTargets(
                    source,
                    "/repo",
                    workspace.copy(targets = listOf(target, target.copy(framework = "net10.0"))),
                    ConfigurationState(),
                    null,
                    launches::add,
                    { error("Test") },
                )
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        EditorState(content = text),
                        onContentChange = { error("Edit") },
                        runTargets = markers,
                        settings =
                            su.kidoz.jetaprog.settings.model
                                .EditorSettings(showLineNumbers = false),
                    )
                }
            }
            onNodeWithContentDescription("Choose run target").performMouseInput { click() }
            runOnIdle { assertTrue(launches.isEmpty()) }
            onNodeWithText("Run App.csproj · net10.0").performClick()
            runOnIdle { assertEquals("App.csproj · net10.0", launches.single().target.name) }
        }
}
