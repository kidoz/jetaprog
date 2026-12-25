package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.TerminalSettingsPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.settings.model.TerminalOptions
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.TerminalTabTitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class TerminalSettingsUiTest {
    @Test
    fun daemonPreferenceIsOptInAndResetsInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val settings = mutableStateOf(TerminalSettings())
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Surface(color = LocalIntelliJColors.current.toolWindowBackground) {
                            TerminalSettingsPanel(settings.value) {
                                settings.value = (it as SettingsIntent.SetTerminal).settings
                            }
                        }
                    }
                }
                assertEquals(false, settings.value.options.avoidDaemons)
                onNodeWithText("Avoid persistent Gradle and Codex daemons").performScrollTo().performClick()
                waitForIdle()
                assertEquals(TerminalOptions(avoidDaemons = true), settings.value.options)
                onNodeWithText("Appearance").performScrollTo()
                onRoot().saveUiArtifacts("terminal-daemons-dark-$dark")
                onNodeWithText("Restore defaults").performScrollTo().performClick()
                waitForIdle()
                assertEquals(TerminalSettings(), settings.value)
            }
        }
    }

    @Test
    fun appearanceClipboardAndShellOptionsAreEditable() =
        runComposeUiTest {
            val settings = mutableStateOf(TerminalSettings())
            setContent {
                JetaProgTheme(darkTheme = true) {
                    TerminalSettingsPanel(settings.value) {
                        settings.value = (it as SettingsIntent.SetTerminal).settings
                    }
                }
            }
            onNodeWithText("Enable shell integration").performScrollTo().performClick()
            onNodeWithContentDescription("Tab title, Automatic", substring = true).performScrollTo().performClick()
            onNodeWithText("Running program").performClick()
            onRoot().saveUiArtifacts("terminal-tab-title-options")
            val scrollback = onNodeWithContentDescription("Scrollback lines")
            scrollback.performScrollTo().performTextReplacement("100001")
            waitForIdle()
            assertNotNull(settings.value.issue())
            scrollback.performTextReplacement("500")
            onNodeWithText("Blink cursor").performScrollTo().performClick()
            onNodeWithText("Copy on selection").performScrollTo().performClick()
            waitForIdle()
            assertNull(settings.value.issue())
            assertEquals(
                TerminalOptions(
                    scrollbackLines = 500,
                    blinkCursor = true,
                    copyOnSelection = true,
                    shellIntegration = false,
                    tabTitle = TerminalTabTitle.RUNNING_PROGRAM,
                ),
                settings.value.options,
            )
        }

    @Test
    fun customProfileValidatesArgumentsEnvironmentAndReset() =
        runComposeUiTest {
            val settings = mutableStateOf(TerminalSettings())
            setContent {
                JetaProgTheme(darkTheme = true) {
                    TerminalSettingsPanel(settings.value) {
                        settings.value = (it as SettingsIntent.SetTerminal).settings
                    }
                }
            }
            onNodeWithText("Add profile").performClick()
            assertNotNull(settings.value.issue())
            onNodeWithContentDescription("Executable path").performTextReplacement("C:\\Tools\\My shell.exe")
            onNodeWithContentDescription("Shell arguments").performTextReplacement("-a\none value")
            onNodeWithContentDescription("Starting directory").performTextReplacement("src")
            onNodeWithContentDescription("Environment variables").performTextReplacement("MISSING")
            assertNotNull(settings.value.issue())
            onNodeWithContentDescription("Environment variables").performTextReplacement("A=one\nB=two")
            waitForIdle()
            val profile = settings.value.defaultProfile()
            assertEquals("C:\\Tools\\My shell.exe", profile.executable)
            assertEquals("-a\none value", profile.arguments)
            assertEquals("src", profile.directory)
            assertEquals("A=one\nB=two", profile.environment)
            assertNull(settings.value.issue())
            onRoot().saveUiArtifacts("terminal-settings")
            onNodeWithText("Restore defaults").performClick()
            assertEquals(TerminalSettings(), settings.value)
        }
}
