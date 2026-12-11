package dev.omalauncher.eta

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class EtaLocalReplyStreamTest {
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
