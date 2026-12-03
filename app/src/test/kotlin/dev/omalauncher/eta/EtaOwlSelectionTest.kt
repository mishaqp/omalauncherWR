package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaOwlSelectionTest {
    private val clock = EtaOwlLocation("main", 2, "clock.owl")
    private val calendar = clock.copy(file = "календарь дел.owl")
    private val neighbor = clock.copy(page = 3, file = "neighbor.owl")
    private val files = listOf(clock.file, calendar.file, neighbor.file)

    private fun allowed(user: String, where: EtaOwlLocation = clock, count: Int = 1, active: Int = 2): Boolean {
        val scope = EtaOwlSelection(null)
        scope.usePrompt(user, "main", active)
        return runCatching { scope.requireAccess(where, files, count) }.isSuccess
    }

    @Test fun uniqueWidgetOnCurrentOrUserNamedPageCanBeAddressedInTheExistingChat() {
        assertTrue(allowed("Сделай виджет крупнее"))
        assertTrue(allowed("Увеличь виджет на странице 2", active = 1))
        assertTrue(allowed("на 2-й странице", active = 1))
        assertTrue(allowed("Use page 2", active = 1))
        assertFalse(allowed("на странице 3"))
        assertFalse(allowed("Сделай виджет крупнее", where = neighbor))
        assertFalse(allowed("Страница 2 или страница 3"))
    }

    @Test fun ambiguousAndMixedPagesRequireAnExactFilenameTakenFromUserText() {
        assertFalse(allowed("проверь виджет", count = 2))
        assertTrue(allowed("сделай крупнее «календарь дел.owl»", calendar, count = 3))
        assertFalse(allowed("измени other-clock.owl"))
        assertFalse(allowed("измени clock.owl.bak", count = 2))
        assertFalse(allowed("измени /tmp/clock.owl", count = 2))
        assertFalse(allowed("clock.owl или neighbor.owl", count = 2))
        assertFalse(allowed("измени clock.owl", neighbor))
        assertTrue(allowed("измени clock.owl", active = 3, count = 3))
    }

    @Test fun readsAndWritesRemainBoundToRevisionLocationAndCurrentUserTurn() {
        val scope = EtaOwlSelection(null)
        scope.usePrompt("измени clock.owl", "main", 2)
        val hash = "ab".repeat(32)
        assertThrows(IllegalArgumentException::class.java) { scope.requireRead(clock, hash) }
        scope.recordRead(clock, hash)
        scope.requireRead(clock, hash)
        assertThrows(IllegalArgumentException::class.java) { scope.requireRead(clock.copy(page = 3), hash) }
        assertThrows(IllegalArgumentException::class.java) { scope.requireRead(clock.copy(screen = "cover"), hash) }
        assertThrows(IllegalArgumentException::class.java) { scope.requireRead(clock, "00".repeat(32)) }
        scope.usePrompt("покажи список", "main", 2)
        assertThrows(IllegalArgumentException::class.java) { scope.requireRead(clock, hash) }
    }

    @Test fun physicallySelectedObjectCannotBePromotedToAnotherOrToOwlFromKwgt() {
        for (target in listOf("kwgt:42", neighbor.file)) {
            val scope = EtaOwlSelection(target)
            scope.usePrompt("clock.owl", "main", 2)
            assertThrows(IllegalArgumentException::class.java) { scope.requireAccess(clock, files, 1) }
        }
        EtaOwlSelection(clock.file).requireAccess(clock, files, 3)
    }
}
