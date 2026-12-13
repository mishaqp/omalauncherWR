package dev.omalauncher.ui.home

import android.content.Context
import android.content.SharedPreferences
import dev.omalauncher.storage.DesktopSwap
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.system.SystemSafety
import dev.omalauncher.theme.Style
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.HomeStore
import org.json.JSONObject

internal object DesktopGestures {
    private val keys = listOf(Style.SWIPE_UP.key, Style.SWIPE_DOWN.key, Style.DOUBLE_TAP.key)

    fun capture(context: Context): String {
        val prefs = SystemSafety.prefs(context)
        return encode(keys.mapNotNull { key ->
            prefs.getString(Gestures.SYSTEM_PREFIX + key, null)?.let { key to it }
        }.toMap())
    }

    fun encode(values: Map<String, String>): String {
        val data = JSONObject()
        for (key in keys) GestureAction.read(values[key])?.let { data.put(key, it.stored()) }
        return Versioned.write(1, data)
    }

    fun decode(text: String): Map<String, String> {
        require(text.length <= 32768 && text.count { it == '[' || it == '{' } <= 12)
        val data = Versioned.read(text, 1) as JSONObject
        val values = data.keys().asSequence().associateWith { data.get(it) as String }
        require(text == encode(values))
        return values
    }

    fun swap(context: Context) = DesktopSwap(
        context.filesDir, context.noBackupFilesDir.resolve("oml-desktop"), { capture(context) },
    ) { text ->
        val values = decode(text)
        SystemSafety.prefs(context).commitChecked {
            for (key in keys) putString(Gestures.SYSTEM_PREFIX + key, values[key])
        }
        LauncherData.prefs(context).commitChecked {
            remove(HomeStore.WRITTEN)
            putBoolean(HomeStore.TRANSFER, true)
        }
    }

    private fun SharedPreferences.commitChecked(change: SharedPreferences.Editor.() -> Unit) {
        val editor = edit()
        editor.change()
        check(editor.commit())
    }
}
