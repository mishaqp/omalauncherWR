package dev.omalauncher.apps

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IconQueueTest {
    @Test fun recentAppsAndPinnedShortcutsGoFirstInCatalogOrder() = runBlocking {
        val queue = IconQueue(setOf("chat/##friend", "clock/.Main@10", "mail/.Main"))
        val started = mutableListOf<String>()
        for (key in listOf("clock/.Main", "clock/.Main@10", "files/.Main", "mail/.Main", "chat/##friend")) {
            queue.add(key) { started += key }
        }
        queue.load()
        assertEquals(listOf("clock/.Main@10", "mail/.Main", "chat/##friend", "clock/.Main", "files/.Main"), started)
    }

    @Test fun aLargeCatalogKeepsOnlyOneLoadPerWorkerInFlight() = runBlocking {
        val queue = IconQueue(emptySet())
        val finished = mutableListOf<Int>()
        var active = 0
        var peak = 0
        repeat(500) { index ->
            queue.add("app$index/.Main") {
                peak = maxOf(peak, ++active)
                yield()
                active--
                finished += index
            }
        }
        queue.load()
        assertEquals(4, peak)
        assertEquals((0 until 500).toList(), finished.sorted())
    }

    @Test fun cancellingACatalogReloadDropsPendingLoads() = runBlocking {
        val queue = IconQueue(emptySet())
        val started = CompletableDeferred<Unit>()
        var draws = 0
        repeat(100) { index ->
            queue.add("app$index/.Main") {
                draws++
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val loading = launch { queue.load() }
        started.await()
        loading.cancelAndJoin()
        assertTrue(draws in 1..4)
    }
}
