package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaOwlSelectionTest {
    private val clock = EtaOwlLocation("main", 2, "clock.owl")
    private val calendar = clock.copy(file = "календарь дел.owl")
    private val neighbor = clock.copy(page = 3, file = "neighbor.owl")
    private val clockChoice = EtaOwlCandidate(clock, "Codex Remote")
    private val calendarChoice = EtaOwlCandidate(calendar, "Календарь дел")
    private val neighborChoice = EtaOwlCandidate(neighbor, "Соседняя панель")
    private val single = listOf(clockChoice, neighborChoice)
    private val multiple = listOf(clockChoice, calendarChoice, neighborChoice)

    private fun allowed(user: String, where: EtaOwlLocation = clock, available: List<EtaOwlCandidate> = single, active: Int = 2): Boolean {
        val scope = EtaOwlSelection(null)
        scope.usePrompt(user, "main", active)
        return runCatching { scope.requireAccess(where, available) }.isSuccess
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

    @Test fun soleOwlOnMixedPageCanBeRestyledFromTheOriginalChat() {
        val android = EtaOwlCandidate(clock.copy(file = "kwgt:149"), "Будильник 18:00")
        val mixed = single + android
        assertTrue(allowed("сделай из экрана что-то реальное годное", available = mixed))
        assertTrue(allowed("переоформи Codex Remote на странице 2", available = mixed, active = 1))
        assertTrue(allowed("переоформи .owl на странице 2", available = mixed))
        assertFalse(allowed("замени будильник", where = android.location, available = mixed))
        assertFalse(allowed("сделай из экрана что-то реальное годное", where = neighbor, available = mixed))
    }

    @Test fun multipleOwlWidgetsCanBeSelectedByTheirVisibleTitle() {
        assertFalse(allowed("проверь виджет", available = multiple))
        assertTrue(allowed("сделай крупнее «КАЛЕНДАРЬ  ДЕЛ»", calendar, available = multiple))
        assertTrue(allowed("переоформи Codex Remote", available = multiple))
        assertFalse(allowed("переоформи Codex Remote", where = calendar, available = multiple))
        assertFalse(allowed("переоформи Соседняя панель", available = multiple))
        assertFalse(allowed("переоформи Codex Remote", available = listOf(clockChoice, calendarChoice.copy(title = clockChoice.title))))
        assertTrue(allowed("сделай экран аккуратнее", available = listOf(clockChoice, calendarChoice.copy(automatic = false))))
    }

    @Test fun anExplicitWholePageRedesignCoversEachVisibleOwlOnTheActivePage() {
        for (request in listOf(
            "Максимально кастомизируй этот экран", "Переделай всю страницу!",
            "Измени все виджеты на этой странице", "Настрой этот рабочий стол целиком",
            "Пожалуйста, переоформи текущую страницу под обои.",
            "Redesign this home screen", "Restyle all OWL widgets on this page",
        )) {
            assertTrue(request, allowed(request, clock, multiple))
            assertTrue(request, allowed(request, calendar, multiple))
            assertFalse(request, allowed(request, neighbor, multiple))
            assertFalse(request, allowed(request, clock, multiple, active = 3))
            val covered = listOf(clockChoice, calendarChoice.copy(automatic = false))
            assertFalse(request, allowed(request, calendar, covered))
        }
    }

    @Test fun questionsProposalsAndPartialOrNegativeInstructionsCannotExpandOwlSelection() {
        for (request in listOf(
            "Как переделать всю страницу?", "Не переделай всю страницу", "Переделай всю страницу?",
            "Переделай всю страницу, но виджеты не трогай", "Кастомизируй только часы на этом экране",
            "Измени виджет на этой странице", "Покажи как переделать весь экран",
            "Переоформи этот экран блокировки", "Переделай всю страницу 3",
            "Redesign this home screen in a preview only", "Redesign this home screen except for the widgets",
            "Redesign this home screen or page 3", "Could you redesign this home screen?",
        )) {
            assertFalse(request, allowed(request, clock, multiple))
            assertFalse(request, allowed(request, calendar, multiple))
        }
    }

    @Test fun aPageRedesignKeepsWidgetPinsAndRequiresEachReadInThisTurn() {
        val request = "Переделай всю страницу"
        val pinned = EtaOwlSelection(clock.file)
        pinned.usePrompt(request, "main", 2)
        assertThrows(IllegalArgumentException::class.java) { pinned.requireAccess(calendar, multiple) }
        val scope = EtaOwlSelection(null)
        scope.usePrompt(request, "main", 2)
        val hash = "ab".repeat(32)
        scope.recordRead(clock, hash)
        assertThrows(IllegalArgumentException::class.java) { scope.requireRead(calendar, hash) }
        scope.recordRead(calendar, hash)
        scope.requireRead(clock, hash)
        scope.requireRead(calendar, hash)
        scope.usePrompt("Покажи виджеты", "main", 2)
        assertThrows(IllegalArgumentException::class.java) { scope.requireRead(calendar, hash) }
        assertThrows(IllegalArgumentException::class.java) { scope.requireAccess(calendar, multiple) }
    }

    @Test fun anExplicitLegacyBasenameCannotChooseAnotherFile() {
        assertTrue(allowed("сделай крупнее «календарь дел.owl»", calendar, available = multiple))
        assertFalse(allowed("измени other-clock.owl"))
        assertFalse(allowed("измени clock.owl.bak", available = multiple))
        assertFalse(allowed("измени /tmp/clock.owl", available = multiple))
        assertFalse(allowed("clock.owl или neighbor.owl", available = multiple))
        assertFalse(allowed("измени clock.owl", neighbor))
        assertTrue(allowed("измени clock.owl", active = 3, available = multiple))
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
            assertThrows(IllegalArgumentException::class.java) { scope.requireAccess(clock, multiple) }
        }
        EtaOwlSelection(clock.file).requireAccess(clock, multiple)
    }
}
