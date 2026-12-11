package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal data class EtaConsoleSettings(
    val model: String? = null,
    val reasoning: String? = null,
    val speed: String? = null,
) {
    val isEmpty get() = model == null && reasoning == null && speed == null

    fun encode(): JSONObject = JSONObject().put("model", model).put("reasoning", reasoning).put("speed", speed)

    companion object {
        fun decode(value: JSONObject?) = EtaConsoleSettings(
            value?.optionId("model"),
            value?.optionId("reasoning"),
            value?.optionId("speed"),
        )
    }
}

internal data class EtaConsoleChoice(val id: String, val name: String, val description: String? = null)

internal data class EtaConsoleFavorite(val agent: EtaConsoleAgent, val settings: EtaConsoleSettings)

internal fun encodeEtaConsoleFavorites(favorites: List<EtaConsoleFavorite>): String =
    JSONArray(favorites.map { JSONObject().put("agent", it.agent.bin).put("settings", it.settings.encode()) }).toString()

internal fun decodeEtaConsoleFavorites(text: String?): List<EtaConsoleFavorite> = runCatching {
    val rows = JSONArray(text ?: "[]")
    (0 until rows.length()).mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        val agent = EtaConsoleAgent.entries.firstOrNull { it.bin == row.optString("agent") } ?: return@mapNotNull null
        val settings = EtaConsoleSettings.decode(row.optJSONObject("settings"))
        EtaConsoleFavorite(agent, settings).takeIf { settings.model != null }
    }.distinct()
}.getOrDefault(emptyList())

internal data class EtaConsoleModelOptions(
    val id: String,
    val name: String,
    val reasoning: List<EtaConsoleChoice> = emptyList(),
    val speed: List<EtaConsoleChoice> = emptyList(),
    val defaultReasoning: String? = null,
    val defaultSpeed: String? = null,
    val imageInput: Boolean? = null,
) {
    fun supports(settings: EtaConsoleSettings): Boolean =
        (settings.reasoning == null || reasoning.any { it.id == settings.reasoning }) &&
            (settings.speed == null || speed.any { it.id == settings.speed })
}

internal data class EtaConsoleCatalogue(
    val models: List<EtaConsoleModelOptions>,
    val current: EtaConsoleSettings,
    val allowModelSelection: Boolean = true,
    val imageInput: Boolean? = null,
    val sessionReasoning: List<EtaConsoleChoice>? = null,
    val defaultModel: String? = null,
) {
    fun model(id: String?) = models.firstOrNull { it.id == (id ?: current.model) }

    fun contains(settings: EtaConsoleSettings): Boolean {
        if (settings.isEmpty) return true
        val offer = model(settings.model) ?: return false
        return (settings.model == null || settings.model == current.model || allowModelSelection) && offer.supports(settings)
    }

    fun favoriteSettings(requested: EtaConsoleSettings): EtaConsoleSettings? {
        val offer = model(requested.model) ?: return null
        if (!contains(requested)) return null
        val active = current.takeIf { it.model == offer.id }
        val reasoning = requested.reasoning ?: active?.reasoning ?: offer.defaultReasoning
        val speed = requested.speed ?: active?.speed ?: offer.defaultSpeed
        return EtaConsoleSettings(
            offer.id,
            reasoning?.takeIf { value -> offer.reasoning.any { it.id == value } },
            speed?.takeIf { value -> offer.speed.any { it.id == value } },
        )
    }
}

internal fun JSONObject.optionId(key: String) = (opt(key) as? String)?.takeIf(::etaConsoleOptionIdValid)

internal fun etaConsoleOptionIdValid(value: String) =
    value.length in 1..256 && !value.isBlank() && value == value.trim() && value.none(Char::isISOControl)

internal fun JSONObject.optionLabel(key: String, limit: Int = 132) = (opt(key) as? String)?.takeIf {
    it.length in 1..limit && it.isNotBlank() && it.none(Char::isISOControl)
}
