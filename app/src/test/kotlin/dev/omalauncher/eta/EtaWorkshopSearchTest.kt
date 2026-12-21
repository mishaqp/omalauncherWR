package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopSearchTest {
    @Test fun literalMatchesWrapBothWaysAndRespectOwlCase() {
        val hits = EtaWorkshopMatches("x.y X.Y x.y", "x.y")
        assertEquals(listOf(0, 8), hits.starts)
        assertEquals(0, hits.step(1, backward = false))
        assertEquals(1, hits.step(0, backward = true))
        assertEquals("x.y X.Y \$0", hits.replace(1, "\$0", all = false))
        assertEquals(" X.Y ", hits.replace(1, "", all = true))
        assertEquals(listOf(0, 2), EtaWorkshopMatches("aaaa", "aa").starts)
        assertTrue(EtaWorkshopMatches("test", "").starts.isEmpty())
    }

    @Test fun replacementRespectsUtf8LimitBeforeAllocatingExpandedText() {
        val text = "a".repeat(ETA_WORKSHOP_SOURCE_LIMIT)
        val hits = EtaWorkshopMatches(text, "a")
        assertNull(hits.replace(0, "ф", all = false))
        assertNull(hits.replace(0, text, all = true))
        assertEquals(text, hits.replace(0, "a", all = true))
    }
}
