package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class EtaApiModelCacheTest {
    private val custom = EtaProviderId.CUSTOM
    private val host = "https://models.example/team/v1"

    @Test fun revisitingAProviderReusesOnlyItsOwnRecentCatalogue() = runBlocking {
        var time = 0L
        var requests = 0
        val cache = EtaApiModelCache({ time }) { _, _, _ -> listOf("model-${++requests}") }
        assertEquals(listOf("model-1"), cache.load(custom, host, "token"))
        assertEquals(listOf("model-1"), cache.load(custom, "$host/", "token"))
        assertEquals(listOf("model-2"), cache.load(custom, "$host/other", "token"))
        assertEquals(listOf("model-3"), cache.load(custom, host, "rotated"))
        assertEquals(listOf("model-4"), cache.load(custom, host, ""))
        assertEquals(listOf("model-1"), cache.load(custom, host, "token"))
        assertEquals(listOf("model-5"), cache.load(custom, host, "token", refresh = true))
        time += 180_000
        assertEquals(listOf("model-6"), cache.load(custom, host, "token"))
        assertEquals(6, requests)
    }

    @Test fun builtInAndCustomProfilesDoNotShareResultsEvenAtTheSameUrl() = runBlocking {
        var calls = 0
        val cache = EtaApiModelCache { _, _, _ -> listOf("model-${++calls}") }
        val api = EtaProviderId.OPENAI
        cache.load(api, null, "key")
        cache.load(custom, etaApiBase(api, null), "key")
        assertEquals(2, calls)
    }

    @Test fun failedRefreshDropsTheOldListAndEmptyResultsAreRetried() = runBlocking {
        var calls = 0
        val cache = EtaApiModelCache { _, _, _ ->
            when (++calls) {
                1 -> listOf("old")
                2 -> throw EtaHttpException(403)
                3 -> emptyList()
                else -> listOf("new")
            }
        }
        assertEquals(listOf("old"), cache.load(custom, host, "key"))
        val failed = runCatching { cache.load(custom, host, "key", refresh = true) }.exceptionOrNull()
        assertEquals(403, (failed as EtaHttpException).status)
        assertTrue(cache.load(custom, host, "key").isEmpty())
        assertEquals(listOf("new"), cache.load(custom, host, "key"))
    }

    @Test fun abandonedRequestsCannotReplaceANewerSelection() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val cache = EtaApiModelCache { _, _, _ ->
            if (++calls == 1) {
                withContext(NonCancellable) { gate.await() }
                listOf("old")
            } else listOf("new")
        }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { cache.load(custom, host, "") }
        first.cancel()
        assertEquals(listOf("new"), cache.load(custom, host, ""))
        gate.complete(Unit)
        first.cancelAndJoin()
        assertEquals(listOf("new"), cache.load(custom, host, ""))
        assertEquals(2, calls)
    }

    @Test fun largeListsRemainUsableWithoutKeepingThemInMemoryAfterClosing() = runBlocking {
        val all = List(3000) { "model-$it" }
        var calls = 0
        val cache = EtaApiModelCache { _, _, _ -> calls++; all }
        repeat(2) { assertEquals(all, cache.load(custom, host, "")) }
        assertEquals(2, calls)
    }
}
