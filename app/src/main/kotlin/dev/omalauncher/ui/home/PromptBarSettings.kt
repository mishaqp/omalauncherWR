package dev.omalauncher.ui.home

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.theme.hexColor
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject

internal class PromptBarSettings(private val prefs: SharedPreferences) {
    var enabled by mutableStateOf(prefs.getBoolean(VISIBLE, true))
        private set
    var custom by mutableStateOf(readStyle())
        private set
    var presets by mutableStateOf(readPresets())
        private set
    var images by mutableStateOf(readImages())
        private set

    fun setVisible(visible: Boolean) {
        prefs.edit { putBoolean(VISIBLE, visible) }
        enabled = visible
    }

    fun applyStyle(style: PromptBarStyle?) {
        if (style != null && (!enabled || !hasImages(style))) return
        prefs.edit { putString(STYLE, style?.let { Versioned.write(1, it.source) }) }
        custom = style
    }

    fun savePreset(name: String, style: PromptBarStyle): Boolean {
        val key = name.trim()
        if (key.length !in 1..MAX_NAME || !hasImages(style)) return false
        if (key !in presets && presets.size >= MAX_PRESETS) return false
        writePresets(presets + (key to style))
        return true
    }

    fun deletePreset(name: String) {
        val key = name.trim()
        if (key in presets) writePresets(presets - key)
    }

    fun addImage(id: String): Boolean {
        if (id in images) return true
        if (!BarDesign.isImageId(id) || images.size >= MAX_IMAGES) return false
        writeImages(images + id)
        return true
    }

    fun removeImage(id: String): Boolean {
        if (id !in images) return false
        fun used(style: PromptBarStyle) = "image:$id" in style.design.refs()
        if (custom?.let(::used) == true || presets.values.any(::used)) return false
        writeImages(images - id)
        return true
    }

    fun forgetMissingImages(missing: Set<String>) {
        writeImages(images - missing)
    }

    private fun hasImages(style: PromptBarStyle) = style.design.refs().all {
        !it.startsWith("image:") || it.removePrefix("image:") in images
    }

    private fun readStyle(): PromptBarStyle? {
        val raw = prefs.getString(STYLE, null) ?: return null
        val source = Versioned.read(raw, 1) { _, _ -> raw } as? String ?: return null
        return PromptBarStyle.parse(source)
    }

    private fun readPresets(): Map<String, PromptBarStyle> = buildMap {
        val array = Versioned.read(prefs.getString(PRESETS, null), 1) as? JSONArray ?: return@buildMap
        for (i in 0 until array.length()) {
            if (size >= MAX_PRESETS) break
            val entry = array.optJSONObject(i) ?: continue
            val name = (entry.opt("name") as? String)?.trim() ?: continue
            if (name.length !in 1..MAX_NAME) continue
            val source = entry.opt("style") as? String ?: continue
            put(name, PromptBarStyle.parse(source) ?: continue)
        }
    }

    private fun writePresets(updated: Map<String, PromptBarStyle>) {
        val array = JSONArray()
        for ((name, style) in updated) array.put(JSONObject().put("name", name).put("style", style.source))
        prefs.edit { putString(PRESETS, Versioned.write(1, array)) }
        presets = updated
    }

    private fun readImages(): Set<String> = buildSet {
        val array = Versioned.read(prefs.getString(IMAGES, null), 1) as? JSONArray ?: return@buildSet
        for (i in 0 until array.length()) {
            if (size >= MAX_IMAGES) break
            val id = array.opt(i) as? String ?: continue
            if (BarDesign.isImageId(id)) add(id)
        }
    }

    private fun writeImages(updated: Set<String>) {
        prefs.edit { putString(IMAGES, Versioned.write(1, JSONArray(updated))) }
        images = updated
    }

    companion object {
        const val MAX_PRESETS = 20
        const val MAX_NAME = 36
        const val MAX_IMAGES = 32
        private const val VISIBLE = "wr_prompt_bar_visible"
        private const val STYLE = "wr_prompt_bar_style_v1"
        private const val PRESETS = "wr_prompt_bar_presets"
        private const val IMAGES = "wr_prompt_bar_images"
    }
}

internal class PromptBarStyle private constructor(val source: String, val look: PromptBarLook) {
    val design get() = look.layout

    companion object {
        fun parse(source: String): PromptBarStyle? = BarDesign.parse(source)?.let(::fromDesign)

        fun fromDesign(design: BarDesign): PromptBarStyle? {
            val snapshot = design.copy(left = design.left.toList(), right = design.right.toList())
            val source = snapshot.encode().ifEmpty { return null }
            val font = when (design.font) {
                "sans" -> FontFamily.SansSerif
                "mono" -> FontFamily.Monospace
                "serif" -> FontFamily.Serif
                else -> return null
            }
            val frame = PromptBarLook.Frame(
                requireNotNull(hexColor(design.background)), hexColor(design.border),
                design.borderWidth.dp, null, design.radius.dp,
            )
            val look = PromptBarLook(
                requireNotNull(hexColor(design.color)), requireNotNull(hexColor(design.muted)), requireNotNull(hexColor(design.accent)),
                font, design.fontSize.sp, frame, layout = snapshot,
            )
            return PromptBarStyle(source, look)
        }
    }
}
