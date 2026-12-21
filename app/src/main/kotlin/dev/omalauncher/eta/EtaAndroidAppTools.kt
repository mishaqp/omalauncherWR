package dev.omalauncher.eta

import android.app.KeyguardManager
import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidAppCatalog.Dispatch
import org.json.JSONArray
import org.json.JSONObject

internal class EtaAndroidAppTools(private val runtime: Runtime, private val context: Context) : EtaTools {
    override val specs = listOf(
        EtaToolSpec("android_list_apps", "Search Android applications installed and visible to this launcher. Use the exact returned ID to distinguish profiles.",
            JSONObject("""{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""")),
        EtaToolSpec("android_open_app", "Ask Android to open the installed launcher activity with the exact ID returned by android_list_apps. For in-app work use android_screen_read if available.",
            JSONObject("""{"type":"object","properties":{"id":{"type":"string"}},"required":["id"],"additionalProperties":false}""")),
    )

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
        val apps = runtime.androidApps
        if (!apps.listed) return etaError("Android is still loading its list of launchable apps.")
        return when (name) {
            "android_list_apps" -> {
                val query = (arguments.opt("query") as? String)?.trim()
                if (!arguments.only("query") || query.isNullOrEmpty() || query.length > 200) return etaError("Give an app name or package to search for.")
                val matches = apps.apps.filter { it.label.contains(query, true) || it.key.contains(query, true) }
                val rows = matches.take(40).map {
                    JSONObject().put("id", it.key).put("package", it.component.packageName).put("label", it.spoken)
                        .put("profile", it.profile ?: JSONObject.NULL)
                }
                EtaToolResult(JSONObject().put("apps", JSONArray(rows)).put("total", matches.size).toString())
            }
            "android_open_app" -> {
                val id = arguments.opt("id") as? String
                if (!arguments.only("id") || id.isNullOrBlank() || id.length > 512) return etaError("Use an exact ID from android_list_apps.")
                if (context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) return etaError("Open this chat on the unlocked phone first.")
                val app = apps.apps.firstOrNull { it.key == id } ?: return etaError("The matching Android launcher activity is not currently installed or visible.")
                when (apps.dispatch(app)) {
                    Dispatch.Requested -> EtaToolResult(JSONObject().put("launchRequested", id).put("package", app.component.packageName)
                        .put("label", app.spoken).toString())
                    Dispatch.ProfilePaused -> etaError("That Android profile is paused. Resume it before launching its apps.")
                    Dispatch.Failed -> EtaToolResult("Android could not confirm the launch request.", isError = true, outcomeUnknown = true)
                }
            }
            else -> etaError("Unknown Android app tool.")
        }
    }
}
