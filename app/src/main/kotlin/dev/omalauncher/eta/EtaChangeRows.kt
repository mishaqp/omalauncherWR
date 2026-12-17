package dev.omalauncher.eta

internal enum class EtaLineEdit { Added, Removed, Same, Gap }
internal data class EtaChangeRow(val edit: EtaLineEdit, val text: String)

internal fun etaChangeRows(before: String?, after: String): List<EtaChangeRow> {
    val old = before?.takeIf(String::isNotEmpty)?.lines().orEmpty()
    val new = after.takeIf(String::isNotEmpty)?.lines().orEmpty()
    var start = 0
    var m = old.size
    var n = new.size
    while (start < minOf(m, n) && old[start] == new[start]) start++
    while (m > start && n > start && old[m - 1] == new[n - 1]) {
        m--
        n--
    }
    val width = n - start + 1
    val area = (m - start + 1).toLong() * width
    val length = if (area <= 1_000_000L) IntArray(area.toInt()) else null
    fun index(i: Int, j: Int) = (i - start) * width + (j - start)
    if (length != null) {
        for (i in m - 1 downTo start) for (j in n - 1 downTo start) {
            length[index(i, j)] = if (old[i] == new[j]) 1 + length[index(i + 1, j + 1)]
                else maxOf(length[index(i + 1, j)], length[index(i, j + 1)])
        }
    }
    return buildList {
        val gap = EtaChangeRow(EtaLineEdit.Gap, "⋯")
        var context = 0
        fun unchanged(row: String) {
            context++
            if (context == 6) this[lastIndex - 2] = gap
            if (context > 5) removeAt(lastIndex - 1)
            add(EtaChangeRow(EtaLineEdit.Same, row))
        }
        if (start > 2) add(gap)
        for (i in maxOf(start - 2, 0) until start) unchanged(old[i])
        var i = start
        var j = start
        while (i < m || j < n) {
            if (i < m && j < n && old[i] == new[j]) {
                unchanged(old[i])
                i++
                j++
            } else {
                context = 0
                val remove = i < m && (j == n || length == null ||
                    length[index(i + 1, j)] >= length[index(i, j + 1)])
                if (remove) add(EtaChangeRow(EtaLineEdit.Removed, old[i++]))
                else add(EtaChangeRow(EtaLineEdit.Added, new[j++]))
            }
        }
        for (k in m until minOf(m + 2, old.size)) unchanged(old[k])
        if (m + 2 < old.size) add(gap)
    }
}
