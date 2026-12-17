package dev.omalauncher.eta

import android.content.ComponentName
import dev.omalauncher.DeskGuest
import dev.omalauncher.DeskViewport
import dev.omalauncher.deskSpace
import dev.omalauncher.developmentDesk
import dev.omalauncher.moveWindow
import dev.omalauncher.retainPages
import dev.omalauncher.androidwindow.AndroidTile
import dev.omalauncher.androidwindow.RecentWindow
import dev.omalauncher.widgets.*
import dev.omalauncher.widgets.lang.OwlKind
import org.junit.Assert.*
import org.junit.Test

class EtaDeskTest {
    private val empty = DeskState(
        Screen.MAIN, emptyMap(), emptyList(), emptyList(), emptyMap(), emptyMap(), HyprPresets(),
        emptyMap(), 6 to 8, 6,
    )
    private val meter = DeskWidget(1, null, 123, OwlKind.Widget, 3 to 2, 2 to 1, true)

    @Test fun developmentUsesRealTilesAndPreservesTheSplitAfterRestart() {
        val scene = developmentDesk(HyprLayout.empty(), "developer.android.com", "monitor.owl")
        assertEquals("hv012", scene.docking)
        val restored = HyprLayout.restore(HyprLayout.cache(mapOf(3 to scene))).getValue(3)
        assertEquals(scene, restored)
        val (left, right, bottom) = restored.order
        assertEquals(TileContent.Terminal, restored.spec(left).content)
        assertEquals(TileContent.Web, restored.spec(right).content)
        assertEquals("https://developer.android.com", restored.spec(right).value)
        assertEquals(TileContent.Owl, restored.spec(bottom).content)
        assertEquals("monitor.owl", restored.spec(bottom).value)
        for ((w, h) in listOf(390 to 780, 780 to 390, 1080 to 2120)) {
            val windows = DeskViewport(w, h, 1f, 1f).plan(restored).tiles
            val l = windows.getValue(left)
            val r = windows.getValue(right)
            val b = windows.getValue(bottom)
            assertTrue(l.x + l.width <= r.x)
            assertTrue(maxOf(l.y + l.height, r.y + r.height) <= b.y)
            assertEquals(w, b.width)
        }
    }

    @Test fun developmentWillNotOverwriteExistingWindowsOrInterpretActiveUrls() {
        assertThrows(IllegalArgumentException::class.java) {
            developmentDesk(HyprLayout(), "https://developer.android.com", "meter.owl")
        }
        for (url in listOf("javascript:alert(1)", "file:///etc/hosts", "https://token@host.test")) {
            assertThrows(IllegalArgumentException::class.java) { developmentDesk(HyprLayout.empty(), url, "meter.owl") }
        }
    }

    @Test fun guestTransferRetainsTaskAndModelIdentityAndDoesNotMutateTheSource() {
        val source = requireNotNull(HyprLayout.empty().add(TileSpec(TileContent.Android, "example.notes/.Main")))
        val target = HyprLayout()
        val slot = source.order.single()
        val app = ComponentName("example.notes", "example.notes.Main")
        val owner = AndroidTile(source.id, slot, app, "Notes", RecentWindow(113, app, 12341), 12)
        val index = DeskAddress(source.id, slot)
        val input = empty.copy(desktops = mapOf(1 to source, 2 to target), guests = mapOf(index to DeskGuest(android = owner)))
        val (next, change) = input.moveWindow(1, slot, 2)
        assertEquals(index, change.from)
        assertEquals(target.id, change.to.id)
        assertEquals(1, next.guests.size)
        assertSame(owner, next.guests.getValue(change.to).android)
        assertEquals(113, owner.recent?.taskId)
        assertEquals(source.id, owner.pageId)
        assertSame(owner, input.guests.getValue(index).android)
        assertTrue(next.desktops.getValue(1).order.isEmpty())
        assertEquals(source.spec(slot), next.desktops.getValue(2).spec(change.to.slot))
        assertEquals(listOf(slot), source.order)
        assertThrows(IllegalArgumentException::class.java) { input.moveWindow(1, slot, 1) }
        val busy = input.copy(guests = mapOf(index to DeskGuest(android = owner, returning = true)))
        assertThrows(IllegalArgumentException::class.java) { busy.moveWindow(1, slot, 2) }
    }

    @Test fun newOwlIsTheOnlyChangeAllowedDuringCompilation() {
        val state = empty.copy(desktops = mapOf(2 to HyprLayout()), widgets = mapOf("old.owl" to meter))
        val compiling = state.copy(
            widgets = state.widgets + ("new.owl" to meter),
            cells = mapOf("new.owl" to Cell(0, 0, 3, 2)),
        )
        val pending = setOf("new.owl")
        assertFalse(compiling.matches(state, emptySet()))
        assertTrue(compiling.matches(state, pending))
        assertFalse(compiling.copy(screen = Screen.COVER).matches(state, pending))
        assertFalse(compiling.copy(desktops = mapOf(2 to HyprLayout.empty())).matches(state, pending))
        assertFalse(compiling.copy(widgets = compiling.widgets + ("old.owl" to meter.copy(stamp = 124))).matches(state, pending))
        assertFalse(compiling.copy(cells = compiling.cells + ("old.owl" to Cell(0, 0, 1, 1))).matches(state, pending))
        assertFalse(compiling.copy(grid = 4 to 7).matches(state, pending))
    }

    @Test fun movingLastShortcutOrOwlKeepsOriginalGridAndOrder() {
        val state = empty.copy(widgets = mapOf("meter.owl" to meter.copy(page = 2)))
        val result = state.retainPages(listOf(1, 2))
        assertEquals(listOf(1, 2), result.pages)
        assertFalse(result.desktops.getValue(1).enabled)
        assertTrue(result.desktops.getValue(1).order.isEmpty())
        assertEquals(result, result.retainPages(result.pages))
    }

    @Test fun reservationsRespectMinimalSizeAndRejectCrowding() {
        val occupied = listOf(Cell(0, 0, 2, 2), Cell(2, 0, 1, 1))
        assertEquals(Cell(2, 1, 2, 1), deskSpace(occupied, 4 to 2, 1 to 1, 2 to 1))
        assertEquals(Cell(3, 0, 1, 1), deskSpace(occupied, 4 to 2, 1 to 1))
        assertEquals(Cell(2, 1, 2, 1), deskSpace(occupied, 4 to 2, 3 to 2, 2 to 1))
        assertThrows(IllegalArgumentException::class.java) { deskSpace(occupied, 4 to 2, 2 to 2, 2 to 2) }
        assertThrows(IllegalArgumentException::class.java) { deskSpace(emptyList(), 3 to 4, 2 to 1, 4 to 1) }
    }
}
