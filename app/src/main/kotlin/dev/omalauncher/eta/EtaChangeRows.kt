package dev.omalauncher.eta

internal enum class EtaLineEdit { Added, Removed, Same, Gap }

internal data class EtaChangeRow(
    val edit: EtaLineEdit,
    val text: String,
    val beforeLine: Int? = null,
    val afterLine: Int? = null,
    val highlight: IntRange? = null,
    val ending: String? = null,
    val hidden: List<EtaChangeRow> = emptyList(),
) {
    override fun toString() = "EtaChangeRow($edit, $beforeLine, $afterLine)"
}

private val terminator = Regex("\r\n|[\r\n]")

private fun linesOf(source: String): List<String> = buildList {
    var from = 0
    for (match in terminator.findAll(source)) {
        val end = match.range.last + 1
        add(source.substring(from, end))
        from = end
    }
    if (from < source.length) add(source.substring(from))
}

internal fun etaChangeRows(before: String?, after: String): List<EtaChangeRow> {
    if (before.orEmpty() == after) return emptyList()
    val old = linesOf(before.orEmpty())
    val new = linesOf(after)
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
    val rows = mutableListOf<EtaChangeRow>()
    fun unchanged(i: Int, j: Int) {
        rows += EtaChangeRow(EtaLineEdit.Same, old[i].trimEnd('\r', '\n'), i + 1, j + 1)
    }
    fun changes(fromOld: Int, toOld: Int, fromNew: Int, toNew: Int) {
        val paired = toOld - fromOld == toNew - fromNew
        for (i in fromOld until toOld) {
            rows += changedLine(old[i], if (paired) new[fromNew + (i - fromOld)] else null, i + 1, removed = true)
        }
        for (j in fromNew until toNew) {
            rows += changedLine(new[j], if (paired) old[fromOld + (j - fromNew)] else null, j + 1, removed = false)
        }
    }
    for (i in 0 until start) unchanged(i, i)
    var i = start
    var j = start
    while (i < m && j < n) {
        if (old[i] == new[j]) {
            unchanged(i++, j++)
            continue
        }
        val fromOld = i
        val fromNew = j
        while (i < m && j < n && old[i] != new[j]) {
            if (length != null) {
                if (length[index(i + 1, j)] >= length[index(i, j + 1)]) i++ else j++
            } else {
                val lookAheadOld = (i + 1 until minOf(i + 17, m)).firstOrNull { old[it] == new[j] }
                val lookAheadNew = (j + 1 until minOf(j + 17, n)).firstOrNull { new[it] == old[i] }
                when {
                    lookAheadOld != null && (lookAheadNew == null || lookAheadOld - i <= lookAheadNew - j) -> i = lookAheadOld
                    lookAheadNew != null -> j = lookAheadNew
                    else -> { i++; j++ }
                }
            }
        }
        if (i == m || j == n) { i = m; j = n }
        changes(fromOld, i, fromNew, j)
    }
    changes(i, m, j, n)
    for (offset in 0 until old.size - m) unchanged(m + offset, n + offset)
    return foldContext(rows)
}

private fun changedLine(line: String, other: String?, number: Int, removed: Boolean): EtaChangeRow {
    val text = line.trimEnd('\r', '\n')
    val paired = other?.trimEnd('\r', '\n')
    val ending = if (text == paired) line.substring(text.length) else null
    val highlight = if (paired == null || text == paired) null else {
        val start = text.commonPrefixWith(paired).length
        val tail = text.substring(start).commonSuffixWith(paired.substring(start)).length
        (start until text.length - tail).takeUnless { it.isEmpty() || it == text.indices }
    }
    return EtaChangeRow(if (removed) EtaLineEdit.Removed else EtaLineEdit.Added, text,
        beforeLine = number.takeIf { removed }, afterLine = number.takeUnless { removed },
        highlight = highlight, ending = ending)
}

private fun foldContext(rows: List<EtaChangeRow>): List<EtaChangeRow> = buildList {
    var i = 0
    while (i < rows.size) {
        if (rows[i].edit != EtaLineEdit.Same) {
            add(rows[i++])
            continue
        }
        val start = i
        while (i < rows.size && rows[i].edit == EtaLineEdit.Same) i++
        val from = if (start == 0) 0 else start + 2
        val to = if (i == rows.size) i else i - 2
        if (from < to) {
            addAll(rows.subList(start, from))
            add(EtaChangeRow(EtaLineEdit.Gap, "⋯", hidden = rows.subList(from, to)))
            addAll(rows.subList(to, i))
        } else addAll(rows.subList(start, i))
    }
}
