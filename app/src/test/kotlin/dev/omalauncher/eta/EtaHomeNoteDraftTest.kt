package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaHomeNoteDraftTest {
    private val note = "OML · 9×12 · dock 110%"

    @Test fun appendsWithoutRewritingHandwrittenTextOrWhitespace() {
        assertEquals(note, etaAppendHomeNote("", note))
        val draft = "  Сохранить выбор\r\n\t✦  "
        assertEquals("$draft\n$note", etaAppendHomeNote(draft, note))
        assertEquals("$draft\r\n$note", etaAppendHomeNote("$draft\r\n", note))
    }

    @Test fun avoidsRepeatingAnExactLineWhilePreservingUserEdits() {
        val existing = "Title\r\n$note\r\nMore text"
        assertEquals(existing, etaAppendHomeNote(existing, note))
        val edited = "$note but keep the labels"
        assertEquals("$edited\n$note", etaAppendHomeNote(edited, note))
    }

    @Test fun countsUtf8BytesIncludingTheLineBreakWithoutTruncating() {
        val room = ETA_PROJECT_MEMORY_LIMIT - note.encodeToByteArray().size - 1
        val draft = "a".repeat(room % 2) + "ж".repeat(room / 2)
        val full = "$draft\n$note"
        assertEquals(full, etaAppendHomeNote(draft, note))
        assertEquals(full, etaAppendHomeNote(full, note))
        assertNull(etaAppendHomeNote(draft + "x", note))
        assertTrue(etaProjectMemoryTextValid(draft + "x"))
    }

    @Test fun unavailableOrInvalidSnapshotsNeverReplaceTheDraft() {
        for (invalid in listOf(null, " ", "OML\nother", "OML\rmalformed", "OML\u0000", "OML\uD800")) {
            assertNull(etaAppendHomeNote("My notes", invalid))
        }
    }
}
