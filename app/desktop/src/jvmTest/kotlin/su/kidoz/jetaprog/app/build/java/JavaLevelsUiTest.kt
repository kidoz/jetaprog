package su.kidoz.jetaprog.app.build.java

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.JavaSettingsPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class JavaLevelsUiTest {
    @Test
    fun darkJavaSettings() = checkPanel(true)

    @Test
    fun lightJavaSettings() = checkPanel(false)

    private fun checkPanel(dark: Boolean) =
        runComposeUiTest {
            val main =
                standardScope(
                    ".",
                    "main",
                ).copy(
                    version = 8,
                    origin = "Gradle options.release",
                    estimated = false,
                    toolchain = 25,
                    api = 8,
                    target = 8,
                )
            val test =
                standardScope(
                    ".",
                    "test",
                ).copy(version = 17, origin = "Gradle options.release", estimated = false)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    var overrides by remember { mutableStateOf(emptyMap<String, JavaLevelOverride>()) }
                    SettingsDialog(
                        state =
                            SettingsState(
                                isVisible = true,
                                activeScope = SettingsScope.WORKSPACE,
                                selectedCategory = SettingsCategory.LANGUAGES,
                                selectedSubItem = "Java",
                            ),
                        onIntent = {},
                        javaSettings = {
                            JavaSettingsPanel(
                                JavaLevels("/repo", listOf(main, test)),
                                active = main,
                                overrides = overrides,
                                editable = true,
                                onIntent = {
                                    val change = it as SettingsIntent.SetJavaLevel
                                    overrides = mapOf(change.key to requireNotNull(change.level))
                                },
                                sync = {},
                            )
                        },
                    )
                }
            }
            onNodeWithText("Java 8").assertIsDisplayed()
            onRoot().saveUiArtifacts("java-levels-" + if (dark) "dark" else "light")
            onNodeWithText("Root / main").performClick()
            onNodeWithText("Root / test").performClick()
            onNodeWithText("Java 17").assertIsDisplayed()
            onNodeWithText("Auto from build").performClick()
            onNodeWithText("Java 25").performClick()
            onNodeWithText("Enable Java 25 preview features").performScrollTo().performClick()
            onNodeWithText("Java 25 preview").performScrollTo().assertIsDisplayed()
            onNodeWithText("Records").performScrollTo().assertIsDisplayed()
        }
}
