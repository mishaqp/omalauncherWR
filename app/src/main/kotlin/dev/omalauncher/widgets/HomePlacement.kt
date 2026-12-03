package dev.omalauncher.widgets

import androidx.compose.ui.unit.IntRect

internal data class HomePlacement(val key: String, val page: Int, val cell: Cell? = null, val frame: FaceFrame? = null) {
    private val positioned get() = cell != null || frame != null

    fun preservesPairWith(other: HomePlacement, saved: Map<String, HomePlacement>): Boolean {
        val before = saved[key] ?: return false
        val otherBefore = saved[other.key] ?: return false
        return before.page == otherBefore.page && before.copy(page = page) == this && otherBefore.copy(page = page) == other
    }

    fun bounds(grid: HomeGridMetrics?): IntRect? = when {
        frame != null -> grid?.viewport?.let { frame.resolve(it, fit = true) }
        cell != null -> grid?.gridRect(cell)
        else -> null
    }

    companion object {
        fun positioned(items: Iterable<HomePlacement>) = items.filter(HomePlacement::positioned)
    }
}

internal data class HomePlacementConflict(val key: String, val other: String, val needsMeasurement: Boolean = false, val fromRowChange: Boolean = false)

internal fun homePlacementConflicts(
    saved: List<HomePlacement>,
    requested: List<HomePlacement>,
    metrics: HomeGridMetrics?,
    removed: Set<String> = emptySet(),
    fixedUsedRows: Int = 0,
): List<HomePlacementConflict> {
    val before = saved.associateBy(HomePlacement::key)
    val after = (requested + saved.filterNot { it.key in removed }).distinctBy(HomePlacement::key)
    fun geometry(items: List<HomePlacement>) = metrics?.withUsedRows(maxOf(fixedUsedRows, items.maxOfOrNull { it.cell?.bottom ?: 0 } ?: 0))
    val old = geometry(saved)
    val measured = geometry(after)
    return buildList {
        for (page in HomePlacement.positioned(after).groupBy(HomePlacement::page).values) {
            for ((i, item) in page.withIndex()) for (j in i + 1 until page.size) {
                val other = page[j]
                if (item.preservesPairWith(other, before)) {
                    if (old?.rows != measured?.rows && (item.frame == null) != (other.frame == null) &&
                        item.intersects(other, old) == false && item.intersects(other, measured) == true
                    ) add(HomePlacementConflict(item.key, other.key, fromRowChange = true))
                    continue
                }
                val (changed, blockedBy) = if (before[item.key] != item) item to other else other to item
                when (item.intersects(other, measured)) {
                    true -> add(HomePlacementConflict(changed.key, blockedBy.key))
                    null -> add(HomePlacementConflict(changed.key, blockedBy.key, needsMeasurement = true))
                    false -> Unit
                }
            }
        }
    }
}

private fun HomePlacement.intersects(other: HomePlacement, metrics: HomeGridMetrics?): Boolean? {
    if (cell != null && other.cell != null) return cell.overlaps(other.cell)
    val a = bounds(metrics) ?: return null
    val b = other.bounds(metrics) ?: return null
    return a.intersectsFrame(b)
}

internal fun faceLayersForDrawing(items: List<HomeItem>) = items.filterIsInstance<AndroidWidget>().filter(AndroidWidget::faceLayer).sortedBy(AndroidWidget::id)
