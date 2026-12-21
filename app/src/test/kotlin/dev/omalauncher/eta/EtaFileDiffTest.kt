package dev.omalauncher.eta

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaFileDiffTest {
    private fun List<EtaChangeRow>.unfold() = flatMap { if (it.edit == EtaLineEdit.Gap) it.hidden else listOf(it) }

    @Test fun lineNumbersRemainAccurateAcrossInsertionsDeletionsAndCollapsedContext() {
        val old = (1..30).map { "line $it" }
        val new = old.take(5) + listOf("first", "second") + old.drop(5).filterNot { it == "line 25" }
        val rows = etaChangeRows(old.joinToString("\n"), new.joinToString("\n"))
        assertEquals(3, rows.count { it.edit == EtaLineEdit.Gap })
        assertEquals(listOf(6, 7), rows.filter { it.edit == EtaLineEdit.Added }.map { it.afterLine })
        assertEquals(25, rows.single { it.edit == EtaLineEdit.Removed }.beforeLine)
        assertReconstructs(rows, old, new)
        assertTrue(rows.filter { it.edit == EtaLineEdit.Gap }.flatMap { it.hidden }.all { it.edit == EtaLineEdit.Same })
    }

    private fun assertReconstructs(rows: List<EtaChangeRow>, old: List<String>, new: List<String>) {
        val all = rows.unfold()
        val left = all.filter { it.edit != EtaLineEdit.Added }
        val right = all.filter { it.edit != EtaLineEdit.Removed }
        assertEquals(old, left.map { it.text })
        assertEquals(new, right.map { it.text })
        assertEquals((1..old.size).toList(), left.map { it.beforeLine })
        assertEquals((1..new.size).toList(), right.map { it.afterLine })
    }

    @Test fun duplicateLinesAndEmptyInputsPreserveBothSides() {
        val random = Random(501)
        repeat(120) {
            fun samples() = List(random.nextInt(0, 40)) { listOf("", "owl", "xy", "🌿")[random.nextInt(4)] }
            fun source(lines: List<String>) = lines.joinToString("") { "$it\n" }
            val old = samples()
            val new = samples()
            val rows = etaChangeRows(source(old), source(new))
            if (old == new) assertTrue(rows.isEmpty()) else assertReconstructs(rows, old, new)
        }
    }

    @Test fun replacementsHighlightOnlyTheChangedPartWithoutSplittingEmoji() {
        val rows = etaChangeRows("say 🌼 now", "say 🌿 now")
        assertEquals(listOf("🌼", "🌿"), rows.map { it.text.substring(requireNotNull(it.highlight)) })
        assertTrue(rows.none { it.toString().contains("say") })
        assertNull(rows.first().afterLine)
        assertNull(rows.last().beforeLine)
        assertNull(etaChangeRows("foo", "foobar").first().highlight)
    }

    @Test fun lineEndingChangesRemainVisibleAndCreatedFilesDoNotGainAPhantomLine() {
        val rows = etaChangeRows("a\r\nb\n", "a\nb")
        assertEquals(listOf("\r\n", "\n", "\n", ""), rows.map { it.ending })
        assertEquals(1, etaChangeRows(null, "created\n").size)
        assertEquals(1, etaChangeRows(null, "\n").size)
        assertTrue(etaChangeRows("", "").isEmpty())
    }

    @Test fun longFilesWithWidelySeparatedChangesRetainMatchingLinesWithinTheMemoryBudget() {
        val old = (1..1600).map { "line $it" }
        val new = listOf("first") + old.drop(1).dropLast(1) + listOf("last")
        val rows = etaChangeRows(old.joinToString("\n"), new.joinToString("\n"))
        assertEquals(2, rows.count { it.edit == EtaLineEdit.Added })
        assertEquals(2, rows.count { it.edit == EtaLineEdit.Removed })
        assertFalse(rows.single { it.edit == EtaLineEdit.Gap }.hidden.isEmpty())
        assertReconstructs(rows, old, new)
    }
}
