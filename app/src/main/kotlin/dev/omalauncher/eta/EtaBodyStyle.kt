package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal fun formatEtaToolOutput(text: String): String = runCatching {
    when (text.firstOrNull { !it.isWhitespace() }) {
        '{' -> JSONObject(text).toString(2)
        '[' -> JSONArray(text).toString(2)
        else -> text
    }
}.getOrDefault(text)
