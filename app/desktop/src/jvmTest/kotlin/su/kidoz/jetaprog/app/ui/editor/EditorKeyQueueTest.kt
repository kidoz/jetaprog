package su.kidoz.jetaprog.app.ui.editor

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class EditorKeyQueueTest {
    @Test
    fun losingFocusWhileTheWorkerDrainsKeepsNonPasteCommandsInOrder() =
        runBlocking {
            val queue = EditorKeyQueue(this)
            val processed = mutableListOf<Int>()
            val finished = CompletableDeferred<Unit>()
            repeat(2_000) { index ->
                queue.enqueue { processed.add(index) }
                queue.focusLost()
            }
            queue.enqueue { finished.complete(Unit) }
            withTimeout(5_000) { finished.await() }
            assertEquals((0 until 2_000).toList(), processed)
        }

    @Test
    fun focusLossPreservesEarlierCommandsAndDropsTheQueuedPasteAndItsDependents() =
        runBlocking {
            val queue = EditorKeyQueue(this)
            val release = CompletableDeferred<Unit>()
            val processed = mutableListOf<String>()
            val finished = CompletableDeferred<Unit>()
            queue.enqueue {
                release.await()
                processed.add("before")
            }
            queue.enqueue(paste = true) { processed.add("paste") }
            queue.edit { processed.add("dependent") }
            queue.focusLost()
            queue.enqueue {
                processed.add("after")
                finished.complete(Unit)
            }
            release.complete(Unit)
            withTimeout(5_000) { finished.await() }
            assertEquals(listOf("before", "after"), processed)
        }
}
