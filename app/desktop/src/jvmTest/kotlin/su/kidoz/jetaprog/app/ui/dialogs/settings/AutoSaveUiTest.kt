package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.EditorPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AutoSaveUiTest {
    private fun EditorSettings.applyChange(intent: SettingsIntent): EditorSettings =
        when (intent) {
            is SettingsIntent.SetAutoSaveAfterEdit -> copy(autoSaveAfterEdit = intent.value)
            is SettingsIntent.SetAutoSaveOnIdle -> copy(autoSaveOnIdle = intent.value)
            is SettingsIntent.SetAutoSaveIdleSeconds -> copy(autoSaveIdleSeconds = intent.value)
            is SettingsIntent.SetSaveOnFocusLoss -> copy(saveOnFocusLoss = intent.value)
            else -> error("Unexpected action")
        }

    @Test
    fun editorOffersIndependentTriggersInBothThemes() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val settings = mutableStateOf(EditorSettings())
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    EditorPanel(
                        settings.value,
                        modifier = Modifier.background(LocalIntelliJColors.current.background),
                        onIntent = { settings.value = settings.value.applyChange(it) },
                    )
                }
            }
            onNodeWithContentDescription("Save After Editing").performScrollTo().performClick()
            onNodeWithText("Auto-Save Delay").assertDoesNotExist()
            onNodeWithContentDescription("Save on Focus Loss").performScrollTo().performClick()
            onNodeWithContentDescription("Save When Idle").performScrollTo().performClick()
            onNodeWithContentDescription("Idle Time").performScrollTo().performTextReplacement("25")
            waitForIdle()
            assertEquals(
                EditorSettings(
                    autoSaveAfterEdit = false,
                    saveOnFocusLoss = false,
                    autoSaveOnIdle = true,
                    autoSaveIdleSeconds = 25,
                ),
                settings.value,
            )
            onRoot().saveUiArtifacts("autosave-dark")
            dark.value = false
            waitForIdle()
            onRoot().saveUiArtifacts("autosave-light")
        }
}
