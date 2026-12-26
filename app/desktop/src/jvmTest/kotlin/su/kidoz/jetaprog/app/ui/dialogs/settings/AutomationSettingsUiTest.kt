package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.WorkflowTemplate
import su.kidoz.jetaprog.app.WorkspaceRecovery
import su.kidoz.jetaprog.app.ui.agent.TemplateEditor
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.settings.SettingsCategory
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AutomationSettingsUiTest {
    @Test
    fun projectTemplatesAreSearchableEditableAndUnique() =
        runDesktopComposeUiTest(1024, 720) {
            val state =
                SettingsState(
                    isVisible = true,
                    selectedCategory = SettingsCategory.TOOLS,
                    selectedSubItem = "Automation",
                )
            val original = WorkflowTemplate("Review", checks = "echo test")
            val data = mutableStateOf(WorkspaceRecovery(templates = listOf(original)))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    SettingsDialog(state, {}, automation = {
                        TemplateEditor(data.value, { old, next ->
                            val templates = data.value.templates.filterNot { it == old } + listOfNotNull(next)
                            data.value = data.value.copy(templates = templates)
                        })
                    })
                }
            }
            val match = SettingsIntent.SelectSubItem("Automation", SettingsCategory.TOOLS)
            assertEquals(match, firstSettingMatch("automation"))
            onRoot().saveUiArtifacts("automation-settings")
            onNodeWithContentDescription("Template, Review, collapsed").performScrollTo().performClick()
            onNodeWithText("New template…").performClick()
            onNodeWithContentDescription("Template name").performTextReplacement("review")
            onNodeWithText("Save template").performScrollTo().assertIsNotEnabled()
            onNodeWithContentDescription("Template name").performScrollTo().performTextReplacement("Build")
            onNodeWithText("Save template").performScrollTo().performClick()
            runOnIdle { assertEquals(listOf(original, WorkflowTemplate("Build")), data.value.templates) }
            onNodeWithText("Delete").performScrollTo().performClick()
            runOnIdle { assertEquals(listOf(original), data.value.templates) }
        }
}
