package dev.omalauncher.eta

import androidx.annotation.MainThread
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.isFacePage
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_LOCAL_HOME_CONTEXT_BYTES = 8 * 1024
private const val MAX_WIDGET_ROWS = 36

internal data class EtaLocalHomePageKey(val screen: Screen, val page: Int) {
    fun json() = JSONObject().put("screen", screen.key).put("page", page)
}

internal enum class EtaLocalPlacement(val key: String) { Face("face"), GridCell("saved_grid_cell"), FaceFrame("saved_face_frame"), Known("known_unplaced") }

internal data class EtaLocalHomeWidget(
    val target: String,
    val kind: String,
    val title: String,
    val placement: EtaLocalPlacement,
    val cell: Cell? = null,
    val owlBasename: String? = null,
    val androidId: Int? = null,
    val compiled: Boolean? = null,
    val automaticCandidate: Boolean = false,
) {
    fun json(): JSONObject = JSONObject().put("kind", kind).put("title", title.snapshotTitle())
        .put("placement", placement.key).putOpt("file", owlBasename).putOpt("id", androidId)
        .putOpt("compiled", compiled).put("automaticCandidate", automaticCandidate)
        .putOpt("cell", cell?.let { JSONObject().put("x", it.x).put("y", it.y).put("columns", it.w).put("rows", it.h) })
}

internal fun etaHomePageKind(page: Int, hasFace: Boolean) = when {
    hasFace -> "face"
    isFacePage(page) -> "face_without_owner"
    else -> "grid"
}

internal fun etaNativeWidgetCount(items: List<HomeItem>) = items.count { it is AndroidWidgetItem }

internal data class EtaLocalHomePage(
    val key: EtaLocalHomePageKey,
    val kind: String,
    val widgets: List<EtaLocalHomeWidget>,
    val androidWidgetCount: Int = 0,
)

@MainThread
internal fun captureEtaLocalHomeContext(runtime: Runtime, entry: EtaLaunchContext, workspace: String?): String {
    val engine = runtime.widgets
    val layout = engine.layout
    val live = EtaLocalHomePageKey(layout.screen, engine.activePage)
    if (!engine.loaded) return etaLocalHomeContextJson(entry, live, false, workspace, emptyList())
    val key = entry.target?.takeIf(EtaOwlFiles::validName)
    val page = key?.let { name -> engine.pages.firstOrNull { n -> engine.itemsOn(n).any { it.key == name } } }
    val nearby = listOfNotNull(page, live.page, entry.pageOnKnownScreen()?.takeIf { it.screen == live.screen }?.page)
        .distinct().filter { it in engine.pages }
    val snapshots = nearby.map { number ->
        val items = engine.itemsOn(number)
        val owner = layout.owner(items)
        val kind = etaHomePageKind(number, owner != null)
        val widgets = items.filterIsInstance<WidgetItem>().mapNotNull { item ->
            if (!EtaOwlFiles.validName(item.key) || item.spec.kind !in EtaOwlFiles.HOME_KINDS) return@mapNotNull null
            val cell = layout.cell(item.key, live.screen)
            val placement = when {
                owner?.key == item.key -> EtaLocalPlacement.Face
                kind == "grid" && !item.isFace && cell != null -> EtaLocalPlacement.GridCell
                else -> return@mapNotNull null
            }
            EtaLocalHomeWidget(item.key, if (item.isFace) "owl_face" else "owl_widget", item.spec.name, placement,
                cell.takeIf { placement == EtaLocalPlacement.GridCell }, owlBasename = item.key, compiled = item.spec.program != null,
                automaticCandidate = !engine.isAgentWidget(item.spec))
        }
        EtaLocalHomePage(EtaLocalHomePageKey(live.screen, number), kind, widgets, etaNativeWidgetCount(items))
    }
    val known = key != null && engine.specs.any { it.file.name == key && it.kind in EtaOwlFiles.HOME_KINDS }
    return etaLocalHomeContextJson(entry, live, true, workspace, snapshots, known, captureEtaHomeAppearance(runtime))
}

internal fun etaLocalHomeContextJson(
    entry: EtaLaunchContext,
    live: EtaLocalHomePageKey,
    ready: Boolean,
    workspace: String?,
    pages: List<EtaLocalHomePage>,
    knownTarget: Boolean = false,
    appearance: EtaHomeAppearance? = null,
): String {
    val explicit = entry.target?.takeIf(::validLocalHomeTarget)
    val opening = entry.pageOnKnownScreen()
    val sorted = pages.sortedBy { when (it.key) { live -> 0; opening -> 1; else -> 2 } }
    val matched = if (!ready || explicit == null) null else sorted.firstNotNullOfOrNull { page ->
        page.widgets.singleOrNull { it.target == explicit && it.placement != EtaLocalPlacement.Known }?.let { page.key to it }
    }
    val focus = matched?.first ?: live
    val status = when {
        entry.target != null && explicit == null -> "invalid"
        !ready -> "layout_not_ready"
        explicit == null -> "current_page"
        matched != null -> "placed"
        knownTarget -> "known_unplaced"
        else -> "not_found"
    }
    val array = JSONArray()
    val root = JSONObject().put("schema", 1).put("layoutReady", ready)
        .put("entry", JSONObject().put("origin", entry.origin.name.lowercase()).put("screen", opening?.screen?.key ?: JSONObject.NULL)
            .put("page", opening?.page ?: JSONObject.NULL).put("target", explicit ?: JSONObject.NULL))
        .put("live", live.json()).put("focus", focus.json())
        .put("selection", JSONObject().put("status", status).putOpt("widget", matched?.second?.json()))
        .put("archWorkspace", workspace?.takeIf(EtaWorkspace::valid) ?: JSONObject.NULL).put("pages", array).put("truncated", false)
    if (ready && appearance?.live == live) root.put("homeAppearance", appearance.json())
    val priority = sorted.sortedBy { it.key != focus }.take(4)
    val lists = if (!ready) emptyList() else priority.map { page ->
        val widgets = JSONArray()
        array.put(page.key.json().put("kind", page.kind).put("widgetCount", page.widgets.size)
            .put("androidWidgetCount", page.androidWidgetCount)
            .put("eligibleOwlCount", page.widgets.count { it.automaticCandidate }).put("widgets", widgets))
        page.widgets.sortedWith(compareBy<EtaLocalHomeWidget> { it.target != explicit }
            .thenBy { !it.automaticCandidate }.thenBy { it.placement == EtaLocalPlacement.Known }) to widgets
    }
    val grid = root.optJSONObject("homeAppearance")?.optJSONObject("grid")
    var used = root.toString().encodeToByteArray().size
    if (grid != null && used > ETA_LOCAL_HOME_CONTEXT_BYTES) {
        grid.put("occupied", JSONArray()).put("partial", true)
        used = root.toString().encodeToByteArray().size
    }
    var count = 0
    choose@ for ((items, output) in lists) for (item in items) {
        val descriptor = item.json()
        val bytes = descriptor.toString().encodeToByteArray().size + 1
        if (count == MAX_WIDGET_ROWS || used + bytes > ETA_LOCAL_HOME_CONTEXT_BYTES) break@choose
        output.put(descriptor)
        count++
        used += bytes
    }
    return root.put("truncated", ready && (grid?.optBoolean("partial") == true || priority.size < pages.size || count < pages.sumOf { it.widgets.size })).toString()
}

private fun EtaLaunchContext.pageOnKnownScreen(): EtaLocalHomePageKey? {
    val kind = Screen.entries.firstOrNull { it.key == screen } ?: return null
    return page?.let { EtaLocalHomePageKey(kind, it) }
}

private fun validLocalHomeTarget(target: String) = EtaOwlFiles.validName(target) ||
    (target.substringBefore(':') in setOf("kwgt", "appwidget") && target.substringAfter(':').let { suffix ->
        suffix.toIntOrNull()?.let { it > 0 && it.toString() == suffix } == true
    })

private fun String.snapshotTitle() = etaTextPrefix(120).filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
