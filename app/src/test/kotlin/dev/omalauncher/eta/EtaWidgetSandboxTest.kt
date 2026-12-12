package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaWidgetSandboxTest {
    private val source = """face "Draft" { meta { owl: 30 }
        source power = android.battery
        Text { text: "Hello" }
    }"""

    @Test fun compilesHomeDraftWithoutAWidgetDirectory() {
        assertTrue(etaCompileWidgetDraft(source).isFace)
        assertThrows(IllegalArgumentException::class.java) { etaCompileWidgetDraft(source.replace("face", "widget")) }
        assertThrows(IllegalArgumentException::class.java) { etaCompileWidgetDraft(source.dropLast(1)) }
    }

    @Test fun rejectsDraftsThatCannotBePublishedSafely() {
        for (replacement in listOf(
            """source x = cmd("true") every 10m optional""",
            """source x = http("https://example.com/data") every 10m""",
            "source x = android.sms",
            """onTap: { terminal("whoami") }""",
            """Image { src: "/root/file.png" }""",
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                etaCompileWidgetDraft(source.replace("source power = android.battery", replacement))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { etaCompileWidgetDraft(source.replace("Hello", "я".repeat(32_000))) }
        assertThrows(IllegalArgumentException::class.java) { etaCompileWidgetDraft(source.replace("Hello", "\uD800")) }
    }

    @Test fun emptyAndLowContrastImagesGetFlaggedEvenWithoutAReference() {
        val blank = IntArray(96 * 144) { if (it % 2 == 0) 0x111111 else 0x151515 }
        val checked = etaWidgetVisualCheck(blank, null)
        assertTrue(checked.likelyEmpty)
        assertNull(checked.differencePercent)
        blank[200] = 0xff0000
        assertFalse(etaWidgetVisualCheck(blank, null).likelyEmpty)
    }

    @Test fun comparesColorsInTheSameScreenRegion() {
        val draft = IntArray(96 * 144) { if (it % 96 < 48) 0xff0000 else 0x00ffff }
        val mirrored = IntArray(draft.size) { draft[it] xor 0xffffff }
        assertEquals(0, etaWidgetVisualCheck(draft, draft).differencePercent)
        assertEquals(100, etaWidgetVisualCheck(draft, mirrored).differencePercent)
        assertFalse(etaWidgetVisualCheck(draft, mirrored).likelyEmpty)
    }
}
