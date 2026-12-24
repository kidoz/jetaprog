package su.kidoz.jetaprog.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import su.kidoz.jetaprog.settings.window.WindowBounds
import su.kidoz.jetaprog.settings.window.WindowStateStore
import java.nio.file.Files
import kotlin.test.Test

/**
 * Drives the effect that keeps the stored window state current. The [WindowState] is moved the
 * way Compose moves it when the user resizes, maximizes and closes the window.
 */
@OptIn(ExperimentalTestApi::class)
class MainWindowPersistenceUiTest {
    @Test
    fun boundsAreStoredOnceTheWindowSettlesAndAgainWhenItCloses() =
        runComposeUiTest {
            val file = Files.createTempDirectory("jetaprog-window").resolve("window-state.json").toFile()
            val store = WindowStateStore(file)
            // A separate reader, so the assertions never touch the store the effect writes through.
            val stored = WindowStateStore(file)
            val windowState = WindowState()
            var open by mutableStateOf(true)
            setContent {
                val cleanup = rememberCoroutineScope()
                if (open) {
                    PersistWindowState(windowState, restored = null, store = store, cleanup = cleanup)
                }
            }

            // The window appears, and the user drags and resizes it.
            windowState.position = WindowPosition.Absolute(10.dp, 20.dp)
            windowState.size = DpSize(1200.dp, 800.dp)
            settle()
            waitUntil(timeoutMillis = TIMEOUT_MILLIS) { stored.load() == WindowBounds(10, 20, 1200, 800) }

            // The user maximizes: the window now reports the maximized rectangle, not where it floats.
            windowState.placement = WindowPlacement.Maximized
            windowState.position = WindowPosition.Absolute(0.dp, 25.dp)
            windowState.size = DpSize(1512.dp, 957.dp)
            settle()
            val floating = WindowBounds(10, 20, 1200, 800)
            waitUntil(timeoutMillis = TIMEOUT_MILLIS) { stored.load() == floating.copy(maximized = true) }

            // The user un-maximizes and closes right away, before the window settles again.
            windowState.placement = WindowPlacement.Floating
            windowState.position = WindowPosition.Absolute(30.dp, 40.dp)
            windowState.size = DpSize(1000.dp, 700.dp)
            open = false
            waitForIdle()

            waitUntil(timeoutMillis = TIMEOUT_MILLIS) { stored.load() == WindowBounds(30, 40, 1000, 700) }
        }

    /** Lets the time the window needs to settle pass, and the effect run. */
    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(WINDOW_STATE_SETTLE_MILLIS)
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
