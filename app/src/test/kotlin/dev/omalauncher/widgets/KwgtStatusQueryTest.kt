package dev.omalauncher.widgets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class KwgtStatusQueryTest {
    @Test fun cancellingTheCallerDoesNotWaitForAnUncooperativeProvider() = runBlocking {
        val provider = BlockedCall()
        val signal = CompletableDeferred<Unit>()
        val query = KwgtStatusQuery(10_000L, newSignal = { signal }, cancelSignal = { it.complete(Unit) })
        val request = async { query.read { provider.block() } }
        try {
            withTimeout(3_000L) { provider.entered.await() }
            withTimeout(3_000L) { request.cancelAndJoin() }
            withTimeout(3_000L) { signal.await() }
            assertTrue(request.isCancelled)
            assertFalse(provider.returned.isCompleted)
            assertTrue(runCatching { query.read { error("called the provider again") } }.exceptionOrNull() is KwgtStatusQuery.Busy)
        } finally {
            provider.release.countDown()
        }
        assertEquals("ready", reusable(query))
    }

    @Test fun aBlockedCancellationSignalDoesNotBlockTheCallerOrPermitMoreWorkers() = runBlocking {
        val provider = BlockedCall()
        val signal = BlockedCall()
        val query = KwgtStatusQuery(10_000L, newSignal = { signal }, cancelSignal = { it.block() })
        val request = async { query.read { provider.block() } }
        try {
            withTimeout(3_000L) { provider.entered.await() }
            withTimeout(3_000L) { request.cancelAndJoin() }
            withTimeout(3_000L) { signal.entered.await() }
            provider.release.countDown()
            withTimeout(3_000L) { provider.returned.await() }
            assertTrue(runCatching { query.read { error("called the provider again") } }.exceptionOrNull() is KwgtStatusQuery.Busy)
        } finally {
            provider.release.countDown()
            signal.release.countDown()
        }
        assertEquals("ready", reusable(query))
    }

    @Test fun aNonrespondingProviderTimesOutRatherThanReturningMissingStatus() = runBlocking {
        val provider = BlockedCall()
        val signal = CompletableDeferred<Unit>()
        val query = KwgtStatusQuery(500L, newSignal = { signal }, cancelSignal = { it.complete(Unit) })
        try {
            val result = withTimeout(3_000L) { runCatching { query.read { provider.block() } } }
            assertTrue(result.exceptionOrNull() is KwgtStatusQuery.TimedOut)
            withTimeout(3_000L) { signal.await() }
        } finally {
            provider.release.countDown()
        }
    }

    @Test fun aMissingStatusIsAValidReply() = runBlocking {
        val query = KwgtStatusQuery(3_000L, newSignal = { Unit }, cancelSignal = {})
        assertNull(query.read<String?> { null })
    }

    @Test fun aCancellationExceptionFromTheWorkerKeepsItsCause() = runBlocking {
        val query = KwgtStatusQuery(3_000L, newSignal = { Unit }, cancelSignal = {})
        val cancelled = CancellationException("cancelled query")
        val failure = runCatching { query.read { throw cancelled } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertTrue(generateSequence(failure) { it.cause }.any { it === cancelled })
    }

    private suspend fun reusable(query: KwgtStatusQuery<*>): String? = withTimeout(3_000L) {
        var result: String? = null
        while (result == null) {
            try {
                result = query.read { "ready" }
            } catch (_: KwgtStatusQuery.Busy) {
                delay(10L)
            }
        }
        result
    }

    private class BlockedCall {
        val entered = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)

        fun block() {
            entered.complete(Unit)
            try {
                check(release.await(8, TimeUnit.SECONDS))
            } finally {
                returned.complete(Unit)
            }
        }
    }
}
