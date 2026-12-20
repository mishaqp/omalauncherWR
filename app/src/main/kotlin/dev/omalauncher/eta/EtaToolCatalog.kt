package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_LOAD_TOOLS = "load_tools"

private enum class EtaBundle(val id: String, val hint: Regex) {
    Arch("arch", Regex("""(?i)\b(arch|linux|git|code|files?|shell|build|repo\w*|terminal|project|folder|command|test|proot|npm|python|wayland|bash)\b|терминал|проект|код|файл|папк|каталог|сборк|репозитор|пакет|команд|линукс""")),
    Owl("owl", Regex("""(?i)owl|widget|home page|desktop|виджет|рабочий стол|страниц|обои|обоев""")),
    Screen("android_screen", Regex("""(?i)screen|display|android|tap|click|swipe|экран|нажм|андроид|свайп|прокрут|открой|отправь""")),
}

internal class EtaToolCatalog(private val all: List<EtaToolSpec>, prompt: String, full: Boolean, archProject: Boolean = false) {
    private val groups = all.groupBy { tool -> EtaBundle.entries.find { tool.name.startsWith(it.id + "_") } }
    private val available = groups.keys.filterNotNull()
    private val active = available.filterTo(mutableSetOf()) {
        full || available.size < 2 || archProject && it == EtaBundle.Arch || it.hint.containsMatchIn(prompt)
    }
    private val loader by lazy {
        val names = available.joinToString("; ") { group ->
            group.id + ": " + groups.getValue(group).joinToString(", ") { it.name }
        }
        EtaToolSpec(ETA_LOAD_TOOLS, "Before using a missing operation load its tool group. Only lists schemas for the following rounds. " +
            "Grants no permissions. $names", JSONObject("""{"type":"object","properties":{"groups":{"type":"array",
                "items":{"type":"string"},"minItems":1}},"required":["groups"],"additionalProperties":false}""").apply {
                getJSONObject("properties").getJSONObject("groups").getJSONObject("items").put("enum", JSONArray(available.map { it.id }))
            })
    }

    var specs = offered()
        private set

    private fun offered(): List<EtaToolSpec> =
        if (active.size == available.size) all else all.filter { spec -> available.none { it !in active && spec.name.startsWith(it.id + "_") } } + loader

    fun load(args: JSONObject): EtaToolResult {
        val ids = args.optJSONArray("groups") ?: return etaError("Expected groups")
        if (args.length() != 1 || ids.length() !in 1..available.size) return etaError("Invalid group list")
        val requested = (0 until ids.length()).map { i ->
            available.singleOrNull { it.id == ids.opt(i) } ?: return etaError("Unavailable tool group")
        }
        if (requested.distinct().size != requested.size) return etaError("Duplicate group")
        if (active.addAll(requested)) specs = offered()
        val names = requested.flatMap { groups.getValue(it) }.map { it.name }
        return EtaToolResult(JSONObject().put("available_next_round", JSONArray(names)).toString())
    }
}
