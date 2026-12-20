package dev.omalauncher.eta

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopEditorTest {
    private val source = File("src/main/assets/eta-workshop/timer.owl").readText().trim()
    private val project = EtaWorkshopProject("test", EtaWorkshopKind.Program, source)

    @Test fun pastesRespectTheUtf8ByteLimit() {
        val full = "🦉".repeat(ETA_WORKSHOP_SOURCE_LIMIT / 4)
        assertTrue(etaWorkshopInputFits(full))
        assertFalse(etaWorkshopInputFits(full + "x"))
        assertFalse(etaWorkshopInputFits("a".repeat(ETA_WORKSHOP_SOURCE_LIMIT + 1)))
    }

    @Test fun syntaxUsesOwlTokensWithoutChangingOffsetsOrTreatingQuotedCommentsAsCode() {
        val sample = "/* app */ widget \"🌱 // seed\" {\n  size: 2x1\n  Text { text: \"test\"; color: #aa4477 } // end\n}"
        val tokens = etaWorkshopSyntax(sample).associate { sample.substring(it.start, it.end) to it.ink }
        assertEquals(EtaWorkshopInk.Comment, tokens["/* app */"])
        assertEquals(EtaWorkshopInk.Keyword, tokens["widget"])
        assertEquals(EtaWorkshopInk.Text, tokens["\"🌱 // seed\""])
        assertEquals(EtaWorkshopInk.Number, tokens["2x1"])
        assertEquals(EtaWorkshopInk.Node, tokens["Text"])
        assertEquals(EtaWorkshopInk.Property, tokens["text"])
        assertEquals(EtaWorkshopInk.Number, tokens["#aa4477"])
        assertEquals(EtaWorkshopInk.Comment, tokens["// end"])
        assertFalse("app" in tokens)
    }

    @Test fun oneIncompleteLineLeavesOtherLinesHighlighted() {
        val sample = "app \"timer\" {\n  Text { text: \"\n  state a = 0 persist\n}"
        val spans = etaWorkshopSyntax(sample)
        assertTrue(spans.any { sample.substring(it.start, it.end) == "app" })
        assertTrue(spans.any { sample.substring(it.start, it.end) == "persist" })
    }

    @Test fun invalidMultilinePastesStayWithinTheOriginalBuffer() {
        val sample = "/*\n".repeat(10_000) + "Text { text: \"🐦\" }"
        val spans = etaWorkshopSyntax(sample)
        assertEquals(listOf("Text", "text", "\"🐦\""), spans.map { sample.substring(it.start, it.end) })
    }

    @Test fun canceledKeystrokesAndBlankDraftsSkipCompilation() = runBlocking {
        var calls = 0
        val check = { _: EtaWorkshopProject, text: String -> calls++; etaCheckWorkshopSource(text) }
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { etaWorkshopEditorReview(project, source + "…", check) }
        waiting.cancelAndJoin()
        assertNull(etaWorkshopEditorReview(project, " ", check))
        assertEquals(0, calls)
        assertEquals(source, etaWorkshopEditorReview(project, source, check)?.checked?.source)
        assertEquals(1, calls)
    }

    @Test fun renamedSavedFieldsProduceAWarningEvenInAValidDraft() {
        val before = etaCheckWorkshopSource(source)
        val renamed = etaCheckWorkshopSource(source.replace("duration", "secondsLeft"))
        val edited = etaCheckWorkshopSource(source.replace("round timer", "second timer"))
        assertTrue(etaWorkshopEditorWarning(before, renamed).orEmpty().contains("duration"))
        assertNull(etaWorkshopEditorWarning(before, edited))
    }

    @Test fun realDiagnosticsJumpToTheCorrectOffsetAfterTrimmingTheCode() {
        val invalid = "\n\n  " + source.replaceFirst("Column {", "NotAnOwlNode {")
        val review = etaWorkshopReview(project, invalid) { _, text -> etaCheckWorkshopSource(text) }
        assertNull(review.checked)
        assertEquals(invalid.indexOf("NotAnOwlNode"), review.offset)
        assertTrue(review.message.orEmpty().contains("NotAnOwlNode"))
    }

    @Test fun editedSourceUsesTheSelectedProjectAndTheSameReviewAsSaving() {
        val edited = source.replace("round timer", "second timer")
        val review = etaWorkshopReview(project, edited) { current, text ->
            assertSame(project, current)
            etaCheckWorkshopSource(text)
        }
        assertEquals(edited, review.checked?.source)
        assertNull(review.message)
        assertNull(review.offset)
    }

    @Test fun validationWithoutALocationRemainsVisibleAndCannotBeSaved() {
        val review = etaWorkshopReview(project, source) { _, _ -> error("Image missing") }
        assertNull(review.checked)
        assertNull(review.offset)
        assertEquals("Image missing", review.message)
        assertThrows(CancellationException::class.java) {
            etaWorkshopReview(project, source) { _, _ -> throw CancellationException() }
        }
    }

    @Test fun restorationShowsTheSelectedVersionAsTheResultIncludingNonAdjacentChanges() {
        val draft = "app \"old\" {\n  meta { owl: 8 }\n  Text { text: \"old\" }\n}"
        val current = draft.replace("old", "new")
        val comparison = etaWorkshopDiff(current, draft)
        assertEquals(2, comparison.added)
        assertEquals(2, comparison.removed)
        assertEquals(draft, comparison.rows.filter { it.edit != EtaLineEdit.Removed }.joinToString("\n") { it.text })
        assertEquals(current, comparison.rows.filter { it.edit != EtaLineEdit.Added }.joinToString("\n") { it.text })
        assertTrue(etaWorkshopDiff(current, current).rows.isEmpty())
    }
}
