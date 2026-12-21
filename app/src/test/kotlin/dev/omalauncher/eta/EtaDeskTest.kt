package dev.omalauncher.eta

import dev.omalauncher.widgets.*
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EtaDeskTest {
    private val empty = DeskState(Screen.MAIN, emptyMap(), emptyList(), emptyList(), emptyMap(), emptyMap(), 6 to 8, 6)
    private val meter = DeskWidget(1, null, 123, OwlKind.Widget, 3 to 2, 2 to 1, true)

    @Test fun liveTerminalBlocksUndoWithoutConsumingThePlan() {
        var running = false
        val changes = mutableListOf<Boolean>()
        val commit = EtaDeskCommit({ running }) { reverse -> changes += reverse }
        assertTrue(commit.run(reverse = false))
        running = true
        assertFalse(commit.run(reverse = true))
        assertEquals(listOf(false), changes)
        running = false
        assertTrue(commit.run(reverse = true))
        assertEquals(listOf(false, true), changes)
        assertThrows(IllegalArgumentException::class.java) { commit.run(reverse = true) }
    }

    @Test fun failedUndoCannotRepeatAPartialWrite() {
        var writes = 0
        val commit = EtaDeskCommit({ false }) { reverse ->
            if (reverse) {
                writes++
                error("interrupted write")
            }
        }
        commit.run(reverse = false)
        assertThrows(IllegalStateException::class.java) { commit.run(reverse = true) }
        assertThrows(IllegalArgumentException::class.java) { commit.run(reverse = true) }
        assertEquals(1, writes)
    }

    @Test fun developmentUsesRealOwlComponentsWithinTheStockGrid() {
        val terminal = Compiler.compile(File("src/main/assets/widgets/45-terminal.owl").readText())
        val browser = Compiler.compile(etaDevelopmentBrowser("developer.android.com"))
        val monitor = etaCompileWorkspaceOwl(ETA_MONITOR)
        assertTrue(terminal.terminal)
        assertTrue(browser.browser)
        val programs = listOf(terminal, browser, monitor)
        for (columns in 2..12) for (rows in 3..20) {
            if (columns < 4 && rows < 5) continue
            val cells = developmentDesk(columns to rows)
            assertEquals(columns * rows, cells.sumOf { it.w * it.h })
            for ((i, cell) in cells.withIndex()) {
                val (minW, minH) = programs[i].minSize
                assertTrue(cell.w >= minW && cell.h >= minH)
                assertTrue(cell.right <= columns && cell.bottom <= rows)
                assertTrue(cells.take(i).none { it.overlaps(cell) })
            }
            assertEquals(columns, cells.last().w)
            if (columns >= 4) assertEquals(cells.first().right, cells[1].x)
        }
        for (size in listOf(1 to 5, 3 to 4, 6 to 2)) {
            assertThrows(IllegalArgumentException::class.java) { developmentDesk(size) }
        }
    }

    @Test fun developmentCannotInjectOwlCodeOrLoadTheBrowserDuringPreview() {
        val address = "https://developer.android.com/build?lang=ru#top"
        assertEquals(address, etaDevelopmentUrl(address.removePrefix("https://")))
        val source = etaDevelopmentBrowser(address)
        assertTrue(source.contains("state opened = false"))
        assertTrue(source.contains("onTap: opened = true"))
        assertThrows(IllegalArgumentException::class.java) { etaCompileWorkspaceOwl(source) }
        val invalid = listOf("javascript:alert(1)", "file:///etc/hosts", "http://host.test", "https://token@host.test",
            "https://host.test/\${secret}", "https://host.test/\"", "https://host.test:65536/", "https://host.test/\n")
        for (url in invalid) assertThrows(url, IllegalArgumentException::class.java) { etaDevelopmentBrowser(url) }
    }

    @Test fun explicitCoordinatesAreWholeCellsAndRequireAllFourFields() {
        val action = JSONObject("""{"x":0,"y":1,"w":4,"h":3}""")
        assertNull(deskPosition(JSONObject(), 4 to 4))
        assertEquals(Cell(0, 1, 4, 3), deskPosition(action, 4 to 4))
        for (key in listOf("x", "y", "w", "h")) {
            for (invalid in listOf(-1, .4, 5, "1", null)) {
                val copy = JSONObject(action.toString()).put(key, invalid)
                assertThrows(IllegalArgumentException::class.java) { deskPosition(copy, 4 to 4) }
            }
        }
        assertThrows(IllegalArgumentException::class.java) { deskPosition(action.put("x", 1), 4 to 4) }
    }

    @Test fun newOwlIsTheOnlyChangeAllowedDuringCompilation() {
        val state = empty.copy(pageIds = mapOf(2 to "page-2"), widgets = mapOf("old.owl" to meter))
        val compiling = state.copy(
            widgets = state.widgets + ("new.owl" to meter),
            cells = mapOf("new.owl" to Cell(0, 0, 3, 2)),
        )
        val pending = setOf("new.owl")
        assertFalse(compiling.matches(state, emptySet()))
        assertTrue(compiling.matches(state, pending))
        assertFalse(compiling.copy(screen = Screen.COVER).matches(state, pending))
        assertFalse(compiling.copy(pageIds = mapOf(2 to "replacement")).matches(state, pending))
        assertFalse(compiling.copy(widgets = compiling.widgets + ("old.owl" to meter.copy(stamp = 124))).matches(state, pending))
        assertFalse(compiling.copy(cells = compiling.cells + ("old.owl" to Cell(0, 0, 1, 1))).matches(state, pending))
        assertFalse(compiling.copy(grid = 4 to 7).matches(state, pending))
    }

    @Test fun movingLastShortcutOrOwlKeepsOriginalGridAndOrder() {
        val state = empty.copy(widgets = mapOf("meter.owl" to meter.copy(page = 2)))
        val result = state.retainPages(listOf(1, 2))
        assertEquals(listOf(1, 2), result.pages)
        assertTrue(result.pageIds.getValue(1).isNotBlank())
        assertFalse(result.pageIds.containsKey(2))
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
