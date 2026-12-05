package su.kidoz.jetaprog.platform.attention

import io.github.oshai.kotlinlogging.KotlinLogging
import su.kidoz.jetaprog.platform.PlatformType
import su.kidoz.jetaprog.platform.currentPlatform
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Taskbar
import java.awt.Window

private val logger = KotlinLogging.logger {}

/**
 * [SystemAttention] of a desktop JVM: the taskbar API of the JDK on macOS, the taskbar of
 * Windows through [WindowsAttention], and nothing on Linux, where no common desktop offers it.
 *
 * @param window The main window of the application, the one whose button Windows flashes.
 */
public class JvmSystemAttention(
    private val window: Window?,
) : SystemAttention {
    override fun isAppActive(): Boolean = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow != null

    override fun requestAttention() {
        onEventThread {
            when (currentPlatform().type) {
                PlatformType.MACOS -> taskbar()?.let(::bounce)
                PlatformType.WINDOWS -> window?.let(WindowsAttention::flash)
                else -> Unit
            }
        }
    }

    override fun setBadgeCount(count: Int) {
        onEventThread {
            taskbar()
                ?.takeIf { it.isSupported(Taskbar.Feature.ICON_BADGE_NUMBER) }
                ?.setIconBadge(count.takeIf { it > 0 }?.toString())
        }
    }

    /** The taskbar API of this desktop, or null where it has none, as on a machine without a display. */
    private fun taskbar(): Taskbar? {
        if (GraphicsEnvironment.isHeadless() || !Taskbar.isTaskbarSupported()) return null
        return Taskbar.getTaskbar()
    }

    /** Makes the dock icon bounce until the user comes back to the application. */
    private fun bounce(taskbar: Taskbar) {
        if (taskbar.isSupported(Taskbar.Feature.USER_ATTENTION)) {
            // The JDK takes (enabled, critical): a critical request bounces until the app is activated.
            taskbar.requestUserAttention(true, true)
        }
    }

    /**
     * Runs [call] on the AWT event thread, as the window API expects. A system that cannot do
     * what was asked costs the signal and nothing else.
     */
    private fun onEventThread(call: () -> Unit) {
        EventQueue.invokeLater {
            runCatching(call).onFailure { error ->
                logger.warn(error) { "The system could not show the attention signal" }
            }
        }
    }
}
