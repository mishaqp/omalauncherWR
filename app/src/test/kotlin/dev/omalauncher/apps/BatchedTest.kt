package dev.omalauncher.apps

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class BatchedTest {
    private val writes = mutableListOf<Map<String, Int>>()
    private var frame = CompletableDeferred<Unit>()

    private suspend fun nextFrame() {
        frame.complete(Unit)
        frame = CompletableDeferred()
        yield()
    }

    @Test fun aFrameThatCompletesInlineDoesNotBlockTheNextBatch() =
        runBlocking {
            val immediate = CoroutineScope(coroutineContext + Dispatchers.Unconfined)
            val batched = Batched<String, Int>(immediate, {}) { writes += it }
            batched.put("a", 1)
            batched.put("b", 2)
            assertEquals(listOf(mapOf("a" to 1), mapOf("b" to 2)), writes)
        }

    @Test fun iconsThatLandTogetherAreWrittenOnce() =
        runBlocking {
            val batched = Batched<String, Int>(this, { frame.await() }) { writes += it }
            batched.put("a", 1)
            yield()
            batched.put("b", 2)
            assertEquals(emptyList<Map<String, Int>>(), writes)
            nextFrame()
            assertEquals(listOf(mapOf("a" to 1, "b" to 2)), writes)
            batched.put("c", 3)
            yield()
            nextFrame()
            assertEquals(listOf(mapOf("a" to 1, "b" to 2), mapOf("c" to 3)), writes)
        }

    @Test fun anUrgentIconTakesTheWaitingOnesWithIt() =
        runBlocking {
            val batched = Batched<String, Int>(this, { frame.await() }) { writes += it }
            batched.put("a", 1)
            yield()
            batched.put("home", 2, now = true)
            assertEquals(listOf(mapOf("a" to 1, "home" to 2)), writes)
            nextFrame()
            assertEquals(1, writes.size)
        }

    @Test fun flushingDeliversWhatWaitsAndNothingTwice() =
        runBlocking {
            val batched = Batched<String, Int>(this, { frame.await() }) { writes += it }
            batched.put("a", 1)
            batched.put("a", 2)
            batched.flush()
            batched.flush()
            nextFrame()
            assertEquals(listOf(mapOf("a" to 2)), writes)
        }
}
