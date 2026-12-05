package dev.omalauncher.eta

private val captureVerb = Regex("""(?:^|[\s/"'`])omalauncher\s+kwgt\s+capture(?=\s|$)""")

internal fun etaCaptureConversationTarget(title: String): String? {
    val match = captureVerb.find(title) ?: return null
    return title.substring(match.range.last + 1).trimStart().takeWhile { !it.isWhitespace() && it !in "`'\"" }
        .take(128).ifEmpty { "current" }
}

internal fun etaCompactModelName(id: String): String {
    val suffix = id.lastIndexOf('(')
    return if (suffix > 0 && id.endsWith(')')) id.take(suffix).trimEnd() else id
}
