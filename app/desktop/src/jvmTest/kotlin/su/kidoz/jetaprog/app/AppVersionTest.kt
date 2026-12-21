package su.kidoz.jetaprog.app

import kotlin.test.Test
import kotlin.test.assertTrue

class AppVersionTest {
    @Test
    fun `build version resource is available to the app`() {
        assertTrue(
            AppVersion.current.matches(Regex("""\d{4}\.\d+\.\d+""")),
            "Unexpected app version: ${AppVersion.current}",
        )
    }
}
