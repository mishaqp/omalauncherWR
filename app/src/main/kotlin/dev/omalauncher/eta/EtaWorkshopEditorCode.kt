package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Lexer
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.T
import dev.omalauncher.widgets.lang.Token
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal enum class EtaWorkshopInk { Comment, Keyword, Node, Property, Number, Text }
internal data class EtaWorkshopSpan(val start: Int, val end: Int, val ink: EtaWorkshopInk)

internal fun etaWorkshopInputFits(source: CharSequence) =
    source.length <= ETA_WORKSHOP_SOURCE_LIMIT && source.toString().toByteArray().size <= ETA_WORKSHOP_SOURCE_LIMIT

private val owlKeywords = setOf(
    "app", "widget", "size", "minSize", "meta", "screen", "source", "state", "let", "persist", "asset", "component",
    "strings", "requires", "every", "frame", "when", "on", "at", "if", "else", "for", "in", "true", "false", "null",
)

internal fun etaWorkshopSyntax(source: String): List<EtaWorkshopSpan> = buildList {
    fun tokens(text: String): List<Token>? = try {
        Lexer(text).run()
    } catch (_: CompileError) {
        null
    } catch (_: NumberFormatException) {
        null
    }
    fun mark(start: Int, tokens: List<Token>) {
        var offset = start
        for ((i, token) in tokens.withIndex()) {
            val position = start + token.pos
            while (offset < position && source[offset].isWhitespace()) offset++
            if (offset < position) {
                var end = position
                while (source[end - 1].isWhitespace()) end--
                add(EtaWorkshopSpan(offset, end, EtaWorkshopInk.Comment))
            }
            offset = position + token.text.length
            val ink = when (token.type) {
                T.Num -> EtaWorkshopInk.Number
                T.Str -> EtaWorkshopInk.Text
                T.Ident -> when {
                    token.text in owlKeywords -> EtaWorkshopInk.Keyword
                    tokens.getOrNull(i + 1)?.isP(":") == true -> EtaWorkshopInk.Property
                    token.text.first().isUpperCase() || tokens.getOrNull(i + 1)?.isP("(") == true -> EtaWorkshopInk.Node
                    else -> continue
                }
                else -> continue
            }
            add(EtaWorkshopSpan(position, offset, ink))
        }
    }
    val complete = tokens(source)
    if (complete != null) mark(0, complete) else {
        var start = 0
        while (start < source.length) {
            val end = source.indexOf('\n', start).takeIf { it >= 0 } ?: source.length
            if (start < end) tokens(source.substring(start, end))?.let { mark(start, it) }
            start = end + 1
        }
    }
}

internal data class EtaWorkshopReview(
    val checked: EtaWorkshopChecked? = null, val message: String? = null, val offset: Int? = null,
)

private fun workshopOffset(code: String, line: Int, column: Int): Int? {
    if (line < 1 || column < 1) return null
    var start = 0
    repeat(line - 1) {
        val next = code.indexOf('\n', start)
        if (next < 0) return null
        start = next + 1
    }
    val end = code.indexOf('\n', start).takeIf { it >= 0 } ?: code.length
    return (start + column - 1).takeIf { it in start..end }
}

private val workshopLocation = Regex("""^(\d+):(\d+): """)

internal suspend fun etaWorkshopEditorReview(
    project: EtaWorkshopProject, source: String, checkCode: (EtaWorkshopProject, String) -> EtaWorkshopChecked,
): EtaWorkshopReview? {
    if (source.isBlank()) return null
    if (source != project.source) delay(360)
    return withContext(Dispatchers.IO) { etaWorkshopReview(project, source, checkCode) }
}

internal fun etaWorkshopEditorWarning(before: EtaWorkshopChecked?, after: EtaWorkshopChecked?): String? {
    if (before == null || after == null || before.source == after.source) return null
    return try {
        etaCheckWorkshopPersist(before.program, after.program)
        null
    } catch (error: IllegalArgumentException) {
        error.message
    }
}

internal fun etaWorkshopReview(
    project: EtaWorkshopProject, source: String, checkCode: (EtaWorkshopProject, String) -> EtaWorkshopChecked,
): EtaWorkshopReview = try {
    EtaWorkshopReview(checked = checkCode(project, source))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    val message = error.message.orEmpty().etaTextPrefix(2400)
    val location = workshopLocation.find(message)
    val line = location?.groupValues?.get(1)?.toIntOrNull()
    val column = location?.groupValues?.get(2)?.toIntOrNull()
    if (line != null && column != null) {
        val code = source.trim()
        val leading = source.length - source.trimStart().length
        val at = workshopOffset(code, line, column)
        val offset = at?.plus(leading)
        if (offset == null) EtaWorkshopReview(message = message) else {
            val (row, col) = Source(source).lineCol(offset)
            val detail = message.substring(location.range.last + 1).substringBefore('\n')
            EtaWorkshopReview(message = "$row:$col: $detail", offset = offset)
        }
    } else EtaWorkshopReview(message = message)
}

internal data class EtaWorkshopDiff(val rows: List<EtaChangeRow>) {
    val added = rows.count { it.edit == EtaLineEdit.Added }
    val removed = rows.count { it.edit == EtaLineEdit.Removed }
}

internal fun etaWorkshopDiff(current: String, target: String) =
    EtaWorkshopDiff(if (current == target) emptyList() else etaChangeRows(current, target))
