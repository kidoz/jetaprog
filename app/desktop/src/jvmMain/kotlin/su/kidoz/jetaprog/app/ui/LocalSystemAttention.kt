package su.kidoz.jetaprog.app.ui

import androidx.compose.runtime.staticCompositionLocalOf
import su.kidoz.jetaprog.platform.attention.SystemAttention

/** The system that points the user at JetaProg from outside its window; the application window provides it. */
internal val LocalSystemAttention = staticCompositionLocalOf<SystemAttention> { QuietSystemAttention }

/** Asks for nothing and takes the user as present, as previews and tests need. */
private object QuietSystemAttention : SystemAttention {
    override fun isAppActive(): Boolean = true

    override fun requestAttention() = Unit

    override fun setBadgeCount(count: Int) = Unit
}
