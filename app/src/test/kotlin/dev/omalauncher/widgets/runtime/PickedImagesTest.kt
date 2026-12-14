package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy

class PickedImagesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aPickedPhotoIsFoundByItsValueOnly() {
        val dir = File(tmp.root, "photos.owl")
        val store = PickedImages(dir)
        val src = store.add("webp") { it.write(byteArrayOf(1, 2, 3)) }!!
        assertTrue(src, Regex("picked:[0-9a-f]{16}\\.webp").matches(src))
        assertEquals(3L, store.file(src)!!.length())
        assertNull(store.file(src.removePrefix("picked:")))
        assertNull(store.file("picked:../photos.owl.json"))
        assertNull(store.file("picked:0123456789abcdef.webp"))
        assertNull(store.add("webp") {})
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test fun onlyOldPhotosNoPersistedValueNamesGo() {
        var now = 0L
        val store = PickedImages(tmp.root) { now }
        val kept = store.add("gif") { it.write(1) }!!
        val dropped = store.add("webp") { it.write(1) }!!
        val fresh = store.add("webp") { it.write(1) }!!
        tmp.root.listFiles()!!.forEach { it.setLastModified(1_000_000L) }
        store.file(fresh)!!.setLastModified(1_000_000L + PickedImages.UNKEPT_MS)
        now = 1_000_000L + PickedImages.UNKEPT_MS + 1
        store.sweep(PickedImages.mentioned(listOf(Null, Obj(mapOf("panels" to Lst(listOf(Null, Str(kept))))), Str("hello"))))
        assertNotNull(store.file(kept))
        assertNull(store.file(dropped))
        assertNotNull(store.file(fresh))
        assertFalse(PickedImages.mentioned(listOf(Str("~/pics/a.png"))).isNotEmpty())
    }

    @Test fun stoppingATentativePanelCancelsItsSweepWithoutDelayingOrdinaryWidgets() = runBlocking {
        val services = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services
        val source = tmp.newFile("oml-dock-p2.owl")
        val panelDir = tmp.newFolder("panel")
        val widgetDir = tmp.newFolder("widget")
        fun oldPhoto(dir: File): File {
            val store = PickedImages(dir)
            return store.file(store.add("webp") { it.write(1) }!!)!!.apply { assertTrue(setLastModified(1_000_000L)) }
        }
        val original = oldPhoto(panelDir)
        val unused = oldPhoto(widgetDir)
        val panel = WidgetInstance(
            Compiler.compile("strip {\n meta { owl: 24 }\n Text { text: 1 } }"), services, { error(it) },
            pickedDir = panelDir, panelSource = source to source.lastModified(),
        )
        val widget = WidgetInstance(Compiler.compile("widget {\n Text { text: 1 } }"), services, { error(it) }, pickedDir = widgetDir)
        panel.start(this) { true }
        widget.start(this) { true }
        try {
            withTimeout(5_000) { while (unused.exists()) delay(10) }
        } finally {
            panel.stop()
            widget.stop()
        }
        assertTrue(original.isFile)
    }

    @Test fun aSlowCheckAndARestoredSourceBothProtectOldPanelPhotos() {
        val source = tmp.newFile("oml-combined.owl")
        val candidate = source to source.lastModified()
        val stage = tmp.newFolder(".oml-stage.abc")
        val backup = File(stage, "original").apply { writeText("old strip") }
        val store = PickedImages(tmp.newFolder("picked"))
        val src = store.add("gif") { it.write(1) }!!
        assertTrue(store.file(src)!!.setLastModified(1_000_000L))
        store.sweep(emptySet(), candidate)
        assertNotNull(store.file(src))
        assertTrue(backup.delete())
        assertTrue(source.setLastModified(2_000_000L))
        store.sweep(emptySet(), candidate)
        assertNotNull(store.file(src))
        val restored = source to source.lastModified()
        store.sweep(setOf(src), restored)
        assertNotNull(store.file(src))
        backup.writeText("stale")
        assertTrue(stage.setLastModified(1_000_000L))
        store.sweep(emptySet(), restored)
        assertNull(store.file(src))
    }
}
