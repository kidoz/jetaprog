package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.components.IntelliJEditorTabs
import su.kidoz.jetaprog.app.ui.components.ResizableSidebar
import su.kidoz.jetaprog.app.ui.components.revealSelectedTab
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.editor.CodeEditor
import su.kidoz.jetaprog.app.ui.panels.BottomPanel
import su.kidoz.jetaprog.app.ui.panels.BottomTab
import su.kidoz.jetaprog.app.ui.panels.ProblemsContent
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import su.kidoz.jetaprog.project.state.PanelLayout
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ResponsiveLayoutUiTest {
    @Test
    fun sidebarKeepsItsPreferredSizeAtAWindowLimitAndResetsAtFractionalScale() =
        runComposeUiTest {
            val layout = MutableStateFlow(PanelLayout(projectPanelWidth = 340))
            val maximum = mutableStateOf(400.dp)
            val compact = mutableStateOf(false)
            setContent {
                JetaProgTheme(uiScale = 1.25f) {
                    Row(Modifier.size(620.dp, 320.dp)) {
                        ResizableSidebar(layout, compact.value, maximum.value) { Box(it) }
                    }
                }
            }

            val handle = onNodeWithContentDescription("Resize sidebar")

            fun assertWidth(width: Int) {
                val left = handle.fetchSemanticsNode().boundsInRoot.left
                assertEquals(width * 1.25f, left, absoluteTolerance = 0.5f)
            }
            assertWidth(340)
            handle.performSemanticsAction(SemanticsActions.RequestFocus)
            runOnIdle { maximum.value = 240.dp }
            assertWidth(240)
            handle.performKeyInput { pressKey(Key.DirectionRight) }
            runOnIdle {
                assertEquals(340, layout.value.projectPanelWidth)
                maximum.value = 400.dp
            }
            assertWidth(340)
            handle.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            assertWidth(324)
            runOnIdle { compact.value = true }
            handle.performKeyInput { pressKey(Key.DirectionLeft) }
            assertWidth(308)
            runOnIdle {
                assertEquals(324, layout.value.projectPanelWidth)
                compact.value = false
            }
            assertWidth(324)
            handle.performMouseInput {
                click()
                advanceEventTime(100)
                click()
            }
            assertWidth(PanelLayout().projectPanelWidth)
            assertEquals(PanelLayout().projectPanelWidth, layout.value.projectPanelWidth)
            // Restoring a saved layout while the same sidebar stays open.
            runOnIdle { layout.value = PanelLayout(projectPanelWidth = 360) }
            assertWidth(360)
        }

    @Test
    fun manualScrollingIsPreservedUntilTheViewportOrSelectedFileChanges() =
        runComposeUiTest {
            val scroll = ScrollState(0)
            val width = mutableStateOf(350.dp)
            val file = mutableStateOf("One.kt")
            setContent {
                JetaProgTheme {
                    Row(Modifier.size(width.value, 40.dp).horizontalScroll(scroll)) {
                        repeat(8) { index ->
                            Box(Modifier.revealSelectedTab(scroll, index == 6, file.value).size(100.dp, 40.dp))
                        }
                    }
                }
            }
            runOnIdle {
                assertEquals(350, scroll.value)
                scroll.dispatchRawDelta(-150f)
            }
            runOnIdle {
                assertEquals(200, scroll.value)
                width.value = 300.dp
            }
            runOnIdle {
                assertEquals(400, scroll.value)
                scroll.dispatchRawDelta(-150f)
            }
            runOnIdle {
                assertEquals(250, scroll.value)
                file.value = "Two.kt"
            }
            runOnIdle { assertEquals(400, scroll.value) }
        }

    private fun SemanticsNodeInteraction.assertWholeTabVisible() {
        val tab = assertIsSelected().assertIsDisplayed().fetchSemanticsNode()
        assertTrue(tab.boundsInRoot.width >= tab.size.width - 1f, "selected tab is clipped")
    }

    @Test
    fun editorAndToolTabsStayFullyVisibleAcrossWindowAndScaleChanges() =
        runComposeUiTest {
            val files = listOf("Project", "Editor", "Preview", "Search", "Build", "Settings", "Workspace")
            val tabs = files.map { EditorTab(uri = DocumentUri.file("/atlas/$it.kt"), name = "$it.kt") }
            val source =
                """
                package atlas.ui

                data class Workspace(val files: List<String>) {
                    fun find(query: String): List<String> {
                        val matches = files.filter { query in it }
                        return results.sorted()
                    }
                }
                """.trimIndent()
            val issue =
                Diagnostic(
                    TextRange(TextPosition(5, 15), TextPosition(5, 22)),
                    "Unresolved reference: results",
                    DiagnosticSeverity.ERROR,
                )
            val document =
                EditorState(content = source, tokens = KotlinLexer().tokenize(source), diagnostics = listOf(issue))
            val problems = listOf(WorkspaceDiagnostic(tabs.last().uri, issue))
            val width = mutableStateOf(920.dp)
            val scale = mutableStateOf(1f)
            setContent {
                Box(Modifier.size(width.value, 520.dp)) {
                    JetaProgTheme(darkTheme = true, uiScale = scale.value) {
                        Column(Modifier.fillMaxSize()) {
                            IntelliJEditorTabs(tabs, tabs.lastIndex, {}, {})
                            CodeEditor(document, {}, modifier = Modifier.weight(1f))
                            BottomPanel(
                                selectedTab = BottomTab.PROBLEMS,
                                problemsCount = 1,
                                initialHeight = 180,
                                onSelectTab = {},
                                onClose = {},
                            ) { ProblemsContent(problems) }
                        }
                    }
                }
            }
            val active = onNode(hasText("Workspace.kt") and isSelected())
            active.performSemanticsAction(SemanticsActions.RequestFocus)
            for ((size, factor) in listOf(920 to 1f, 460 to 1f, 480 to 1.25f, 640 to 1.5f, 920 to 1f)) {
                runOnIdle {
                    width.value = size.dp
                    scale.value = factor
                }
                waitForIdle()
                active.assertIsFocused().assertWholeTabVisible()
                onNodeWithText("Problems").assertWholeTabVisible()
                onNode(hasSetTextAction()).assertIsDisplayed()
                onNodeWithContentDescription("Editor scrollbar").assertIsDisplayed()
                if (factor == 1f) onRoot().saveUiArtifacts("resize-workspace-$size")
            }
        }

    @Test
    fun settingsAtMinimumWindowSize() {
        for ((scale, framed) in listOf(1.25f to false, 1.5f to false, 1.75f to false, 2f to false, 2f to true)) {
            val variant = if (framed) "frame" else scale.toString()
            runComposeUiTest {
                val actions = mutableListOf<SettingsIntent>()
                val state =
                    mutableStateOf(
                        SettingsState(
                            isVisible = true,
                            appearance = AppearanceSettings.DEFAULT.copy(uiScale = scale),
                            hasUnsavedChanges = true,
                        ),
                    )
                setContent {
                    val titleHeight = if (framed) Dimensions.titleBarHeight * scale else 0f
                    Box(Modifier.size(640.dp, (420f - titleHeight).dp)) {
                        JetaProgTheme(darkTheme = scale == 1.5f, uiScale = scale) {
                            SettingsDialog(state.value, actions::add)
                        }
                    }
                }
                onRoot().saveUiArtifacts("responsive-settings-$variant")
                runOnIdle { state.value = state.value.copy(selectedSubItem = "Font Family") }
                onRoot().saveUiArtifacts("responsive-font-$variant")
                onNodeWithContentDescription("Font Family", substring = true).assertIsDisplayed()
                onNodeWithContentDescription("Search settings").assertIsFocused()
                onNodeWithContentDescription("Categories").assertIsDisplayed()
                val scope = onNodeWithContentDescription("Settings scope, User, collapsed")
                scope.assertIsDisplayed().performClick()
                onNodeWithText("Workspace").assertIsDisplayed().performKeyInput { pressKey(Key.Escape) }
                onNodeWithText("Apply").assertIsDisplayed().performClick()
                onNodeWithText("OK").assertIsDisplayed()
                onNodeWithText("100%").assertIsDisplayed().performClick()
                onNodeWithContentDescription("Reset to Defaults").assertIsDisplayed()
                runOnIdle {
                    assertEquals(
                        listOf<SettingsIntent>(SettingsIntent.Apply, SettingsIntent.SetUiScale(1f)),
                        actions,
                    )
                }
            }
        }
    }
}
