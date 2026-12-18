package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.settings.SettingsCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class PerformancePanelUiTest {
    @Test
    fun darkPolicyControls() = checkPanel(true, "dark")

    @Test
    fun lightPolicyControls() = checkPanel(false, "light")

    private fun checkPanel(
        dark: Boolean,
        theme: String,
    ) = runComposeUiTest {
        val state = mutableStateOf(SettingsState(isVisible = true, selectedCategory = SettingsCategory.PERFORMANCE))
        setContent {
            JetaProgTheme(darkTheme = dark) {
                SettingsDialog(state.value, { action ->
                    if (action is SettingsIntent.SetPerformance) {
                        state.value = state.value.copy(performance = action.settings)
                    }
                })
            }
        }
        assertEquals(
            SettingsIntent.SelectSubItem("Heap usage threshold", SettingsCategory.PERFORMANCE),
            firstSettingMatch("memory"),
        )
        onNode(isRoot() and hasAnyDescendant(hasText("Automatic unloading"))).saveUiArtifacts("performance-$theme")
        onNodeWithContentDescription("Heap usage threshold, 80%, collapsed").performScrollTo().performClick()
        onNodeWithText("90%").performClick()
        onNodeWithContentDescription("Gradle, 5 min, collapsed").performScrollTo().performClick()
        onNodeWithText("Never").performClick()
        onNodeWithContentDescription("Automatic unloading").performScrollTo().performClick()
        runOnIdle {
            assertEquals(90, state.value.performance.indexHeapPercent)
            assertEquals(0, state.value.performance.gradleIdleMinutes)
            assertFalse(state.value.performance.automaticUnloading)
        }
    }
}
