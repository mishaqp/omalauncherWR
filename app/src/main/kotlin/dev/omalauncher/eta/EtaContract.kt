package dev.omalauncher.eta

import org.json.JSONObject

internal data class EtaConfig(val apiKey: String, val model: String) {
    override fun toString() = "EtaConfig(model=$model)"
}

internal data class EtaMessage(val role: String, val text: String)

internal data class EtaToolSpec(val name: String, val description: String, val parameters: JSONObject)

internal data class EtaToolResult(val text: String, val isError: Boolean = false)

internal interface EtaTools {
    val specs: List<EtaToolSpec>

    suspend fun execute(name: String, arguments: JSONObject): EtaToolResult
}

internal sealed interface EtaEvent {
    data class Text(val delta: String) : EtaEvent
    data class ToolStarted(val name: String) : EtaEvent
    data class ToolFinished(val name: String, val result: EtaToolResult) : EtaEvent
}
