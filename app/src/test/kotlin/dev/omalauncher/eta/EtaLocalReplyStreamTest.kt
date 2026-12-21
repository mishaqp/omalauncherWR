package dev.omalauncher.eta

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaLocalReplyStreamTest {
    @Test fun longAnswersReduceTheNumberOfFullPreviewsWithoutDelayingShortAnswers() {
        assertEquals(50L, etaReplyPreviewDelay(1))
        assertEquals(50L, etaReplyPreviewDelay(4_095))
        val intervals = listOf(4_096, ETA_REPLY_LIMIT, 32_000, ETA_CONSOLE_ANSWER_LIMIT).map(::etaReplyPreviewDelay)
        assertTrue(intervals.all { it in 100L..200L })
        assertTrue(intervals.zipWithNext().all { (first, next) -> first <= next })
        assertEquals(200L, intervals.last())
    }

    @Test fun longAnswerFlushIncludesTheLastFragmentAndClearingStartsAFreshImmediatePreview() = runBlocking {
        val shown = mutableListOf<String>()
        val stream = EtaLocalReplyStream(this) { shown += it }
        val prefix = "A".repeat(ETA_CONSOLE_ANSWER_LIMIT - 3)
        stream.append(prefix)
        stream.append(" 🌙!")
        assertEquals(listOf(prefix), shown)
        stream.flush()
        assertEquals(prefix + " 🌙", shown.last())
        stream.clear()
        stream.append("Next")
        assertEquals(listOf(prefix, prefix + " 🌙", "Next"), shown)
    }

    @Test fun anApiBurstPublishesFirstAndFinalTextWithoutRebuildingEveryFragment() = runBlocking {
        val shown = mutableListOf<String>()
        val stream = EtaLocalReplyStream(this, ETA_REPLY_LIMIT) { shown += it }
        repeat(1_000) { stream.append("a") }
        assertEquals(listOf("a"), shown)
        stream.flush()
        assertEquals(listOf("a", "a".repeat(1_000)), shown)
    }

    @Test fun anApiRoundDiscardsItsPendingPreviewBeforeTheNextRound() = runBlocking {
        val shown = mutableListOf<String>()
        val stream = EtaLocalReplyStream(this, 5) { shown += it }
        stream.append("Old")
        stream.append("!")
        stream.clear()
        stream.append("Hi")
        stream.append(" 🌙!")
        stream.flush()
        assertEquals(listOf("Old", "Hi", "Hi 🌙"), shown)
        assertEquals("Hi 🌙", stream.text)
    }

    @Test fun publishesTheFirstFragmentImmediatelyAndCombinesLaterFragments() = runBlocking {
        val shown = mutableListOf<String>()
        val stream = EtaLocalReplyStream(this) { shown += it }
        stream.append("First")
        stream.append(" fragment")
        stream.append(".")
        assertEquals(listOf("First"), shown)
        withTimeout(3_000) {
            while (shown.size < 2) delay(5)
        }
        assertEquals(listOf("First", "First fragment."), shown)
    }

    @Test fun flushingBeforeAClarificationPreservesTheTail() = runBlocking {
        val shown = mutableListOf<String>()
        val stream = EtaLocalReplyStream(this) { shown += it }
        stream.append("Before")
        stream.append(" the question")
        assertEquals(listOf("Before"), shown)
        stream.flush()
        assertEquals("Before the question", shown.last())
        stream.clear()
        stream.append("After")
        assertEquals(listOf("Before", "Before the question", "After"), shown)
    }

    @Test fun clearingDiscardsAnUnpublishedFragmentFromThePreviousReply() = runBlocking {
        val shown = mutableListOf<String>()
        val stream = EtaLocalReplyStream(this) { shown += it }
        stream.append("Before")
        stream.append(" end")
        stream.clear()
        stream.append("Next")
        stream.flush()
        assertEquals(listOf("Before", "Next"), shown)
    }
}
