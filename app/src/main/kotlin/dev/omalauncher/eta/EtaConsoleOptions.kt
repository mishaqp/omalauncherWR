package dev.omalauncher.eta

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

internal data class EtaConsoleModelOptions(
    val id: String,
    val name: String,
    val reasoning: List<EtaConsoleChoice> = emptyList(),
    val speed: List<EtaConsoleChoice> = emptyList(),
    val defaultReasoning: String? = null,
    val defaultSpeed: String? = null,
)

internal data class EtaConsoleCatalogue(
    val models: List<EtaConsoleModelOptions>,
    val current: EtaConsoleSettings,
    val allowModelSelection: Boolean = true,
) {
    fun model(id: String?) = models.firstOrNull { it.id == (id ?: current.model) }

    fun contains(settings: EtaConsoleSettings): Boolean {
        if (settings.isEmpty) return true
        val offer = model(settings.model) ?: return false
        return (settings.model == null || settings.model == current.model || allowModelSelection) &&
            (settings.reasoning == null || offer.reasoning.any { it.id == settings.reasoning }) &&
            (settings.speed == null || offer.speed.any { it.id == settings.speed })
    }
}

internal fun JSONObject.optionId(key: String) = (opt(key) as? String)?.takeIf {
    it.length in 1..256 && !it.isBlank() && it == it.trim() && it.none(Char::isISOControl)
}

internal fun JSONObject.optionLabel(key: String, limit: Int = 132) = (opt(key) as? String)?.takeIf {
    it.length in 1..limit && it.isNotBlank() && it.none(Char::isISOControl)
}
