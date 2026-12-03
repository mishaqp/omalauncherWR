package dev.omalauncher.widgets

import android.content.ComponentName
import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.mutableStateListOf
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import org.json.JSONArray
import org.json.JSONObject

data class AndroidWidget(
    val id: Int,
    override val page: Int,
    val provider: ComponentName,
    val label: String,
    override val size: Pair<Int, Int>,
    override val minSize: Pair<Int, Int>,
    val faceLayer: Boolean = false,
    val hiddenLayerScreens: Set<Screen> = emptySet(),
) : HomeItem {
    override val key get() = keyOf(id)

    companion object {
        fun keyOf(id: Int) = "appwidget:$id"
    }
}

internal val HomeItem.isFaceLayer get() = this is AndroidWidget && faceLayer

@MainThread
class AndroidWidgets(context: Context, private val layout: WidgetLayout) {
    private val prefs = context.getSharedPreferences("app_widgets", Context.MODE_PRIVATE)
    private val placements = mutableStateListOf<AndroidWidget>()
    val items: List<AndroidWidget> get() = placements
    val ids get() = placements.mapTo(HashSet()) { it.id }
    var onSave: () -> Unit = {}
    var onDelete: (AndroidWidget) -> Unit = {}

    init {
        val array = Versioned.read(prefs.getString(ITEMS, null), VERSION) { from, data ->
            if (from == 1) data else error("unknown Android widget data version $from")
        } as? JSONArray
        placements += array?.mapObjects { o ->
            val id = o.getInt("id").takeIf { it != 0 } ?: return@mapObjects null
            val provider = ComponentName.unflattenFromString(o.getString("provider")) ?: return@mapObjects null
            val width = o.optInt("w", 2).coerceAtLeast(1)
            val height = o.optInt("h", 2).coerceAtLeast(1)
            AndroidWidget(
                id, o.optInt("page", 1), provider, o.optString("label").ifEmpty { provider.shortClassName.substringAfterLast('.') },
                width to height, o.optInt("minW", 1).coerceIn(1, width) to o.optInt("minH", 1).coerceIn(1, height),
                o.optBoolean("faceLayer", false), Screen.entries.filterTo(HashSet()) { screen ->
                    o.optJSONArray("hiddenLayerScreens")?.let { names -> (0 until names.length()).any { names.optString(it) == screen.key } } == true
                },
            )
        }.orEmpty().distinctBy { it.id }
    }

    fun onGrid(screen: Screen = layout.screen): List<AndroidWidget> {
        if (screen == Screen.MAIN) return items
        layout.pageStamp
        return placements.filterNot { screen in it.hiddenLayerScreens }.map { it.copy(page = layout.page(it.key, screen) ?: screen.fromMain(it.page)) }
    }

    fun add(widget: AndroidWidget, screen: Screen = layout.screen, mainPage: Int = 1, otherPages: Map<Screen, Int> = emptyMap()): Boolean {
        val existing = placements.firstOrNull { it.id == widget.id }
        if (existing != null) return existing.provider == widget.provider
        val main = if (screen == Screen.MAIN) widget else widget.copy(page = mainPage)
        val next = placements + main
        if (!save(next)) return false
        placements += main
        if (screen != Screen.MAIN) layout.setPage(widget.key, widget.page, screen)
        for ((target, page) in otherPages) if (target != screen && target != Screen.MAIN) layout.setPage(widget.key, page, target)
        onSave()
        return true
    }

    fun move(key: String, page: Int, screen: Screen = layout.screen) {
        val i = placements.indexOfFirst { it.key == key }
        if (i < 0) return
        if (screen != Screen.MAIN) {
            if (screen in placements[i].hiddenLayerScreens) {
                val next = placements.toMutableList()
                next[i] = next[i].copy(hiddenLayerScreens = next[i].hiddenLayerScreens - screen)
                if (!save(next)) return
                placements[i] = next[i]
            }
            layout.setPage(key, page, screen)
        } else {
            val next = placements.toMutableList()
            next[i] = next[i].copy(page = page)
            if (!save(next)) return
            placements[i] = next[i]
            onSave()
        }
    }

    fun resetLayerVisibility(screen: Screen) {
        val next = placements.map { item -> if (screen in item.hiddenLayerScreens) item.copy(hiddenLayerScreens = item.hiddenLayerScreens - screen) else item }
        if (next != placements && save(next)) {
            placements.clear()
            placements.addAll(next)
        }
    }

    internal fun rename(id: Int, label: String): Boolean {
        val index = placements.indexOfFirst { it.id == id }
        if (index < 0) return false
        val widget = placements[index]
        if (widget.label == label) return true
        val renamed = widget.copy(label = label)
        val next = placements.toMutableList().apply { set(index, renamed) }
        if (!save(next)) return false
        placements[index] = renamed
        onSave()
        return true
    }

    fun replace(old: AndroidWidget, widget: AndroidWidget): Boolean {
        val i = placements.indexOfFirst { it.id == old.id && it.provider == old.provider }
        if (i < 0 || widget.provider != old.provider || (widget.id != old.id && widget.id in ids)) return false
        val next = placements.toMutableList()
        next[i] = widget.copy(page = placements[i].page, faceLayer = placements[i].faceLayer, hiddenLayerScreens = placements[i].hiddenLayerScreens)
        if (old.id != widget.id && !layout.copyPlacement(old.key, widget.key)) return false
        if (!save(next)) {
            if (old.id != widget.id) layout.remove(widget.key)
            return false
        }
        placements[i] = next[i]
        if (old.id != widget.id) {
            layout.remove(old.key)
            onDelete(old)
        }
        onSave()
        return true
    }

    fun remove(key: String): Boolean {
        val widget = placements.firstOrNull { it.key == key } ?: return false
        if (!save(placements - widget)) return false
        placements.remove(widget)
        layout.remove(key)
        onDelete(widget)
        onSave()
        return true
    }

    private fun save(next: List<AndroidWidget>): Boolean {
        val array = JSONArray()
        for (w in next) {
            array.put(JSONObject().put("id", w.id).put("page", w.page).put("provider", w.provider.flattenToString())
                .put("label", w.label).put("w", w.size.first).put("h", w.size.second)
                .put("minW", w.minSize.first).put("minH", w.minSize.second).put("faceLayer", w.faceLayer)
                .put("hiddenLayerScreens", JSONArray(w.hiddenLayerScreens.map(Screen::key))))
        }
        return prefs.edit().putString(ITEMS, Versioned.write(VERSION, array)).commit()
    }

    private companion object {
        const val ITEMS = "items"
        const val VERSION = 2
    }
}
