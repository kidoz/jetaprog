package su.kidoz.jetaprog.platform.attention

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.Window

/**
 * The taskbar signal of Windows, through the native library. The JDK's own taskbar API only
 * flashes a window once here; this keeps the button flashing until the user returns.
 */
internal object WindowsAttention {
    /** Flashes the taskbar button of [window] until the user brings the window to the front. */
    fun flash(window: Window) {
        WinUser.FLASHWINFO().apply {
            cbSize = size()
            hWnd = WinDef.HWND(Native.getWindowPointer(window))
            dwFlags = WinUser.FLASHW_ALL or WinUser.FLASHW_TIMERNOFG
            User32.INSTANCE.FlashWindowEx(this)
        }
    }
}
