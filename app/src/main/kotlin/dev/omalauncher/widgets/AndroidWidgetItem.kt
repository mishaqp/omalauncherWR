package dev.omalauncher.widgets

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONObject

data class AndroidWidgetItem(
    override val key: String,
    val provider: String,
    val profile: Long,
    override val page: Int,
    override val size: Pair<Int, Int>,
    override val minSize: Pair<Int, Int> = 1 to 1,
) : HomeItem {
    internal fun valid() = validWidgetSlot(key, provider, profile) &&
        size.first in 1..20 && size.second in 1..4096 && minSize.first in 1..20 && minSize.second in 1..4096
}

data class AndroidWidgetTile(
    val key: String,
    val provider: String,
    val profile: Long,
    override val cell: Cell? = null,
) : Tile

private val slotPattern = Regex("native:[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")
private val packagePart = Regex("[a-zA-Z][a-zA-Z0-9_]*")
private val classPart = Regex("""[\p{L}_$][\p{L}\p{N}_$]*""")

internal fun validWidgetSlot(key: String, provider: String, profile: Long): Boolean {
    if (profile < 0 || !slotPattern.matches(key) || provider.length !in 3..1024 || '/' !in provider) return false
    return provider.substringBefore('/').split('.').all(packagePart::matches) &&
        provider.substringAfter('/').removePrefix(".").split('.').all(classPart::matches)
}

internal fun readWidgetGrid(text: String?): JSONObject? =
    Versioned.read(text, GRID_VERSION) { from, data ->
        require(from == 1)
        (data as JSONObject).put("androidWidgets", JSONObject())
    } as? JSONObject

internal const val GRID_VERSION = 2

internal fun JSONObject.androidWidgetSlots(): Map<String, AndroidWidgetItem> =
    optJSONObject("androidWidgets")?.mapEntries { key, entry ->
        AndroidWidgetItem(
            key,
            entry.getString("provider"),
            entry.getLong("profile"),
            1,
            entry.getInt("width") to entry.getInt("height"),
            entry.getInt("minWidth") to entry.getInt("minHeight"),
        ).takeIf { it.valid() }
    }.orEmpty()

internal fun JSONObject.putWidgetSlots(items: Collection<AndroidWidgetItem>) {
    val slots = JSONObject()
    for (item in items) {
        slots.put(item.key, JSONObject()
            .put("provider", item.provider)
            .put("profile", item.profile)
            .put("width", item.size.first)
            .put("height", item.size.second)
            .put("minWidth", item.minSize.first)
            .put("minHeight", item.minSize.second))
    }
    put("androidWidgets", slots)
}
