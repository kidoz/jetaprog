package su.kidoz.jetaprog.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.settings.window.WindowBounds
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WindowShutdownUiTest {
    @Test
    fun quitWaitsForJavaObserverCancellationAndFinalWrites() {
        val root = Files.createTempDirectory("shutdown-test").toRealPath().toFile()
        val windows = ProjectWindows()
        val window = windows.open.single()
        val exited = AtomicBoolean()
        try {
            runBlocking {
                window.initialize()
                window.requestOpen(root.path)
                // Cancellation of this session observer has to resume on the AWT event thread.
                assertNotNull(window.app.session.value).awaitJavaLevels()
            }
            runComposeUiTest {
                setContent {
                    WindowLifecycle(windows, onLastClose = {
                        assertNull(window.app.session.value)
                        assertTrue(root.resolve(".jetaprog/workspace.json").isFile)
                        assertEquals(WindowBounds(40, 50, 960, 720), window.app.windowStateStore.load())
                        exited.set(true)
                    }) { _, state ->
                        LaunchedEffect(state) {
                            state.placement = WindowPlacement.Floating
                            state.position = WindowPosition.Absolute(40.dp, 50.dp)
                            state.size = DpSize(960.dp, 720.dp)
                            windows.requestQuit()
                        }
                    }
                }
                waitUntil(timeoutMillis = 10_000) { exited.get() }
            }
        } finally {
            runBlocking { windows.open.forEach { it.app.shutdown() } }
            root.deleteRecursively()
        }
    }
}
