package dev.omalauncher.eta

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

internal data class EtaWorkshopTextSite(val line: Int, val column: Int) {
    override fun toString() = "$line:$column"

    companion object {
        fun at(starts: IntArray, offset: Int): EtaWorkshopTextSite {
            val row = starts.binarySearch(offset).let { if (it >= 0) it else -it - 2 }
            return EtaWorkshopTextSite(row + 1, offset - starts[row] + 1)
        }
    }
}

internal enum class EtaWorkshopTextIssue { Clipped, Ellipsis, Overlap }

internal data class EtaWorkshopVisualWarning(
    val issue: EtaWorkshopTextIssue, val site: EtaWorkshopTextSite, val other: EtaWorkshopTextSite? = null,
)

internal data class EtaWorkshopVisualLabel(
    val site: EtaWorkshopTextSite, val lines: List<Rect>, val overflow: EtaWorkshopTextIssue? = null,
)

internal fun etaWorkshopVisibleLabel(
    site: EtaWorkshopTextSite, lines: List<Rect>, overflow: EtaWorkshopTextIssue?, visible: Rect,
    origin: Offset, scale: Float, density: Float, scroll: Boolean,
): EtaWorkshopVisualLabel? {
    if (!visible.isFinite || scroll && visible.isEmpty) return null
    var issue = overflow
    val bounds = buildList {
        for (line in lines) {
            val rect = Rect(origin + line.topLeft * scale, origin + line.bottomRight * scale)
            val clipped = rect.intersect(visible)
            if (!scroll && issue == null && (rect.width - clipped.width > 1f || rect.height - clipped.height > 1f)) {
                issue = EtaWorkshopTextIssue.Clipped
            }
            if (!clipped.isEmpty && clipped.isFinite) add(Rect(clipped.topLeft / density, clipped.bottomRight / density))
        }
    }
    return if (bounds.isEmpty() && issue == null) null else EtaWorkshopVisualLabel(site, bounds, issue)
}

internal data class EtaWorkshopVisualReport(
    val cells: Pair<Int, Int>?, val widthDp: Int, val heightDp: Int,
    private val labels: List<EtaWorkshopVisualLabel>,
) {
    val measured get() = labels.size
    val warnings = warnings(labels)

    fun nearestLine(x: Float, y: Float): Int? {
        if (x !in 0f..1f || y !in 0f..1f) return null
        val px = x * widthDp
        val py = y * heightDp
        var distance = 20f * 20f
        var line: Int? = null
        for (label in labels) for (rect in label.lines) {
            val dx = px - px.coerceIn(rect.left, rect.right)
            val dy = py - py.coerceIn(rect.top, rect.bottom)
            val d = dx * dx + dy * dy
            if (d <= distance) {
                distance = d
                line = label.site.line
            }
        }
        return line
    }

    fun diagnostic(): String? {
        if (warnings.isEmpty()) return null
        return buildString {
            append("Preview ")
            cells?.let { append("${it.first}x${it.second} cells, ") }
            append("${widthDp}x${heightDp} dp. Measured OWL label warnings (line:column)")
            for (warning in warnings) {
                append("\n${warning.site} ")
                append(when (warning.issue) {
                    EtaWorkshopTextIssue.Clipped -> "text clipped"
                    EtaWorkshopTextIssue.Ellipsis -> "text truncated with ellipsis"
                    EtaWorkshopTextIssue.Overlap -> "possible text overlap with ${warning.other}"
                })
            }
        }
    }

    private fun warnings(labels: List<EtaWorkshopVisualLabel>): List<EtaWorkshopVisualWarning> {
        val found = linkedSetOf<EtaWorkshopVisualWarning>()
        val lines = mutableListOf<Pair<Int, Rect>>()
        for ((index, label) in labels.withIndex()) {
            label.overflow?.let { found += EtaWorkshopVisualWarning(it, label.site) }
            if (found.size >= MAX_WARNINGS) return found.toList()
            for (line in label.lines) if (lines.size < 512) lines += index to line
        }
        lines.sortBy { it.second.top }
        for ((i, entry) in lines.withIndex()) {
            val (first, a) = entry
            for (j in i + 1 until lines.size) {
                val (second, b) = lines[j]
                if (b.top >= a.bottom) break
                if (first == second) continue
                val intersection = a.intersect(b)
                if (intersection.width < 1f || intersection.height < minOf(a.height, b.height) * .35f) continue
                val site = labels[minOf(first, second)].site
                val other = labels[maxOf(first, second)].site
                found += EtaWorkshopVisualWarning(EtaWorkshopTextIssue.Overlap, site, other)
                if (found.size >= MAX_WARNINGS) return found.toList()
            }
        }
        return found.toList()
    }

    private companion object {
        const val MAX_WARNINGS = 24
    }
}
