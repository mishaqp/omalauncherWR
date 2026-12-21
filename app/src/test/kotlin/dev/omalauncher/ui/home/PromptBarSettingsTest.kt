package dev.omalauncher.ui.home

import android.content.SharedPreferences
import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class PromptBarSettingsTest {
    private val values = mutableMapOf<String, Any?>()
    private val prefs = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(SharedPreferences::class.java, SharedPreferences.Editor::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getBoolean", "getString" -> values[args[0]] ?: args[1]
            "edit" -> proxy
            "putBoolean", "putString" -> proxy.also { values[args[0] as String] = args[1] }
            "apply" -> null
            else -> error(method.name)
        }
    } as SharedPreferences

    private val background = "a".repeat(64)
    private val icon = "b".repeat(64)
    private val style = requireNotNull(PromptBarStyle.fromDesign(BarDesign(height = 77, opacity = 80, animation = "scale")))

    @Test fun changingTheDraftCannotChangeReviewedActions() {
        val buttons = mutableListOf(BarButton("star", "voice"))
        val reviewed = requireNotNull(PromptBarStyle.fromDesign(BarDesign(left = buttons)))
        buttons[0] = BarButton("star", "terminal")
        assertEquals("voice", reviewed.design.left.single().tap)
        assertEquals(reviewed.design, BarDesign.parse(reviewed.source))
    }

    @Test fun oldPreferencesSurviveHiddenModeUpdatingAndReset() {
        val old = BarDesign(font = "serif", radius = 30)
        values["wr_prompt_bar_style_v1"] = old.encode()
        values["wr_prompt_bar_visible"] = false
        val bar = PromptBarSettings(prefs)
        assertFalse(bar.enabled)
        assertEquals(old, bar.custom?.design)
        bar.applyStyle(style)
        assertEquals(old, PromptBarSettings(prefs).custom?.design)
        bar.setVisible(true)
        bar.applyStyle(style)
        assertEquals(style.design, PromptBarSettings(prefs).custom?.design)
        bar.setVisible(false)
        bar.applyStyle(null)
        assertNull(PromptBarSettings(prefs).custom)
        assertFalse(PromptBarSettings(prefs).enabled)
    }

    @Test fun savingReplacingAndDeletingPresetsLeavesLiveBarAlone() {
        val bar = PromptBarSettings(prefs)
        assertFalse(bar.savePreset(" ", style))
        assertFalse(bar.savePreset("x".repeat(37), style))
        val name = "Я".repeat(36)
        assertTrue(bar.savePreset(" $name ", style))
        assertTrue(name in bar.presets)
        repeat(19) { assertTrue(bar.savePreset("style $it", style)) }
        assertFalse(bar.savePreset("extra", style))
        val replacement = requireNotNull(PromptBarStyle.fromDesign(BarDesign()))
        assertTrue(bar.savePreset(name, replacement))
        val restored = PromptBarSettings(prefs)
        assertNull(restored.custom)
        assertEquals(20, restored.presets.size)
        assertEquals(replacement.source, restored.presets[name]?.source)
        restored.deletePreset(name)
        assertFalse(name in PromptBarSettings(prefs).presets)
        assertTrue(restored.savePreset("extra", style))
    }

    @Test fun backgroundAndButtonGraphicsRemainProtectedUntilUnused() {
        val bar = PromptBarSettings(prefs)
        val design = BarDesign(
            image = background,
            right = listOf(BarButton("image:$icon", "app:org.example/.Main@22", "drawer")),
        )
        val withImages = requireNotNull(PromptBarStyle.fromDesign(design))
        assertTrue(bar.addImage(background))
        assertFalse(bar.savePreset("uses images", withImages))
        bar.applyStyle(withImages)
        assertNull(bar.custom)
        assertTrue(bar.addImage(icon))
        assertTrue(bar.savePreset("uses images", withImages))
        val restored = PromptBarSettings(prefs)
        assertEquals(setOf(background, icon), restored.images)
        assertEquals(design, restored.presets["uses images"]?.design)
        assertFalse(restored.removeImage(icon))
        assertFalse(restored.removeImage(background))
        restored.applyStyle(withImages)
        restored.deletePreset("uses images")
        restored.setVisible(false)
        assertFalse(restored.removeImage(icon))
        assertFalse(restored.removeImage(background))
        restored.applyStyle(null)
        assertTrue(restored.removeImage(background))
        assertTrue(restored.removeImage(icon))
        assertTrue(PromptBarSettings(prefs).images.isEmpty())
    }

    @Test fun duplicateImportsAreIdempotentAtTheLimit() {
        val bar = PromptBarSettings(prefs)
        assertFalse(bar.addImage("../$icon"))
        repeat(32) { assertTrue(bar.addImage(it.toString().padStart(64, '0'))) }
        assertTrue(bar.addImage("0".repeat(64)))
        assertFalse(bar.addImage(background))
        assertEquals(32, PromptBarSettings(prefs).images.size)
    }

    @Test fun badEntriesDoNotHideValidOnes() {
        val items = JSONArray()
            .put(JSONObject().put("name", "bad").put("style", "{}"))
            .put(JSONObject().put("name", "valid").put("style", style.source))
        values["wr_prompt_bar_presets"] = Versioned.write(1, items)
        values["wr_prompt_bar_images"] = Versioned.write(1, JSONArray().put("").put("../bad").put(icon))
        val bar = PromptBarSettings(prefs)
        assertEquals(setOf("valid"), bar.presets.keys)
        assertEquals(setOf(icon), bar.images)
    }
}
