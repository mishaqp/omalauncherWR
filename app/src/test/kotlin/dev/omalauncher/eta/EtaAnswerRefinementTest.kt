package dev.omalauncher.eta

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaAnswerRefinementTest {
    @Test fun toolTimeFollowsEachIdentifierAndNeverLeaksDeviceUptime() {
        val read = EtaToolCard("arch_read_file", EtaToolStatus.Running, toolId = "a")
        val write = read.copy(name = "arch_write_file", toolId = "b")
        val started = etaApplyToolUpdate(etaApplyToolUpdate(emptyList(), read, 42_000L), write, 42_200L)
        val repeated = etaApplyToolUpdate(started, read, 42_220L)
        val failed = etaApplyToolUpdate(repeated, write.copy(status = EtaToolStatus.Failed), 42_400L)
        val done = etaApplyToolUpdate(failed, read.copy(status = EtaToolStatus.Done), 43_250L)
        assertEquals(listOf(1250L, 200L), done.map { it.durationMs })
        val journal = encodeEtaRunJournal(done)
        assertFalse(journal.toString().contains("42000"))
        assertFalse(journal.toString().contains("42200"))
        assertEquals(listOf(1250L, 200L), decodeEtaRunJournal(journal).map { it.durationMs })
        assertNull(decodeEtaRunJournal(JSONArray("""[{"name":"old","status":"Done"}]""")).single().durationMs)
        assertNull(etaApplyToolUpdate(emptyList(), write.copy(status = EtaToolStatus.Done), 42_300L).single().durationMs)
    }

    @Test fun aMountedSurfaceFollowsAnExplicitReturnToLatestOnlyOnce() {
        val panel = EtaReadingCursor()
        val full = EtaReadingCursor()
        val reading = EtaReadingPosition(8, 24, true, 384)
        assertFalse(panel.update(null))
        assertTrue(panel.update(reading))
        assertFalse(panel.update(reading.copy()))
        assertTrue(full.update(reading))
        assertTrue(full.update(null))
        assertTrue(panel.update(null))
        assertFalse(panel.update(null))
        assertFalse(full.update(null))
    }

    @Test fun restoringAnAnchorReusesOffsetsOnlyWhenRowsHaveTheSameGeometry() {
        val mark = EtaReadingPosition(4, 85, true, 384)
        assertEquals(85, mark.offsetFor(true, 384))
        assertEquals(0, mark.offsetFor(false, 384))
        assertEquals(0, mark.offsetFor(true, 720))
    }

    @Test fun changedRowsDistinguishAddedDeletedAndContextAcrossDistantHunks() {
        val middle = (1..25).joinToString("\n") { "line $it" }
        val rows = etaChangeRows("before\n$middle\nold", "after\n$middle\nnew")
        assertEquals(listOf("before", "old"), rows.filter { it.edit == EtaLineEdit.Removed }.map { it.text })
        assertEquals(listOf("after", "new"), rows.filter { it.edit == EtaLineEdit.Added }.map { it.text })
        assertEquals(1, rows.count { it.edit == EtaLineEdit.Gap })
        assertEquals(listOf("line 1", "line 2", "line 24", "line 25"),
            rows.filter { it.edit == EtaLineEdit.Same }.map { it.text })
        assertTrue(etaChangeRows(null, "created\nfile").all { it.edit == EtaLineEdit.Added })
    }

    @Test fun largeChangeComparisonRemainsBoundedAndDoesNotLoseContent() {
        val rows = etaChangeRows("old\n".repeat(1200), "new\n".repeat(1200))
        assertEquals(1200, rows.count { it.edit == EtaLineEdit.Added })
        assertEquals(1200, rows.count { it.edit == EtaLineEdit.Removed })
    }

    @Test fun largeStandaloneFencesKeepAnExactCopyableBodyAndMixedContentStaysLiteral() {
        val source = "    val value = 2\n".repeat(720)
        val message = "```kotlin\n$source\n```"
        val block = parseEtaMarkdown(message).single() as EtaMd.Code
        assertEquals(source, block.text)
        assertEquals("kotlin", block.language)
        val mixed = "$message\nMore text\n```"
        assertEquals(mixed, (parseEtaMarkdown(mixed).single() as EtaMd.Paragraph).body.text)
    }
}
