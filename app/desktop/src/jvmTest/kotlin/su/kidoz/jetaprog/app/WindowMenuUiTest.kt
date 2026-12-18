package su.kidoz.jetaprog.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.components.WindowMenu
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WindowMenuUiTest {
    @Test
    fun projectLabelsUseOnlyEnoughOfThePathToTellWindowsApart() {
        val labels = windowLabels(listOf("/one/src/atlas", "/two/src/atlas", "/work/notes", null, null))
        assertEquals(
            listOf("one/src/atlas", "two/src/atlas", "notes", "Welcome 1", "Welcome 2"),
            labels.map { it.replace(File.separatorChar, '/') },
        )
    }

    @Test
    fun menuFocusesTheChosenProjectAndTracksNewAndClosedWindows() {
        val root = createTempDirectory("window-menu").toRealPath().toFile()
        val windows = ProjectWindows()
        val first = windows.open.single()
        windows.newWindow()
        val second = windows.open.last()
        var focused = 0
        second.focus = { focused++ }
        try {
            runBlocking {
                first.initialize()
                first.requestOpen(root.resolve("notes").apply { mkdir() }.path)
                second.initialize()
                second.requestOpen(root.resolve("atlas").apply { mkdir() }.path)
            }
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        CompositionLocalProvider(LocalWindowEntries provides windowEntries(windows.open)) {
                            Box(Modifier.size(480.dp, 420.dp)) {
                                WindowMenu(first, false, {}, {})
                            }
                        }
                    }
                }
                val menu = onNodeWithText("Window")
                menu.performClick()
                onNodeWithText("Close Editor Tab").assertIsNotEnabled()
                onNodeWithText("Close Project").assertIsDisplayed()
                onNodeWithText("notes").assertIsSelected()
                onNode(isPopup()).saveUiArtifacts("window-menu")
                onNodeWithText("atlas").performClick()
                runOnIdle {
                    assertEquals(1, focused)
                    assertEquals(2, windows.open.size)
                    second.close()
                }
                menu.performClick()
                onNodeWithText("atlas").assertDoesNotExist()
                onNodeWithText("New Window").performClick()
                menu.performClick()
                onNodeWithText("Welcome").assertIsDisplayed()
            }
        } finally {
            runBlocking { (windows.open + second).distinct().forEach { it.app.shutdown() } }
            root.deleteRecursively()
        }
    }
}
