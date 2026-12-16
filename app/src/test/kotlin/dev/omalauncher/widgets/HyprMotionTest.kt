package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyprMotionTest {
    @Test fun previousVersionKeepsItsWindowsAndStyle() {
        val old = """
            p3 = { id = "work", primary = 0.44, hidden = ["Music"], style = { gap = 14, accent = "#12ab34" } }
        """.trimIndent()
        val scene = HyprLayout.restore(old).getValue(3)
        assertEquals("work", scene.id)
        assertEquals(.44f, scene.primary)
        assertEquals(setOf(HyprWindow.Music), scene.hidden)
        assertEquals(HyprStyle(gap = 14, accent = 0xff12ab34.toInt()), scene.style)
        assertEquals(MotionProfile.Smooth, scene.style.motion.profile)
    }

    @Test fun eachPageAndEditorDraftKeepsItsOwnSettings() {
        val custom = HyprMotion(MotionProfile.Custom, 425, 62, MotionCurve.Soft, setOf(MotionEffect.Resize, MotionEffect.Zoom))
        val disabled = custom.select(MotionProfile.Off)
        val layouts = listOf(custom, disabled, custom.copy(effects = emptySet()), HyprMotion(MotionProfile.Spring))
            .mapIndexed { i, motion ->
                val style = HyprStyle(motion = motion)
                assertEquals(style, HyprStyle.decode(Toml.parse(Toml.write(style.encode()))))
                i + 1 to HyprLayout(style = style)
            }.toMap()
        assertEquals(layouts, HyprLayout.restore(HyprLayout.cache(layouts)))
        assertEquals(custom, disabled.select(MotionProfile.Custom))
    }

    @Test fun individualSwitchesSurvivePresetChanges() {
        val onlyOpen = HyprMotion(effects = setOf(MotionEffect.Open))
        for (profile in MotionProfile.entries) {
            val motion = onlyOpen.select(profile)
            assertFalse(motion.enabled(MotionEffect.Close))
            assertEquals(0f, motion.amount(MotionEffect.Close))
            assertEquals(profile != MotionProfile.Off, motion.enabled(MotionEffect.Open))
        }
        assertFalse(onlyOpen.copy(intensity = 0).enabled(MotionEffect.Open))
        assertEquals(1f, onlyOpen.copy(intensity = 100).amount(MotionEffect.Open))
        assertTrue(onlyOpen.select(MotionProfile.Fast).duration < onlyOpen.duration)
    }

    @Test fun invalidSettingsFallBackIndividually() {
        val data = mapOf(
            "profile" to "Spring", "duration" to 12.5, "intensity" to Double.POSITIVE_INFINITY,
            "curve" to "Unknown", "effects" to listOf("Zoom", "Zoom", "Unknown"),
        )
        assertEquals(HyprMotion(MotionProfile.Spring, effects = setOf(MotionEffect.Zoom)), HyprMotion.decode(data))
        assertEquals(HyprMotion(), HyprMotion.decode(mapOf("profile" to "Other", "duration" to -1, "effects" to listOf(3))))
    }
}
