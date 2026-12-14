package dev.omalauncher.eta

import java.util.UUID
import org.json.JSONObject

internal class EtaAndroidWidgetTools(
    private val foreground: () -> Boolean,
    private val run: suspend (JSONObject, String) -> JSONObject,
) : EtaTools {
    private val owner = UUID.randomUUID().toString()

    override val specs = listOf(EtaToolSpec("android_widgets",
        "Use real Android widgets on existing main grids in the current Android profile. inspect lists grid_pages and occupied cells. " +
            "list finds installed providers by optional query and offset. preview one provider_id to add or one widget_id from inspect to move or resize. " +
            "page is the destination (default active). Omit x/y and w/h for automatic fit or specify zero-based x/y together and sizes in cells. " +
            "Check proposed cell, pixels and empties_source_page. Only apply the plan for a requested change with the launcher visible. " +
            "Android may require binding or setup. On awaiting_user use status with the same plan. Verify placed and in_layout by inspecting again.",
        JSONObject("""
        {"type":"object","additionalProperties":false,"required":["action"],"properties":{
          "action":{"type":"string","enum":["list","inspect","preview","apply","status"]},
          "query":{"type":"string"},"offset":{"type":"integer","minimum":0},"page":{"type":"integer","minimum":1},
          "provider_id":{"type":"string"},"widget_id":{"type":"string"},"plan":{"type":"string"},
          "x":{"type":"integer","minimum":0},"y":{"type":"integer","minimum":0},
          "w":{"type":"integer","minimum":1},"h":{"type":"integer","minimum":1}
        }}
        """)))

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
        if (name != "android_widgets") return etaError("Unknown widget tool.")
        if (arguments.opt("action") == "apply" && !foreground()) return etaError("Bring this chat to the foreground before applying.")
        return try {
            EtaToolResult(run(arguments, owner).toString())
        } catch (failure: IllegalArgumentException) {
            etaError(failure.message ?: "Invalid Android widget plan.")
        }
    }
}
