package su.kidoz.jetaprog.platform.attention

/**
 * Points the user at the application from outside its window, for when they work in another
 * program and something in JetaProg waits for them.
 */
public interface SystemAttention {
    /**
     * Whether the user is in this application now, one of its windows being the active window:
     * the main window or a dialog of its own. False while another program is in front.
     */
    public fun isAppActive(): Boolean

    /**
     * Asks the system to point the user at the application until they return: the dock icon
     * bounces on macOS and the taskbar button flashes on Windows. A desktop without such a
     * signal stays as it is.
     */
    public fun requestAttention()

    /**
     * Shows [count] on the application's icon where the system offers a place for it, the dock
     * icon on macOS; 0 removes it. Other desktops ignore it.
     */
    public fun setBadgeCount(count: Int)
}
