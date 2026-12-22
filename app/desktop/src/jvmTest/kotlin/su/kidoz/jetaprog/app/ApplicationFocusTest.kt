package su.kidoz.jetaprog.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ApplicationFocusTest {
    @Test
    fun onlyASettledDepartureFromTheApplicationSavesFiles() =
        runTest {
            var saves = 0
            var focused = true
            val focus = ApplicationFocus(this, { focused }) { saves++ }
            focus.changed(leaving = true)
            advanceUntilIdle()
            assertEquals(0, saves)
            focused = false
            focus.changed(leaving = true)
            focus.changed(leaving = false)
            advanceUntilIdle()
            assertEquals(0, saves)
            focus.changed(leaving = true)
            focus.changed(leaving = true)
            advanceUntilIdle()
            assertEquals(1, saves)
        }
}
