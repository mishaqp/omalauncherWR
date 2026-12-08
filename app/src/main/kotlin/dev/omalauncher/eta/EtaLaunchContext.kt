package dev.omalauncher.eta

import org.json.JSONObject

internal enum class EtaEntryOrigin { Settings, Home, Widget, WidgetError }

internal data class EtaLaunchContext(
    val origin: EtaEntryOrigin,
    val target: String?,
    val screen: String?,
    val page: Int?,
) {
    fun snapshot(liveScreen: String, livePage: Int, theme: String?, archRunning: Boolean, archWorkspace: String? = null): JSONObject = JSONObject()
        .put("origin", origin.name.lowercase())
        .put("target", target ?: JSONObject.NULL)
        .put("entryScreen", screen ?: JSONObject.NULL)
        .put("entryPage", page ?: JSONObject.NULL)
        .put("liveScreen", liveScreen)
        .put("livePage", livePage)
        .put("theme", theme ?: JSONObject.NULL)
        .put("archRunning", archRunning)
        .put("archWorkspace", archWorkspace ?: JSONObject.NULL)

    companion object {
        val Settings = EtaLaunchContext(EtaEntryOrigin.Settings, null, null, null)
    }
}
