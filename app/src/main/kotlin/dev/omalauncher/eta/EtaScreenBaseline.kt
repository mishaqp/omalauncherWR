package dev.omalauncher.eta

import dev.omalauncher.linux.ScreenControl
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

internal fun etaResumeGrant(previous: EtaAppGrant?, name: String, trusted: EtaAppGrant?, readable: Boolean) =
    trusted?.takeIf { readable && (name == ANDROID_READ || it == previous) }

internal class EtaScreenBaseline(output: JSONObject, control: ScreenControl) {
    private val source = WeakReference(control)
    private val frame = output.getString("frame")
    private val app = output.getString("app")
    private val nodes = buildMap {
        val rows = output.getJSONArray("nodes")
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            put(row.getInt("id"), row.toString())
        }
    }

    fun response(full: JSONObject, since: String?, prior: EtaScreenBaseline?): String {
        val body = full.toString()
        if (prior == null || since != prior.frame || app != prior.app || prior.source.get() !== source.get()) return body
        val changed = JSONArray()
        val rows = full.getJSONArray("nodes")
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val id = row.getInt("id")
            if (nodes[id] != prior.nodes[id]) changed.put(row)
        }
        val diff = JSONObject().put("since", since).put("removed", JSONArray(prior.nodes.keys.filterNot(nodes::containsKey)))
        full.keys().forEach { key -> if (key != "nodes") diff.put(key, full.get(key)) }
        val text = diff.put("nodes", changed).toString()
        return if (text.length < body.length) text else body
    }
}
