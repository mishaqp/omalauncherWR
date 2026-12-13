package dev.omalauncher.apps

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutLoadsTest {
    @Test fun changesDuringStartupWaitForTheCatalogAndOnlyRefreshOncePerProfile() = runBlocking {
        val published = mutableListOf<String>()
        coroutineScope {
            val loads = ShortcutLoads<Pair<String, Int>>(this)
            val finishCatalog = CompletableDeferred<Unit>()
            val catalog = launch {
                finishCatalog.await()
                published += "catalog"
            }
            loads.refresh("chat" to 0, catalog) { published += "old" }
            loads.refresh("chat" to 10, catalog) { published += "work" }
            yield()
            loads.refresh("chat" to 0, catalog) { published += "personal" }
            yield()
            assertTrue(published.isEmpty())
            finishCatalog.complete(Unit)
        }
        assertEquals("catalog", published.first())
        assertEquals(listOf("personal", "work"), published.drop(1).sorted())
    }

    @Test fun aNewerRefreshCancelsBothInFlightAndQueuedIcons() = runBlocking {
        val published = mutableListOf<String>()
        coroutineScope {
            val loads = ShortcutLoads<String>(this)
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            loads.refresh("chat", null) {
                val queue = IconQueue(emptySet())
                repeat(10) { index ->
                    queue.add("chat/##$index") {
                        started.complete(Unit)
                        finish.await()
                        published += "old"
                    }
                }
                queue.load()
            }
            started.await()
            loads.refresh("chat", null) { published += "new" }
            yield()
            finish.complete(Unit)
        }
        assertEquals(listOf("new"), published)
    }

    @Test fun unpinningDuringTheFirstQueryStillFindsItsPendingRefresh() = runBlocking {
        val loads = ShortcutLoads<String>(this)
        val finish = CompletableDeferred<Unit>()
        loads.refresh("chat", null) { finish.await() }
        yield()
        loads.refresh("chat", null) { finish.await() }
        yield()
        assertTrue("chat" in loads)
        finish.complete(Unit)
        yield()
        assertFalse("chat" in loads)
    }

    @Test fun aFullReloadDiscardsEarlierShortcutQueries() = runBlocking {
        val published = mutableListOf<String>()
        coroutineScope {
            val loads = ShortcutLoads<String>(this)
            val finish = CompletableDeferred<Unit>()
            for (pkg in listOf("chat", "mail")) {
                loads.refresh(pkg, null) {
                    finish.await()
                    published += pkg
                }
            }
            yield()
            loads.cancelAll()
            published += "catalog"
            finish.complete(Unit)
        }
        assertEquals(listOf("catalog"), published)
    }
}
