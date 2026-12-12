package su.kidoz.jetaprog.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectTransitionQueueTest {
    @Test
    fun removingTheRequestingScreenCannotCancelStartupOrOverlapClose() =
        runTest {
            val queue = ProjectTransitionQueue(this)
            val restoring = CompletableDeferred<Unit>()
            val restored = CompletableDeferred<Unit>()
            val operations = mutableListOf<String>()
            val screen =
                launch {
                    queue.run {
                        restoring.complete(Unit)
                        restored.await()
                        operations.add("ready")
                    }
                }
            restoring.await()
            screen.cancelAndJoin()
            val closing = launch { queue.run { operations.add("closed") } }
            restored.complete(Unit)
            closing.join()
            assertEquals(listOf("ready", "closed"), operations)
        }
}
