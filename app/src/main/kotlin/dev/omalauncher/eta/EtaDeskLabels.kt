package dev.omalauncher.eta

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import org.json.JSONArray

@Composable
internal fun etaDeskLabel(key: String): String {
    val label = when (key.lowercase()) {
        "oml" -> R.string.eta_desk_oml
        "terminal" -> R.string.activity_terminal
        "linux" -> R.string.activity_linux
        "web" -> R.string.eta_desk_web
        "owl" -> R.string.eta_chat_capture_crop
        "folder" -> R.string.home_folder
        "shortcut" -> R.string.eta_desk_shortcut
        "app" -> R.string.activity_app
        "profile" -> R.string.eta_desk_profile
        "create" -> R.string.eta_screen_add
        "pin" -> R.string.eta_personal_pin
        "development" -> R.string.eta_ws_development
        "battery" -> R.string.eta_ws_battery
        "name" -> R.string.eta_desk_name
        "value" -> R.string.eta_desk_value
        "apps" -> R.string.store_kind_apps
        "w" -> R.string.eta_desk_width
        "h" -> R.string.eta_desk_height
        "kind" -> R.string.eta_desk_kind
        "url" -> R.string.eta_desk_url
        "eta" -> R.string.eta_surface_name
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
        key == "kind" -> etaDeskLabel(raw)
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
