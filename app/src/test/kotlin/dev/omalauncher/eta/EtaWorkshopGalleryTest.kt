package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopGalleryTest {
    private val game = EtaWorkshopState(EtaWorkshopProject("one", EtaWorkshopKind.Game, title = "Orbit"))
    private val app = EtaWorkshopState(EtaWorkshopProject("two", EtaWorkshopKind.Program, title = "Orbit notes"))
    private val widget = EtaWorkshopState(EtaWorkshopProject("three", EtaWorkshopKind.Widget, title = "Мой заряд"))
    private val states = listOf(game, app, widget)

    @Test fun continueUsesActiveWorkThenRecencyAndNeverDuplicatesACard() {
        val active = widget.copy(stage = EtaWorkshopStage.Repairing)
        val rows = etaWorkshopGalleryRows(listOf(game, app, active), null, "")
        assertEquals(active, rows.resume)
        assertEquals(listOf(game, app), rows.projects)
        assertEquals(EtaWorkshopGalleryRows(game, listOf(app, widget)), etaWorkshopGalleryRows(states, null, "   "))
        assertEquals(EtaWorkshopGalleryRows(null, emptyList()), etaWorkshopGalleryRows(emptyList(), null, ""))
    }

    @Test fun queryAndKindApplyTogetherToEveryProjectIncludingContinue() {
        val rows = etaWorkshopGalleryRows(states, null, "  orBIT ")
        assertNull(rows.resume)
        assertEquals(listOf(game, app), rows.projects)
        assertEquals(listOf(game), etaWorkshopGalleryRows(states, EtaWorkshopKind.Game, "orbit").projects)
        assertEquals(listOf(widget), etaWorkshopGalleryRows(states, EtaWorkshopKind.Widget, "").projects)
        assertEquals(listOf(widget), etaWorkshopGalleryRows(states, null, "МОЙ\n заряд").projects)
        assertEquals(emptyList<EtaWorkshopState>(), etaWorkshopGalleryRows(states, EtaWorkshopKind.Program, "заряд").projects)
    }

    @Test fun unnamedProjectsMatchTheirDisplayedRequestButNeverHiddenSourceOrDraftText() {
        val unnamed = EtaWorkshopState(EtaWorkshopProject("id", EtaWorkshopKind.Program,
            source = "hidden source", messages = listOf(EtaWorkshopMessage(EtaWorkshopMessageKind.User, "My timer"))),
            draft = "hidden draft")
        assertEquals(listOf(unnamed), etaWorkshopGalleryRows(listOf(unnamed), null, "timer").projects)
        assertTrue(etaWorkshopGalleryRows(listOf(unnamed), null, "hidden").projects.isEmpty())
    }

    private val store = mutableMapOf<String, ByteArray>()
    private val cache = EtaWorkshopGalleryCache(object : EtaPrivateFiles {
        override fun read(name: String, maxBytes: Int) = store[name]?.takeIf { it.size <= maxBytes }
        override fun write(name: String, bytes: ByteArray) { store[name] = bytes }
        override fun delete(name: String) { store.remove(name) }
        override fun names() = store.keys.toList()
        override fun <T> locked(action: () -> T) = action()
    })

    @Test fun thumbnailIsBoundToOneProjectAndSourceAndReplacedOnRevision() {
        val first = widget.project.copy(source = "first")
        val revised = first.copy(source = "second")
        cache.write(first, byteArrayOf(1))
        assertArrayEquals(byteArrayOf(1), cache.read(first.copy(title = "renamed")))
        assertNull(cache.read(first.copy(id = "another")))
        assertNull(cache.read(first.copy(kind = EtaWorkshopKind.Game)))
        assertNull(cache.read(revised))
        cache.write(revised, byteArrayOf(2))
        assertEquals(1, store.size)
        assertArrayEquals(byteArrayOf(2), cache.read(revised))
        assertNull(cache.read(first))
    }

    @Test fun blankProjectsAndInvalidThumbnailsFallBackToKindIcons() {
        cache.write(widget.project, byteArrayOf(1))
        val row = widget.project.copy(source = "source")
        cache.write(row, byteArrayOf())
        cache.write(row, ByteArray(1024 * 1024))
        assertTrue(store.isEmpty())
        cache.write(row, byteArrayOf(1))
        store[store.keys.single()] = byteArrayOf(2)
        assertNull(cache.read(row))
    }
}
