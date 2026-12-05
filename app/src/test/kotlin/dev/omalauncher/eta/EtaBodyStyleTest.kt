package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaBodyStyleTest {
    @Test fun toolObjectsAndArraysUseIndentedLines() {
        val result = formatEtaToolOutput("""{"exitCode":0,"stdout":"ready"}""")
        assertTrue(result, result.lines().any { it.trim() == "\"exitCode\": 0," || it.trim() == "\"exitCode\": 0" })
        assertTrue(result, result.lines().any { it.trim() == "\"stdout\": \"ready\"," || it.trim() == "\"stdout\": \"ready\"" })
        assertEquals(4, formatEtaToolOutput("[1,2]").lines().size)
    }

    @Test fun truncatedJsonAndRawTerminalOutputAreKeptVerbatim() {
        val truncated = """{"stdout":"first\nsecond"""
        val terminal = "  first\nsecond  \n"
        assertEquals(truncated, formatEtaToolOutput(truncated))
        assertEquals(terminal, formatEtaToolOutput(terminal))
    }
}
