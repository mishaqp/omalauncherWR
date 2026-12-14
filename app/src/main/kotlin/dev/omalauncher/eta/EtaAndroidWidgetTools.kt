package dev.omalauncher.eta

import dev.omalauncher.appwidgets.NativeWidgetRequest
import dev.omalauncher.appwidgets.PlacementState
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal class EtaAndroidWidgetTools(
    private val foreground: () -> Boolean,
    private val waitForWindow: (suspend (String, String) -> Boolean)? = null,
    private val run: suspend (NativeWidgetRequest, String) -> JSONObject,
) : EtaTools {
    private val owner = UUID.randomUUID().toString()

    override val specs = listOf(EtaToolSpec("android_widgets",
        "Real Android widgets on existing main grids in the current profile. Always send action. Omit unused fields. " +
            "inspect takes only optional page and shows placed tiles. list takes optional page, query and offset to find installed providers. " +
            "preview needs provider_id from list to add, or widget_id from inspect to move or resize. Optional page defaults to active. " +
            "Set x and y together (zero based). Omit w or h for automatic sizing. Check cell, pixels and empties_source_page. " +
            "Use only action and plan for apply or status. Apply once per requested change in foreground. " +
            "next_read suggests a read on this tool. For awaiting_user, wait for Android setup before checking status.",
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
        val request = try {
            NativeWidgetRequest.parse(arguments)
        } catch (failure: IllegalArgumentException) {
            val page = (arguments.opt("page") as? Int)?.takeIf { it > 0 }
            val examples = JSONArray().put(read("inspect", page)).put(read("list", page))
            return etaError(JSONObject().put("code", "INVALID_WIDGET_ARGUMENTS").put("error", failure.message)
                .put("examples", examples).put("hint", "No action ran. Use integer page and cell values. Omit unused fields, including nulls. " +
                    "The examples read the active grid when page is omitted. For apply or status send only action and plan.").toString())
        }
        return try {
            if (request.action == "apply") {
                val ready = waitForWindow?.invoke(owner, requireNotNull(request.plan)) ?: foreground()
                if (!ready || !foreground()) return etaError("Reopen this chat and check status before applying. No new action started.")
            }
            val result = run(request, owner)
            val page = result.opt("page") as? Int
            val next = when {
                request.action == "list" && result.has("next_offset") ->
                    read("list", page).put("offset", result.getInt("next_offset")).putOpt("query", request.query.takeIf { it.isNotEmpty() })
                result.opt("status") == PlacementState.Waiting.wire ->
                    JSONObject().put("action", "status").put("plan", result.getString("plan"))
                result.opt("status") == PlacementState.Placed.wire || result.opt("status") == PlacementState.Stale.wire ->
                    read("inspect", page)
                else -> null
            }
            EtaToolResult(result.putOpt("next_read", next).toString())
        } catch (failure: IllegalArgumentException) {
            etaError(failure.message ?: "Invalid Android widget plan.")
        }
    }

    private fun read(action: String, page: Int?) = JSONObject().put("action", action).putOpt("page", page)
}
