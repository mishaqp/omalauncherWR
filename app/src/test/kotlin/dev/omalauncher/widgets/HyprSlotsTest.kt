package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import org.junit.Assert.*
import org.junit.Test

class HyprSlotsTest {
    private val page = HyprLayout.empty().copy(id = "desk")
    private val terminal = TileSpec(TileContent.Terminal)

    @Test fun emptySurvivesCacheAndLegacyPagesRetainAllThreeWindows() {
        assertTrue(page.order.isEmpty())
        assertNull(page.focus)
        assertEquals(page, HyprLayout.restore(HyprLayout.cache(mapOf(1 to page))).getValue(1))
        val legacy = HyprLayout.decode(mapOf("id" to "one"))
        assertEquals(listOf(HyprWindow.Terminal, HyprWindow.Files, HyprWindow.Music), legacy.order)
        assertEquals("one", legacy.sessionKey(HyprWindow.Terminal))
        assertEquals("one", legacy.sessionKey(HyprWindow.Files))
        assertNotEquals(legacy.spec(HyprWindow.Files).uid, legacy.spec(HyprWindow.Terminal).uid)
    }

    @Test fun sixIndependentInstancesKeepTheirContentDuringSwapAndDeletion() {
        val full = (1..6).fold(page) { scene, _ -> scene.add(TileSpec(TileContent.Terminal))!! }
        assertEquals(6, full.order.distinct().size)
        assertEquals(6, full.order.map(full::sessionKey).distinct().size)
        assertNull(full.add(terminal))
        val a = full.order.first()
        val b = full.order.last()
        val moved = full.swap(a, b).hide(b).toggle(a)
        assertEquals(full.spec(a), moved.spec(a))
        assertEquals(b, moved.order.first())
        assertNull(moved.add(terminal))
        val removed = moved.remove(a)
        assertNull(removed.zoom)
        assertTrue(removed.focus in removed.visible)
        assertEquals(removed, removed.show(a))
        assertEquals(removed, removed.toggle(a))
        assertEquals(removed, removed.swap(a, b))
        val reused = removed.add(terminal)!!
        assertEquals(a, reused.focus)
        assertNotEquals(full.sessionKey(a), reused.sessionKey(a))
        assertEquals(reused, HyprLayout.decode(reused.encode()))
    }

    @Test fun customSlotsAndShortcutsRoundTripThroughTheHomeFile() {
        val web = TileSpec(TileContent.Web, "https://example.org/?q=тест", TileClose.Remove, FloatRect(.2f, .1f, .45f, .8f))
        val scene = page.add(terminal)!!.add(web)!!.add(TileSpec(TileContent.Files))!!.copy(
            splits = listOf(.3f, .4f, .7f),
            icons = listOf(DeskIcon("dev.one/.Main", .84f, .7f)),
            dock = true,
            dockApps = listOf("dev.one/.Main", "dev.another/.App"),
            barVisible = false,
        )
        val home = HomeLayout(6, listOf(TilePage(emptyList(), scene)))
        val restored = HomeFile.decode(Toml.parse(Toml.write(HomeFile.encode(emptyMap(), home))), 6)
        assertTrue(restored.problems.toString(), restored.problems.isEmpty())
        assertEquals(home, restored.layout)
    }

    @Test fun movingKeepsIdentityWithoutDuplicatingOrLosingATile() {
        val old = HyprLayout("old")
        val target = page.add(terminal)!!
        val (left, right) = old.transfer(HyprWindow.Terminal, target)!!
        assertEquals(2, left.order.size)
        assertEquals(2, right.order.size)
        assertEquals(old.sessionKey(HyprWindow.Terminal), right.sessionKey(right.focus!!))
        assertEquals(terminal, right.spec(HyprWindow.Terminal))
        assertNull(old.transfer(HyprWindow.Terminal, old))
        assertNull(left.transfer(HyprWindow.Terminal, target))
        val full = (1..6).fold(page) { scene, _ -> scene.add(TileSpec(TileContent.Music))!! }
        assertNull(old.transfer(HyprWindow.Music, full))
        val moved = HyprLayout.restore(HyprLayout.cache(mapOf(1 to left, 2 to right)))
        assertEquals(right, moved[2])
    }

    @Test fun copiedPagesAndImportedCollisionsCannotShareSessions() {
        val one = page.add(terminal)!!
        val two = one.copy(id = "other")
        val home = HomeLayout(6, listOf(one, one, two).map { TilePage(emptyList(), it) })
        val decoded = HomeFile.decode(HomeFile.encode(emptyMap(), home), 6).layout.pages.map { (it as TilePage).hyprland!! }
        assertEquals(3, decoded.map { it.id }.distinct().size)
        assertEquals(3, decoded.map { it.sessionKey(it.focus!!) }.distinct().size)
    }

    @Test fun copiedScreensHaveDifferentPageAndSessionKeys() {
        val original = page.add(terminal)!!
        val layout = HomeLayout(6, listOf(TilePage(emptyList(), original)))
        val screens = mapOf(Screen.UNFOLDED to layout, Screen.COVER to layout)
        val decoded = HomeFile.decode(Toml.parse(Toml.write(HomeFile.encode(emptyMap(), layout, screens))), 6)
        val pages = decoded.screens.values.map { (it.pages.single() as TilePage).hyprland!! }
        assertEquals(3, pages.map { it.id }.distinct().size)
        assertEquals(3, pages.map { it.sessionKey(it.focus!!) }.distinct().size)
        val reader = HyprPages()
        val cached = HyprLayout.cache(mapOf(1 to original))
        assertEquals(original, reader.restore(cached).getValue(1))
        val cover = reader.restore(cached).getValue(1)
        assertNotEquals(original.id, cover.id)
        assertNotEquals(original.spec(original.focus!!).uid, cover.spec(cover.focus!!).uid)
    }

    @Test fun legacySessionKeysRemainStableAtTheMaximumPageIdLength() {
        val source = HyprLayout("a".repeat(80))
        val moved = source.transfer(HyprWindow.Terminal, page)!!.second
        assertEquals(source.id, moved.sessionKey(moved.focus!!))
        assertEquals(moved, HyprLayout.decode(moved.encode()))
    }

    @Test fun arrangementsKeepExistingSessionsAndNeverReviveRemovedOnes() {
        val web = TileSpec(TileContent.Web, "https://example.org/", floating = FloatRect(.2f, .1f, .6f, .7f))
        val old = page.add(web)!!.add(terminal)!!
        val preset = HyprArrangement.from(old)
        val stored = HyprPresets(layouts = mapOf("a" to preset))
        val raw = stored.encode()
        assertFalse(raw.contains(web.value))
        assertFalse(raw.contains(terminal.uid))
        assertEquals(stored, HyprPresets.decode(raw))
        assertEquals(old, preset.apply(old))
        assertEquals(page, preset.apply(page))
        val target = old.remove(old.focus!!).add(TileSpec(TileContent.Music))!!
        assertEquals(target.order.toSet(), preset.apply(target).order.toSet())
        assertEquals(target.order.map(target::sessionKey).toSet(), preset.apply(target).order.map(preset.apply(target)::sessionKey).toSet())
    }

    @Test fun restoringAFormerlyFloatingLegacyWindowLeavesNoPhantomOverrides() {
        val scene = HyprLayout("old")
        val key = HyprWindow.Terminal
        val old = scene.spec(key)
        val moved = scene.edit(key, old.copy(floating = FloatRect(.1f, .1f, .63f, .44f)))
        val reloaded = HyprLayout.decode(moved.encode())
        assertEquals(moved, reloaded)
        assertEquals(scene, reloaded.edit(key, old))
        assertEquals(scene, HyprArrangement.from(scene).apply(reloaded))
    }

    @Test fun malformedSlotMetadataCannotAliasTerminalsOrReviveAnAbsentFocus() {
        val broken = mapOf(
            "order" to listOf("Terminal", "Extra1", "Files"),
            "focus" to "Music", "zoom" to "Music", "hidden" to listOf("Music"),
            "contents" to mapOf(
                "Terminal" to mapOf("uid" to "shared", "content" to "Terminal"),
                "Extra1" to mapOf("uid" to "shared", "content" to "Terminal"),
                "Files" to mapOf("uid" to "../unsafe", "content" to "Folder"),
            ),
            "splits" to listOf(Double.NaN, .135, -.19, .5),
            "dock-apps" to listOf("", "a", "b", "c", "a", "d", "e", "f", "g"),
        )
        val scene = HyprLayout.decode(broken)
        assertEquals(HyprWindow.Terminal, scene.focus)
        assertNull(scene.zoom)
        assertTrue(scene.hidden.isEmpty())
        assertEquals(3, scene.order.map(scene::sessionKey).distinct().size)
        assertFalse(scene.spec(HyprWindow.Files).uid.contains('/'))
        assertEquals(listOf(.5f, .135f, .5f), scene.splits)
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), scene.dockApps)
        assertEquals(scene, HyprLayout.decode(scene.encode()))
    }

    @Test fun clampsInvalidGeometryAndRejectsDuplicateIcons() {
        val rect = FloatRect(-.2f, Float.POSITIVE_INFINITY, .01f, 3f).bounded()
        assertTrue(rect.x in 0f..1f - rect.width)
        assertTrue(rect.y in 0f..1f - rect.height)
        assertTrue(rect.width in .1f..1f && rect.height in .1f..1f)
        val icons = (1..32).flatMap { listOf(DeskIcon("p$it/.Main", -1f, 2f), DeskIcon("p$it/.Main", 0f, .4f)) }
        val restored = HyprLayout.decode(page.copy(icons = icons).encode())
        assertEquals(24, restored.icons.size)
        assertEquals(24, restored.icons.map { it.component }.distinct().size)
        assertTrue(restored.icons.all { it.x in 0f..1f && it.y in 0f..1f })
    }
}
