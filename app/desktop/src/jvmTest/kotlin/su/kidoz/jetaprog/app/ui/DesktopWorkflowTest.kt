package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.launchProblem
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentSurfaceContent
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.components.IntelliJEditorTabs
import su.kidoz.jetaprog.app.ui.components.distinctTabNames
import su.kidoz.jetaprog.app.ui.components.documentLineEnding
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.dialogs.settings.firstSettingMatch
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.IntelliJLightColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.settings.SettingsCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression checks for working in a constrained desktop window. */
@OptIn(ExperimentalTestApi::class)
class DesktopWorkflowTest {
    @Test
    fun onlyClaimsASeparatorWhenPresent() {
        assertNull(documentLineEnding("single line"))
        assertEquals("LF", documentLineEnding("a\nb\n"))
        assertEquals("CRLF", documentLineEnding("a\r\nb\r\n"))
        assertEquals("CR", documentLineEnding("a\r"))
        assertEquals("Mixed", documentLineEnding("a\nb\r\n"))
        assertEquals("Mixed", documentLineEnding("a\r\nb\r"))
    }

    @Test
    fun applicationRequiresAnExecutableEvenWhenLoadedFromDisk() {
        fun config(path: String) =
            RunConfiguration(
                id = ConfigurationId("app"),
                name = "Application",
                type = ConfigurationType.APPLICATION,
                settings = ConfigurationSettings.Application(executablePath = path),
            )
        assertNotNull(config(" \t").launchProblem)
        assertNull(config("my-program").launchProblem)
    }

    @Test
    fun duplicateNamesUseTheShortestUniqueSuffix() {
        assertEquals(
            listOf("src/pkg/Main.kt", "test/pkg/Main.kt", "tools/Main.kt", "README.md"),
            distinctTabNames(listOf("/a/src/pkg/Main.kt", "/a/test/pkg/Main.kt", "C:\\tools\\Main.kt", "/a/README.md")),
        )
    }

    @Test
    fun switchingToAnOffscreenTabRevealsItInBothDirections() =
        runComposeUiTest {
            val active = mutableStateOf(0)
            val tabs = (0..15).map { EditorTab(uri = DocumentUri.file("/files/$it.kt"), name = "$it.kt") }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(320.dp, 80.dp)) {
                        IntelliJEditorTabs(tabs, active.value, {}, {})
                    }
                }
            }
            for (index in listOf(15, 0)) {
                runOnIdle { active.value = index }
                onNodeWithText("$index.kt").assertIsSelected().assertIsDisplayed()
            }
        }

    @Test
    fun searchResolvesToTheCorrectPanelAndControl() {
        assertEquals(
            SettingsIntent.SelectSubItem("UI Scale", SettingsCategory.APPEARANCE),
            firstSettingMatch("ui scale"),
        )
        assertEquals(
            SettingsIntent.SelectSubItem("Trim Trailing Whitespace", SettingsCategory.EDITOR),
            firstSettingMatch("trailing whitespace"),
        )
    }

    @Test
    fun saveActionsRevealsControlsBelowTheHeading() =
        runComposeUiTest {
            val target = mutableStateOf<String?>(null)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(800.dp, 500.dp)) {
                        SettingsDialog(
                            SettingsState(
                                isVisible = true,
                                selectedCategory = SettingsCategory.EDITOR,
                                selectedSubItem = target.value,
                            ),
                            onIntent = {},
                        )
                    }
                }
            }
            runOnIdle { target.value = "Save Actions" }
            onNodeWithText("Trim Trailing Whitespace").assertIsDisplayed()
            onNodeWithText("Insert Final Newline").assertIsDisplayed()
        }

    @Test
    fun openingAgentWaitsForAnExplicitConnection() =
        runComposeUiTest {
            val actions = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(640.dp, 420.dp)) {
                        AgentSurfaceContent(AgentUiState(), actions::add, showRail = true)
                    }
                }
            }
            runOnIdle { assertTrue(actions.isEmpty()) }
            onNodeWithText("Connect").assertIsDisplayed().performClick()
            runOnIdle { assertEquals(listOf<AgentIntent>(AgentIntent.EnsureConnected), actions) }
        }

    @Test
    fun narrowMenusCanReachBothEndsWithAPointer() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(320.dp, 80.dp)) {
                        MenuStrip(IntelliJColors.background) {
                            repeat(10) { Text("Item $it", modifier = Modifier.width(80.dp)) }
                        }
                    }
                }
            }
            onNodeWithContentDescription("Show more menus").performClick()
            onNodeWithText("Item 9").assertIsDisplayed()
            onNodeWithContentDescription("Show more menus").assertIsNotEnabled()
            onNodeWithContentDescription("Show earlier menus").performClick()
            onNodeWithText("Item 0").assertIsDisplayed()
            onNodeWithContentDescription("Show earlier menus").assertIsNotEnabled()
        }

    @Test
    fun mutedTextAndInputEdgesRemainVisibleInBothPalettes() {
        fun contrast(
            a: Color,
            b: Color,
        ): Float {
            val x = a.luminance() + 0.05f
            val y = b.luminance() + 0.05f
            return maxOf(x, y) / minOf(x, y)
        }
        for (palette in listOf(IntelliJColors, IntelliJLightColors)) {
            assertTrue(contrast(palette.textMuted, palette.background) >= 4.5f)
            assertTrue(contrast(palette.inputPlaceholder, palette.inputBackground) >= 4.5f)
            assertTrue(contrast(palette.inputBorder, palette.inputBackground) >= 3f)
            assertTrue(contrast(palette.buttonPrimaryForeground, palette.accent) >= 3f)
        }
    }
}
