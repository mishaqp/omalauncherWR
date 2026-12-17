package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DirectoryWatchesTest {
    @Test fun owlFileStreamCannotDisplaceOrCloseWidgetEngineWatch() {
        val dir = File("/files/widgets")
        val sources = mutableMapOf<File, (Int, String) -> Unit>()
        var starts = 0
        val watches =
            DirectoryWatches { key, post ->
                starts++
                sources[key] = post
                AutoCloseable { sources.remove(key) }
            }
        val events = mutableListOf<String>()
        val reload = watches.observe(dir, 1) { if (it.endsWith(".owl")) events += it }
        val stream = watches.observe(File(dir, "."), 1 or 2) { if (it == "data") events += it }
        val preview = watches.observe(File(dir, ".check"), 1) { events += it }
        assertEquals(2, starts)
        sources.getValue(dir)(1, "one.owl")
        sources.getValue(dir)(2, "one.owl")
        sources.getValue(dir)(2, "data")
        stream.close()
        sources.getValue(dir)(1, "two.owl")
        sources.getValue(dir)(1, "data")
        sources.getValue(File(dir, ".check"))(1, "two.owl.want")
        assertEquals(listOf("one.owl", "data", "two.owl", "two.owl.want"), events)
        reload.close()
        preview.close()
        assertTrue(sources.isEmpty())
        val restarted = watches.observe(dir, 1) { events += it }
        reload.close()
        sources.getValue(dir)(1, "three.owl")
        assertEquals("three.owl", events.last())
        restarted.close()
        assertTrue(sources.isEmpty())
    }
}
