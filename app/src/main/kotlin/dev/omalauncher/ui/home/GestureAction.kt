package dev.omalauncher.ui.home

import dev.omalauncher.system.SystemGesture
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.json.JSONTokener

internal sealed interface GestureAction {
    val id: String

    data class System(val gesture: SystemGesture) : GestureAction {
        override val id get() = gesture.id
    }

    data class App(override val id: String) : GestureAction {
        fun <T> resolve(catalog: Map<String, T>) = catalog[id.removePrefix("a:")]
    }

    fun enabled(systemEnabled: Boolean) = takeIf { this is App || systemEnabled }

    fun stored(): String = when (this) {
        is System -> id
        is App -> Versioned.write(VERSION, JSONObject().put("app", id))
    }

    companion object {
        private const val VERSION = 1

        fun application(key: String): App? {
            if (!key.startsWith("a:") || key.length > 2048) return null
            val component = key.removePrefix("a:")
            if (component.any { it == ':' || it.isWhitespace() || it.isISOControl() }) return null
            return if (studioAndroidTarget(component) != null) App(key) else null
        }

        fun read(saved: String?): GestureAction? {
            SystemGesture.named(saved)?.let { return System(it) }
            if (saved == null || !saved.startsWith('{') || saved.length > 8192) return null
            return runCatching {
                val reader = JSONTokener(saved)
                val root = reader.nextValue() as JSONObject
                if (root.opt("v") != VERSION || reader.nextClean() != '\u0000') return null
                val data = Versioned.read(saved, VERSION) as JSONObject
                application(data.get("app") as String)
            }.getOrNull()
        }
    }
}
