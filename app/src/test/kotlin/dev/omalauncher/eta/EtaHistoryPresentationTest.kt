package dev.omalauncher.eta

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaHistoryPresentationTest {
    private val id = "11111111-2222-4333-8444-555555555555"

    @Test fun historyUsesLocalCalendarDaysRegardlessOfDaylightSavingsAndPreservesUnknownDates() {
        val today = LocalDate.of(2026, 3, 30)
        val zone = ZoneId.of("Europe/Paris")
        val chat = EtaConversationSummary(id, "Time", "Hello")
        fun bucket(days: Long): EtaHistoryGroup {
            val date = today.minusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()
            return etaHistoryGroup(chat.copy(updatedAt = date), today, zone)
        }
        assertEquals(EtaHistoryGroup.Today, bucket(0))
        assertEquals(EtaHistoryGroup.Yesterday, bucket(1))
        assertEquals(EtaHistoryGroup.Week, bucket(2))
        assertEquals(EtaHistoryGroup.Week, bucket(6))
        assertEquals(EtaHistoryGroup.Earlier, bucket(7))
        assertEquals(EtaHistoryGroup.Undated, bucket(-1))
        assertEquals(EtaHistoryGroup.Pinned, etaHistoryGroup(chat.copy(pinned = true), today, zone))
        assertEquals(EtaHistoryGroup.Drafts, etaHistoryGroup(chat.copy(title = ""), today, zone))
        assertEquals(EtaHistoryGroup.Undated, etaHistoryGroup(chat, today, zone))
    }

    @Test fun summariesDropMarkupKeepPathsAndDoNotRequestGeneratedTitles() {
        val markdown = "## **Сборка**\n- [x] [Готово](https://example.org)\n> `app_src/icon.png`"
        assertEquals("Сборка Готово app_src/icon.png", etaHistoryPlainText(markdown))
        assertEquals("Агент настроен", etaHistoryShortTitle("**Агент настроен**. Подробный результат"))
        assertTrue(etaHistoryShortTitle("Сделай ".repeat(20)).length <= 56)
        assertEquals("Агент проекта", etaHistoryNameInput("  Агент  \n\t проекта\u202e   "))
    }

    @Test fun renamingIsLocalPreservesRevisionAndSurvivesNewMessagesAndReopen() {
        val files = mutableMapOf<String, String>()
        fun open() = EtaConversationArchive("history.bin", { key, _ -> files[key] },
            { key, value -> files[key] = value }, { files.remove(it) })
        val rows = listOf(EtaMessage("user", "Original"))
        val revision = open().save(id, null, rows).revision
        val archive = open()
        val initial = archive.datedConversations { 1234L }.single()
        assertFalse(initial.renamed)
        assertEquals(1234L, initial.updatedAt)
        val body = files.filterKeys { !it.startsWith("index-") }
        archive.rename(id, "Новое название")
        assertEquals(body, files.filterKeys { !it.startsWith("index-") })
        assertEquals(rows, open().history(id).messages)
        assertEquals(revision, open().history(id).revision)
        archive.setPinned(id, true)
        assertEquals(1234L, archive.datedConversations { error("Repeated file lookup") }.single().updatedAt)
        archive.save(id, revision, rows + EtaMessage("assistant", "Done"))
        assertEquals(1235L, archive.datedConversations { 1235L }.single().updatedAt)
        val renamed = open().conversations().single()
        assertTrue(renamed.renamed)
        assertTrue(renamed.pinned)
        assertEquals("Новое название", renamed.title)
        assertEquals("Done", renamed.preview)
        assertThrows(IllegalArgumentException::class.java) { archive.rename(id, "\n\t") }
        assertEquals(renamed, open().conversations().single())
    }
}
