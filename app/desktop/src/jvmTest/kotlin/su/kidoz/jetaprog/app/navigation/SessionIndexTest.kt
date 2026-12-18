package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionIndexTest {
    @Test
    fun changesOnlyTouchRequestedFilesUntilTheFirstWorkspaceQuery() =
        runTest {
            var walks = 0
            val updates = mutableListOf<String>()
            val index = SessionIndex(backgroundScope, { walks++ }, { updates.add(it) })
            index.changed("Unseen.java")
            index.prepare("Open.java")
            index.prepare("Open.java")
            index.changed("Open.java")
            assertEquals(listOf("Open.java", "Open.java"), updates)
            assertFalse(index.started)
            index.prepare(null)
            index.changed("Unseen.java")
            index.prepare(null)
            assertEquals(1, walks)
            assertEquals("Unseen.java", updates.last())
        }

    @Test
    fun cancellingASearchDoesNotCancelTheSharedWalkOrLoseAConcurrentEdit() =
        runTest {
            val scanning = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var walks = 0
            val updates = mutableListOf<String>()
            val index =
                SessionIndex(
                    backgroundScope,
                    scan = {
                        walks++
                        scanning.complete(Unit)
                        finish.await()
                    },
                    update = { updates.add(it) },
                )
            val first = async { index.prepare(null) }
            scanning.await()
            first.cancelAndJoin()
            val second = async { index.prepare(null) }
            val change = async { index.changed("Updated.kt") }
            assertTrue(updates.isEmpty())
            finish.complete(Unit)
            second.await()
            change.await()
            assertEquals(1, walks)
            assertEquals(listOf("Updated.kt"), updates)
        }
}
