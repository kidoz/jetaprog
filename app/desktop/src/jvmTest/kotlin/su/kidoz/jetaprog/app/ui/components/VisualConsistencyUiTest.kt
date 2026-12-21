package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.panels.BottomPanel
import su.kidoz.jetaprog.app.ui.panels.BottomTab
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.IntelliJLightColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class VisualConsistencyUiTest {
    @Test
    fun problemsTabStaysCenteredAndWarnsOnlyWithDiagnostics() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val count = mutableIntStateOf(0)
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        BottomPanel(BottomTab.TESTS, count.intValue, onSelectTab = {}, onClose = {}) {}
                    }
                }
                val tab = onNodeWithText("Problems")
                val label = onNodeWithText("Problems", useUnmergedTree = true)
                val colors = if (dark) IntelliJColors else IntelliJLightColors
                for (problems in listOf(0, 3)) {
                    runOnIdle { count.intValue = problems }
                    val bounds = tab.fetchSemanticsNode().boundsInRoot
                    val text = label.fetchSemanticsNode().boundsInRoot
                    assertEquals(bounds.center.y, text.center.y, absoluteTolerance = 0.5f)
                    val pixels = tab.captureToImage().toPixelMap()
                    val iconArea = 0 until (text.left - bounds.left).toInt()
                    val tint = if (problems > 0) colors.warning else colors.textSecondary
                    assertTrue(iconArea.any { x -> pixels[x, pixels.height / 2] == tint })
                    tab.performMouseInput { moveTo(center) }
                    tab.saveUiArtifacts("problems-tab-$dark-$problems")
                    tab.performMouseInput { exit() }
                }
            }
        }
    }

    @Test
    fun focusAndHoverRemainIndependentInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Column(
                            Modifier
                                .width(
                                    440.dp,
                                ).background(LocalIntelliJColors.current.surfaceElevated)
                                .padding(Spacing.lg.dp),
                            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                        ) {
                            IntelliJTextField("", {}, label = "Working directory", placeholder = "Project root")
                            IntelliJDropdown("Local", listOf("Local", "Remote"), {}, label = "Environment")
                            IntelliJTextField("808O", {}, label = "Port", error = "Enter a number from 1 to 65535.")
                            IntelliJCheckbox(true, {}, label = "Start in terminal")
                            IntelliJCheckbox(false, {}, label = "Allow parallel runs", enabled = false)
                            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                                IntelliJButton("Delete", {}, style = ButtonStyle.DANGER, icon = Icons.Default.Delete)
                                IntelliJButton("Cancel", {})
                                IntelliJButton("Apply", {}, style = ButtonStyle.PRIMARY, enabled = false)
                                IntelliJButton("Next", {}, style = ButtonStyle.PRIMARY)
                            }
                        }
                    }
                }
                val dropdown = onNodeWithContentDescription("Environment, Local, collapsed")
                dropdown.performSemanticsAction(SemanticsActions.RequestFocus)
                val colors = if (dark) IntelliJColors else IntelliJLightColors
                val delete = onNodeWithText("Delete")
                delete.performMouseInput { moveTo(center) }
                assertEquals(colors.buttonDangerBackgroundHover, delete.colorAtInset(Spacing.sm))
                dropdown.assertIsFocused()
                onNodeWithText("Apply").assertIsNotEnabled()
                onNodeWithText("Allow parallel runs").assertIsNotEnabled()
                onNodeWithText("Next").assertIsDisplayed()
                onRoot().saveUiArtifacts("visual-controls-$dark")
                val port = onNodeWithContentDescription("Port")
                val innerEdge = Dimensions.activeRule - 1
                assertEquals(colors.inputBackground, port.colorAtInset(innerEdge))
                port.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
                assertEquals(colors.error, port.colorAtInset(innerEdge))
                onNodeWithText("Enter a number from 1 to 65535.").assertIsDisplayed()
                onRoot().saveUiArtifacts("visual-invalid-$dark")
            }
        }
    }

    // Sample the straight left edge at 1x, clear of the rounded corners, text and cursor.
    private fun SemanticsNodeInteraction.colorAtInset(inset: Int): Color {
        val image = captureToImage()
        return image.toPixelMap()[inset, image.height / 2]
    }
}
