package dev.omalauncher.eta

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import org.json.JSONArray

@Composable
internal fun etaDeskLabel(key: String): String {
    val label = when (key.lowercase()) {
        "oml" -> R.string.hypr_page_oml
        "hyprland" -> R.string.eta_desk_hypr
        "terminal" -> R.string.window_terminal
        "files" -> R.string.window_files
        "music" -> R.string.window_music
        "agent", "eta" -> R.string.eta_surface_name
        "android" -> R.string.hypr_android_app
        "linux" -> R.string.hypr_linux_app
        "web" -> R.string.hypr_web
        "owlapp" -> R.string.hypr_owl_app
        "owl" -> R.string.hypr_owl
        "folder" -> R.string.home_folder
        "shortcut" -> R.string.hypr_shortcut
        "app" -> R.string.activity_app
        "profile" -> R.string.hypr_motion_profile
        "create" -> R.string.eta_screen_add
        "pin" -> R.string.eta_personal_pin
        "move" -> R.string.hypr_move_desk
        "open" -> R.string.eta_ws_open
        "return" -> R.string.eta_desk_return
        "save_preset" -> R.string.eta_desk_save
        "development" -> R.string.eta_ws_development
        "battery" -> R.string.eta_ws_battery
        "add" -> R.string.window_add
        "style" -> R.string.hypr_motion_style
        "resize" -> R.string.window_resize
        "hide" -> R.string.window_hide
        "show" -> R.string.window_show
        "focus" -> R.string.window_focus
        "zoom" -> R.string.eta_desk_zoom
        "swap" -> R.string.window_swap
        "tile" -> R.string.hypr_tile_window
        "float" -> R.string.hypr_float_window
        "split" -> R.string.eta_desk_split
        "name" -> R.string.hypr_editor_name
        "value" -> R.string.eta_desk_value
        "apps" -> R.string.store_kind_apps
        "slot" -> R.string.eta_desk_window
        "to" -> R.string.eta_desk_destination
        "target" -> R.string.eta_desk_target
        "divider" -> R.string.eta_desk_divider
        "ratio" -> R.string.eta_desk_ratio
        "side" -> R.string.eta_desk_side
        "left" -> R.string.editor_key_left
        "right" -> R.string.editor_key_right
        "top" -> R.string.hypr_controls_top
        "bottom" -> R.string.hypr_controls_bottom
        "w" -> R.string.eta_desk_width
        "h" -> R.string.hypr_controls_height
        "kind" -> R.string.eta_desk_kind
        "preset" -> R.string.eta_desk_preset
        "layout" -> R.string.hypr_editor_layout
        "grid" -> R.string.hypr_editor_grid
        "master" -> R.string.hypr_editor_master
        "dwindle" -> R.string.hypr_editor_dwindle
        "border" -> R.string.style_border_width
        "gap" -> R.string.hypr_gap
        "radius" -> R.string.hypr_radius
        "opacity" -> R.string.hypr_opacity
        "decorated" -> R.string.hypr_controls_decorated
        "dock" -> R.string.hypr_dock
        "bar" -> R.string.hypr_editor_bar
        "true" -> R.string.style_on
        "false" -> R.string.style_off
        "url" -> R.string.eta_desk_url
        else -> return key
    }
    return stringResource(label)
}

internal fun etaDeskReviewField(value: String): String = buildString {
    for (ch in value) {
        if (ch.isISOControl() || ch in '\u202a'..'\u202e' || ch in '\u2066'..'\u2069' || ch in '\u2028'..'\u2029') {
            append("\\u")
            append(ch.code.toString(16).padStart(4, '0'))
        } else append(ch)
    }
}

@Composable
private fun deskPart(key: String, data: Any): String {
    if (key == "page") {
        val page = data.toString().toIntOrNull()
        if (page != null) return if (page == 0) stringResource(R.string.eta_desk_new)
            else stringResource(R.string.eta_ws_page, page)
    }
    val raw = etaDeskReviewField(data.toString())
    val value = when {
        data is Boolean || key == "kind" || key == "layout" || key == "side" -> etaDeskLabel(raw)
        data is JSONArray && data.length() > 0 -> (0 until data.length()).joinToString(", ") {
            etaDeskReviewField(data.get(it).toString())
        }
        else -> raw
    }
    return etaDeskLabel(etaDeskReviewField(key)) + " · " + value
}

@Composable
internal fun etaDeskSummary(actions: JSONArray): String {
    val lines = mutableListOf<String>()
    for (i in 0 until actions.length()) {
        val act = actions.getJSONObject(i)
        val operation = if (act.optString("op") == "owl") R.string.eta_ws_source else null
        val title = if (operation != null) stringResource(operation) else etaDeskLabel(act.optString("op"))
        val parts = mutableListOf<String>()
        val keys = act.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key != "op" && key != "source") parts += deskPart(key, act.get(key))
        }
        val text = if (actions.length() > 1) (i + 1).toString() + ". " + title else title
        lines += if (parts.isEmpty()) text else text + "\n" + parts.joinToString("   ")
    }
    return lines.joinToString("\n\n")
}
