package dev.omalauncher.ui.home

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import dev.omalauncher.theme.hexColor

internal class PromptBarSettings(private val prefs: SharedPreferences) {
    var enabled by mutableStateOf(prefs.getBoolean(VISIBLE, true))
        private set
    var custom by mutableStateOf(prefs.getString(STYLE, null)?.let(PromptBarStyle::parse))
        private set

    fun setVisible(visible: Boolean) {
        prefs.edit { putBoolean(VISIBLE, visible) }
        enabled = visible
    }

    fun applyStyle(style: PromptBarStyle?) {
        if (style != null && !enabled) return
        prefs.edit { putString(STYLE, style?.source) }
        custom = style
    }

    private companion object {
        const val VISIBLE = "wr_prompt_bar_visible"
        const val STYLE = "wr_prompt_bar_style_v1"
    }
}

internal class PromptBarStyle private constructor(val source: String, val look: PromptBarLook) {
    companion object {
        private val property = Regex(""""([a-zA-Z]+)"\s*:\s*("[#a-zA-Z0-9]+"|0|[1-9][0-9]?)""")
        private val rgb = Regex(""""#[a-fA-F0-9]{6}"""")
        private val keys = setOf("background", "color", "muted", "accent", "border", "borderWidth", "radius", "fontSize", "font")

        fun parse(source: String): PromptBarStyle? {
            if (source.length !in 2..1024) return null
            val body = source.trim()
            if (!body.startsWith('{') || !body.endsWith('}')) return null
            val fields = mutableMapOf<String, String>()
            for (field in body.substring(1, body.lastIndex).split(',', limit = keys.size + 1)) {
                val match = property.matchEntire(field.trim()) ?: return null
                val (key, value) = match.destructured
                if (key !in keys || fields.put(key, value) != null) return null
            }
            if (fields.keys != keys) return null
            fun color(key: String) = fields.getValue(key).takeIf(rgb::matches)?.let { hexColor(it.trim('"')) }
            fun number(key: String, range: IntRange) = fields.getValue(key).toIntOrNull()?.takeIf { it in range }
            val background = color("background") ?: return null
            val light = background.luminance() + 0.05f
            fun readable(key: String, minimum: Float) = color(key)?.takeIf {
                val ink = it.luminance() + 0.05f
                maxOf(ink, light) >= minimum * minOf(ink, light)
            }
            val frame = PromptBarLook.Frame(background, color("border") ?: return null,
                (number("borderWidth", 0..3) ?: return null).dp, null, (number("radius", 0..32) ?: return null).dp)
            val font = when (fields["font"]?.trim('"')) {
                "sans" -> FontFamily.SansSerif
                "mono" -> FontFamily.Monospace
                "serif" -> FontFamily.Serif
                else -> return null
            }
            val look = PromptBarLook(readable("color", 4.5f) ?: return null,
                readable("muted", 3f) ?: return null, readable("accent", 3f) ?: return null,
                font, (number("fontSize", 12..22) ?: return null).sp, frame)
            return PromptBarStyle(keys.joinToString(",", "{", "}") { "\"$it\":${fields.getValue(it)}" }, look)
        }
    }
}
