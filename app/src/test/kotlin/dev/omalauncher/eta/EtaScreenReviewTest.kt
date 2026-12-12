package dev.omalauncher.eta

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EtaScreenReviewTest {
    private val reference = EtaAttachment.Image("reference.jpg", byteArrayOf(1))
    private fun preview(source: String, delta: Int = 20, blank: Boolean = false) =
        EtaWidgetPreview(EtaAttachment.Image("$source.jpg", byteArrayOf(2)), "draft metrics $delta", blank, delta, source)
    private fun code(source: String) = "```owl\n$source\n```"
    private val stages = mutableListOf<EtaReviewStage>()
    private val candidates = mutableListOf<EtaReviewedScreen>()

    private fun review(vararg replies: String, render: (String) -> EtaWidgetPreview = { preview(it) }): EtaReviewedScreen = runBlocking {
        val queued = replies.iterator()
        etaReviewScreen(reference, "build a page", "guide", { _, _ -> queued.next() }, { render(it) },
            { candidates += it }, { stages += it })
    }

    @Test fun comparesTheLatestPreviewWithTheReferenceAfterEachChange() {
        val prompts = mutableListOf<String>()
        val answers = listOf(code("first"), code("second"), "OK").iterator()
        val result = runBlocking {
            etaReviewScreen(reference, "build a page", "guide", { prompt, images ->
                prompts += prompt
                assertSame(reference, images.first())
                when (prompts.size) {
                    1 -> assertEquals(1, images.size)
                    2, 3 -> {
                        assertSame(candidates.last().preview.image, images[1])
                        assertTrue(prompt.contains(candidates.last().source))
                        assertTrue(prompt.contains("draft metrics"))
                    }
                }
                answers.next()
            }, { preview(it) }, { candidates += it }, { stages += it })
        }
        assertTrue(prompts.first().contains("build a page"))
        assertTrue(prompts.first().contains("guide"))
        assertEquals("second", result.source)
        assertTrue(result.checked)
        assertEquals(listOf(EtaReviewStage.Generate, EtaReviewStage.Render, EtaReviewStage.Compare,
            EtaReviewStage.Render, EtaReviewStage.Compare), stages)
    }

    @Test fun repairsCompileErrorsAndBlankPreviewsWithinFourCalls() {
        val result = review(code("bad"), code("blank"), code("good"), "OK") {
            require(it != "bad") { "parse failure" }
            preview(it, blank = it == "blank")
        }
        assertTrue(result.checked)
        assertEquals("good", result.source)
        assertTrue(candidates.all { it.source == "good" })
        assertEquals(2, stages.count { it == EtaReviewStage.Repair })
    }

    @Test fun preservesTheBestValidDraftWhenReviewBreaks() {
        val answers = listOf(code("one"), code("two"), code("bad")).iterator()
        val result = runBlocking {
            etaReviewScreen(reference, "", "", { _, _ -> if (answers.hasNext()) answers.next() else throw IOException() },
                { require(it != "bad"); preview(it, if (it == "one") 5 else 50) },
                { candidates += it }, {})
        }
        assertFalse(result.checked)
        assertEquals("one", result.source)
        assertEquals(result, candidates.last())
    }

    @Test fun neverRendersARepeatedDraftOrTreatsItAsAnApproval() {
        val rendered = mutableListOf<String>()
        val result = review(code("a"), code("b"), code("  a  "), "OK") { rendered += it; preview(it) }
        assertEquals(listOf("a", "b"), rendered)
        assertFalse(result.checked)
    }

    @Test fun stopsAtFourModelCallsAndDoesNotAssumeTheFinalDraftIsChecked() {
        val result = review(code("a"), code("b"), code("c"), code("d"), "OK")
        assertFalse(result.checked)
        assertEquals(4, stages.count { it == EtaReviewStage.Render })
    }

    @Test fun rejectsAmbiguousEmptyAndOversizedRepliesWithoutRendering() {
        val reply = code("a") + "\n" + code("b")
        assertThrows(IllegalArgumentException::class.java) {
            review(reply, code("я".repeat(32_000)), "OK", "x".repeat(500_000)) { throw AssertionError() }
        }
        assertTrue(candidates.isEmpty())
    }

    @Test fun boundsLongPromptsAndIncludesTheActualErrorOnRepair() {
        val prompts = mutableListOf<String>()
        val large = "x".repeat(44 * 1024)
        val answers = listOf(code(large), code("fixed"), "OK").iterator()
        val result = runBlocking {
            etaReviewScreen(reference, "🌐".repeat(100_000), "g".repeat(100_000), { prompt, _ ->
                prompts += prompt
                answers.next()
            }, { require(it != large) { "unknown node " + "y".repeat(100_000) }; preview(it) }, {}, {})
        }
        assertTrue(result.checked)
        assertTrue(prompts.all { it.length <= ETA_WIRE_PROMPT_LIMIT })
        assertTrue(prompts[1].contains("unknown node"))
        assertTrue(prompts[1].contains(large))
        assertTrue(prompts[1].contains("🌐".repeat(ETA_PROMPT_LIMIT)))
    }

    @Test fun cancellingTheVisualCheckNeverReturnsAnUncheckedSuccess() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                etaReviewScreen(reference, "", "", { _, images ->
                    if (images.size > 1) throw CancellationException()
                    code("one")
                }, { preview(it) }, { candidates += it }, {})
            }
        }
        assertFalse(candidates.single().checked)
    }

    @Test fun cancellationAndStorageErrorsPropagateEvenWithAValidDraft() {
        assertThrows(CancellationException::class.java) {
            review(code("one"), code("two")) { if (it == "two") throw CancellationException() else preview(it) }
        }
        assertThrows(IOException::class.java) {
            runBlocking {
                etaReviewScreen(reference, "", "", { _, _ -> code("one") }, { preview(it) },
                    { throw IOException() }, {})
            }
        }
    }
}
