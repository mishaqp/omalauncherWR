package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal const val LAYOUT_VERSION = 3
internal const val LEGACY_PAGE = "hyprland"
internal const val PAGE_ID = "page-id"

internal fun hasLegacyPages(text: String?): Boolean {
    if (text == null || LEGACY_PAGE !in text) return false
    val table = runCatching { Toml.parse(text) }.getOrNull() ?: return true
    return table.any { (key, pages) ->
        (key == "page" || key.endsWith(".page")) && pages is List<*> &&
            pages.any { it is Map<*, *> && LEGACY_PAGE in it }
    }
}

internal class PageIds {
    private val seen = HashSet<String>()
    private val valid = Regex("[a-zA-Z0-9_-]{1,80}")
    val retired = HashSet<String>()
    var cacheComplete = false
        private set
    var oldCache = false
        private set
    var legacy = false
        private set

    private fun unique(raw: Any?): String =
        (raw as? String)?.takeIf { valid.matches(it) && seen.add(it) } ?: UUID.randomUUID().toString().also(seen::add)

    private fun restore(raw: Any?): String {
        legacy = true
        val old = raw as? Map<*, *>
        val id = unique(old?.get("id"))
        if (old?.get("enabled") != false) retired += id
        return id
    }

    fun read(page: Map<*, *>): String? =
        if (LEGACY_PAGE in page) restore(page[LEGACY_PAGE]) else page[PAGE_ID]?.let(::unique)

    fun cache(raw: String?): JSONObject? {
        var complete = true
        val cached = Versioned.read(raw, LAYOUT_VERSION) { from, data ->
            oldCache = true
            if (from == 2 && data is JSONObject) {
                for (screen in Screen.entries) {
                    val suffix = if (screen == Screen.MAIN) "" else "_${screen.key}"
                    val value = data.remove(LEGACY_PAGE + suffix) as? String ?: continue
                    legacy = true
                    val ids = JSONObject()
                    val rows = runCatching { Toml.parse(value) }.getOrNull()
                    if (rows == null) {
                        complete = false
                        continue
                    }
                    for ((key, record) in rows) {
                        val page = key.removePrefix("p").toIntOrNull()?.takeIf { it > 0 } ?: continue
                        ids.put(page.toString(), restore(record))
                    }
                    data.put("page_ids$suffix", ids)
                }
            }
            data
        } as? JSONObject
        cacheComplete = complete && cached?.optJSONObject("pages") != null && cached.optJSONObject("cells") != null
        return cached
    }
}

internal fun migratedHome(home: Int, pages: Collection<Int>, ids: Map<Int, String>, retired: Set<String>): Int {
    val selected = pages.filter { it >= home }.minOrNull() ?: pages.maxOrNull() ?: return 1
    if (ids[selected] !in retired) return home
    val ordinary = pages.filterNot { ids[it] in retired }
    return ordinary.filter { it > 0 }.minOrNull() ?: ordinary.maxOrNull() ?: 1
}

internal fun archiveLayout(dir: File, cache: String?, layout: String?) {
    fun preserve(text: String, extension: String) {
        val bytes = text.toByteArray()
        val target = File(dir, "layout-${sha256Hex(bytes)}.$extension")
        if (!target.isFile || !target.readBytes().contentEquals(bytes)) writeAtomically(target, bytes)
    }
    cache?.let { preserve(it, "json") }
    layout?.let { preserve(it, "toml") }
}
