package dev.omalauncher.eta

import dev.omalauncher.widgets.Screen
import org.json.JSONObject

internal data class EtaChatFocus(val target: String?, val screen: String?, val page: Int?) {
    fun apply(entry: EtaLaunchContext): EtaLaunchContext = if (target == null) EtaLaunchContext.Settings else
        entry.copy(origin = EtaEntryOrigin.Widget, target = target, screen = screen, page = page)

    fun encode(): String = JSONObject().put("target", target ?: JSONObject.NULL)
        .putOpt("screen", screen).putOpt("page", page).toString()

    companion object {
        val Current = EtaChatFocus(null, null, null)

        fun decode(raw: String?): EtaChatFocus? = raw?.let { text ->
            runCatching {
                val value = JSONObject(text)
                val target = value.opt("target") as? String ?: return@runCatching Current
                val screen = Screen.entries.firstOrNull { it.key == value.optString("screen") }?.key ?: return@runCatching null
                if (!EtaOwlFiles.validName(target) &&
                    !(target.startsWith("kwgt:") && target.substringAfter(':').toIntOrNull()?.let { it > 0 } == true)
                ) return@runCatching null
                EtaChatFocus(target, screen, value.getInt("page"))
            }.getOrNull()
        }
    }
}

internal data class EtaChatFocusChoice(val focus: EtaChatFocus, val name: String?)

internal enum class EtaHistoryStatus { Running, Waiting, Ready }
