package su.kidoz.jetaprog.app

import kotlin.test.Test
import kotlin.test.assertTrue

class AppVersionTest {
    @Test
    fun `build version resource uses a two-digit year, unpadded month and positive build number`() {
        assertTrue(
            AppVersion.current.matches(Regex("""\d{2}\.([1-9]|1[0-2])\.[1-9]\d*""")),
            "Unexpected app version: ${AppVersion.current}",
        )
    }
}
