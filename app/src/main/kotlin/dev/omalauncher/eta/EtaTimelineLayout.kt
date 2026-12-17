package dev.omalauncher.eta

internal data class EtaTimelineRow(val messageIndex: Int, val journalIndices: List<Int> = emptyList())

internal fun etaTimelineRows(messages: List<EtaMessage>): List<EtaTimelineRow> {
    val rows = mutableListOf<EtaTimelineRow>()
    var requestRow: Int? = null
    var journal: MutableList<Int>? = null
    messages.forEachIndexed { index, message ->
        val owner = requestRow
        if (message.role == "activity" && owner != null) {
            val indices = journal ?: mutableListOf<Int>().also {
                rows[owner] = rows[owner].copy(journalIndices = it)
                journal = it
            }
            indices.add(index)
        } else {
            if (message.role == "user" && !message.liveClarification) {
                requestRow = rows.size
                journal = null
            }
            rows += EtaTimelineRow(index)
        }
    }
    return rows
}

internal fun EtaTimelineRow.owns(index: Int) = messageIndex == index || index in journalIndices
