package dev.omalauncher.eta

import dev.omalauncher.linux.ScreenCheck
import dev.omalauncher.linux.ScreenView
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal fun etaAndroidReadIndex(output: JSONObject, find: String?): Set<Int> {
    val nodes = output.getJSONArray("nodes")
    val rows = List(nodes.length()) { nodes.getJSONObject(it) }
    val results = if (find == null) rows else {
        val (exact, others) = rows.partition { node ->
            node.optString("res") == find || listOf("text", "desc", "label").any { node.optString(it).equals(find, true) }
        }
        val matches = exact + others.filter { node ->
            listOf("text", "desc", "label", "res").any { node.optString(it).contains(find, true) }
        }
        output.put("matches", matches.size).put("exact", exact.size)
        matches
    }
    val included = JSONArray()
    val ids = mutableSetOf<Int>()
    val controls = JSONObject()
    var size = 0
    for (node in results) {
        size += node.toString().length + 1
        if (size > 46_000) {
            output.put("cut", true)
            break
        }
        included.put(node)
        val id = node.getInt("id")
        ids += id
        if (node.optBoolean("disabled")) continue
        fun index(name: String) {
            val list = controls.optJSONArray(name) ?: JSONArray().also { controls.put(name, it) }
            if (list.length() < 12) list.put(id)
        }
        if (node.optBoolean("click")) index("tap")
        if (node.optBoolean("edit")) index("edit")
        if (node.optBoolean("scroll")) index("scroll")
        if (node.optBoolean("focused")) index("focused")
        if (node.has("checked")) index("toggle")
        if (node.has("range")) index("range")
    }
    output.put("controls", controls).put("nodes", included)
    return ids
}

internal suspend fun etaAndroidObservation(
    before: ScreenView,
    check: ScreenCheck?,
    read: suspend () -> ScreenView?,
): JSONObject? = withTimeoutOrNull(2_000L) {
    var after = read() ?: return@withTimeoutOrNull null
    repeat(2) {
        val waiting = if (check == null) before == after else check.state(after) == "not_observed"
        if (waiting && !after.cut) {
            delay(150L)
            after = read() ?: return@withTimeoutOrNull null
        }
    }
    val change = etaScreenChange(before, after)
    val result = JSONObject().put("observation", if (change == null) "unchanged" else "changed")
        .putOpt("change", change)
    val state = check?.state(after)
    val prior = check?.state(before)
    if (check != null) {
        result.put("check", JSONObject().put("condition", check.condition)
            .put("before", prior).put("state", state))
    }
    val replan = change == null || change == "partial" || check != null && (state != "matched" || prior != "not_observed")
    result.put("next", if (replan) "read_and_replan" else ANDROID_READ)
}
