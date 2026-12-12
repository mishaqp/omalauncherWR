package dev.omalauncher.eta

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaFileReadCacheTest {
    private val source = "x".repeat(2048)

    @Test fun onlyACompleteRecentResponseCanBeReplaced() {
        val reads = EtaFileReadCache<String>()
        assertFalse(reads.unchanged("a", source, false))
        assertTrue(reads.unchanged("a", source, false))
        assertFalse(reads.unchanged("a", source, true))
        assertFalse(reads.unchanged("a", source.dropLast(1) + "y", false))
        assertFalse(reads.unchanged("a", source, false))
        assertFalse(reads.unchanged("b", source, false))
        repeat(2) {
            assertFalse(reads.unchanged("a", "tiny", false))
            assertFalse(reads.unchanged("b", "x".repeat(64 * 1024 + 1), false))
        }
        assertFalse(reads.unchanged("a", source, false))
        repeat(16) { reads.unchanged("other$it", source, false) }
        assertFalse(reads.unchanged("a", source, false))
    }

    @Test fun forceReadIsAnOptionalBoolean() {
        assertFalse(JSONObject().forceRead())
        assertFalse(JSONObject().put("forceRead", false).forceRead())
        assertTrue(JSONObject().put("forceRead", true).forceRead())
        assertThrows(IllegalArgumentException::class.java) {
            JSONObject().put("forceRead", "false").forceRead()
        }
    }
}
