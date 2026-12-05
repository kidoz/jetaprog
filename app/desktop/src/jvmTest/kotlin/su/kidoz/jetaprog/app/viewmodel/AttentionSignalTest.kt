package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.platform.attention.SystemAttention
import kotlin.test.Test
import kotlin.test.assertEquals

/** The decision of when the system is asked for attention, with a scripted desktop and clock. */
class AttentionSignalTest {
    /** A desktop whose active application is the test's to choose. */
    private class Desktop(
        var userIsHere: Boolean,
    ) : SystemAttention {
        var requests = 0

        override fun isAppActive(): Boolean = userIsHere

        override fun requestAttention() {
            requests++
        }

        override fun setBadgeCount(count: Int) = Unit
    }

    @Test
    fun nothingIsAskedWhileTheUserIsInTheApplication() {
        val desktop = Desktop(userIsHere = true)
        val signal = AttentionSignal(desktop, intervalMillis = 5_000, now = { 1_000L })

        signal.news()
        signal.news()

        assertEquals(0, desktop.requests, "the toasts and the badge tell the story in here")
    }

    @Test
    fun newsWhileAwayAsksOncePerInterval() {
        val desktop = Desktop(userIsHere = false)
        var time = 1_000L
        val signal = AttentionSignal(desktop, intervalMillis = 5_000, now = { time })

        signal.news()
        assertEquals(1, desktop.requests)

        // Another session finishes while the icon still shows the first request.
        time = 5_999L
        signal.news()
        assertEquals(1, desktop.requests)

        time = 6_000L
        signal.news()
        assertEquals(2, desktop.requests)
    }

    @Test
    fun comingBackEndsTheAsking() {
        val desktop = Desktop(userIsHere = false)
        var time = 0L
        val signal = AttentionSignal(desktop, intervalMillis = 5_000, now = { time })

        signal.news()
        time = 60_000L
        desktop.userIsHere = true
        signal.news()

        assertEquals(1, desktop.requests)
    }
}
