/*
 * Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
 * Block, fenced code and inline AST handling adapted for Omalauncher on 2026-12-03 from
 * https://github.com/Mangi-11/Eta/tree/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/markdown
 */
package dev.omalauncher.eta

import java.net.URI
import java.util.concurrent.CancellationException
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes as E
import org.intellij.markdown.MarkdownTokenTypes as T
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes as G
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes as GT
import org.intellij.markdown.html.entities.Entities
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser

internal enum class EtaColumn { Default, Left, Right, Center }
internal enum class EtaMdMark { Bold, Italic, Code, Strike, Link }
internal data class EtaSpan(val kind: EtaMdMark, val start: Int, val end: Int, val url: String? = null)
internal data class EtaRich(val text: String, val marks: List<EtaSpan> = emptyList())

internal sealed interface EtaMd {
    data class Paragraph(val body: EtaRich) : EtaMd
    data class Heading(val level: Int, val body: EtaRich) : EtaMd
    data class Code(val language: String, val text: String) : EtaMd {
        val spans = etaCodeSpans(language, text)
    }
    data class Quote(val blocks: List<EtaMd>) : EtaMd
    data class Item(val marker: String, val blocks: List<EtaMd>)
    data class Items(val items: List<Item>) : EtaMd
    data class Table(val rows: List<List<EtaRich>>, val alignments: List<EtaColumn> = emptyList()) : EtaMd
    data object Rule : EtaMd
}

private class TooComplex : RuntimeException()

internal fun etaAnswerHeadings(blocks: List<EtaMd>, length: Int): List<IndexedValue<EtaMd.Heading>> {
    val sections = blocks.mapIndexedNotNull { index, block ->
        if (block is EtaMd.Heading && block.body.text.isNotBlank()) IndexedValue(index, block) else null
    }
    return if (sections.size >= 2 || length >= 1200) sections else emptyList()
}

private val headings = listOf(E.ATX_1, E.ATX_2, E.ATX_3, E.ATX_4, E.ATX_5, E.ATX_6)
private val escapedOrEntity = Regex("""\\([!-/:-@\[-`{-~])|&(#(?:[xX][0-9a-fA-F]{1,8}|[0-9]{1,8})|[A-Za-z][A-Za-z0-9]{1,31});""")

private fun markdownText(value: String): String = escapedOrEntity.replace(value) { match ->
    match.groups[1]?.let { return@replace it.value }
    val name = match.groupValues[2]
    val code = when {
        name.startsWith("#x", true) -> name.substring(2).toIntOrNull(16)
        name.startsWith('#') -> name.substring(1).toIntOrNull()
        else -> Entities.map[match.value]
    }
    if (code != null && code in 1..0x10ffff && code !in 0xd800..0xdfff) String(Character.toChars(code)) else match.value
}

private fun longAnswerBlocks(text: String, checkCancelled: () -> Unit): List<EtaMd>? {
    if (text.length > 96_000) return null
    val source = text.replace("\r\n", "\n").replace('\r', '\n')
    if (source.count { it == '\n' } > 1603) return null
    val blocks = mutableListOf<EtaMd>()
    var start = 0
    var fence = ""
    var language = ""
    fun paragraph(end: Int) {
        val content = source.substring(start, end).trim('\n')
        if (content.isNotBlank()) blocks.add(EtaMd.Paragraph(EtaRich(content)))
    }
    var cursor = 0
    for (line in source.lineSequence()) {
        checkCancelled()
        if (blocks.size >= 238) return null
        val next = (cursor + line.length + 1).coerceAtMost(source.length)
        val token = line.trimStart(' ')
        if (line.length - token.length <= 3) {
            if (fence.isNotEmpty()) {
                if (token.startsWith(fence) && token.trimEnd().all { it == fence[0] }) {
                    blocks.add(EtaMd.Code(language, source.substring(start, cursor).removeSuffix("\n")))
                    fence = ""
                    start = next
                }
            } else if (token.startsWith("```") || token.startsWith("~~~")) {
                paragraph(cursor)
                fence = token.takeWhile { it == token[0] }
                language = token.drop(fence.length).trimStart().takeWhile { it.isLetterOrDigit() || it in "_-.+#" }.take(48)
                start = next
            } else if (token.startsWith('#')) {
                val level = token.takeWhile { it == '#' }.length
                if (level in 1..6 && token.getOrNull(level)?.isWhitespace() == true) {
                    val title = token.drop(level).trim()
                    if (title.isNotEmpty()) {
                        paragraph(cursor)
                        blocks.add(EtaMd.Heading(level, EtaRich(title)))
                        start = next
                    }
                }
            }
        }
        cursor = next
    }
    if (fence.isNotEmpty() || blocks.isEmpty()) return null
    paragraph(source.length)
    return blocks
}

internal fun parseEtaMarkdown(text: String, checkCancelled: () -> Unit = {}): List<EtaMd> {
    if (text.isEmpty()) return emptyList()
    val plain = listOf(EtaMd.Paragraph(EtaRich(text)))
    if (text.length > 32_000 || text.count { it == '\n' } > 512) {
        checkCancelled()
        return longAnswerBlocks(text, checkCancelled) ?: plain
    }
    val source = text.replace("\r\n", "\n").replace('\r', '\n')
    return try {
        val parser = MarkdownParser(GFMFlavourDescriptor(), assertionsEnabled = false, cancellationToken = CancellationToken(checkCancelled))
        val root = parser.buildMarkdownTreeFromString(source as CharSequence)
        val links = if ("]:" in source) LinkMap.buildLinkMap(root, source) else null
        EtaDocument(source, links).blocks(root, 0)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: TooComplex) {
        longAnswerBlocks(text, checkCancelled) ?: plain
    } catch (_: RuntimeException) {
        plain
    } catch (_: StackOverflowError) {
        plain
    }
}

private class EtaDocument(private val source: String, private val links: LinkMap?) {
    private var displayed = 0

    private fun ASTNode.raw(): String = source.substring(startOffset, endOffset)
    private fun ASTNode.child(type: IElementType) = children.firstOrNull { it.type == type }

    fun blocks(node: ASTNode, depth: Int): List<EtaMd> {
        if (depth > 10) throw TooComplex()
        return node.children.mapNotNull { child ->
            val block = when (child.type) {
                T.EOL, T.WHITE_SPACE, T.BLOCK_QUOTE, T.LIST_BULLET, T.LIST_NUMBER, GT.CHECK_BOX, E.LINK_DEFINITION -> null
                E.PARAGRAPH -> EtaMd.Paragraph(inline(child.children))
                in headings -> EtaMd.Heading(headings.indexOf(child.type) + 1, inline(child.child(T.ATX_CONTENT)?.children.orEmpty()))
                E.SETEXT_1, E.SETEXT_2 -> EtaMd.Heading(if (child.type == E.SETEXT_1) 1 else 2, inline(child.child(T.SETEXT_CONTENT)?.children.orEmpty()))
                E.CODE_FENCE -> fenced(child)
                E.CODE_BLOCK -> EtaMd.Code("", child.children.joinToString("") {
                    if (it.type == T.CODE_LINE) it.raw().removePrefix("    ").removePrefix("\t") else it.raw()
                }.trimEnd('\n'))
                E.BLOCK_QUOTE -> EtaMd.Quote(blocks(child, depth + 1))
                E.UNORDERED_LIST, E.ORDERED_LIST -> list(child, depth)
                G.TABLE -> table(child)
                T.HORIZONTAL_RULE -> EtaMd.Rule
                else -> child.raw().takeIf(String::isNotBlank)?.let { EtaMd.Paragraph(EtaRich(it)) }
            }
            if (block != null && ++displayed > 240) throw TooComplex()
            block
        }
    }

    private fun list(node: ASTNode, depth: Int): EtaMd.Items {
        val items = node.children.filter { it.type == E.LIST_ITEM }
        val start = items.firstOrNull()?.child(T.LIST_NUMBER)?.raw()?.takeWhile(Char::isDigit)?.toIntOrNull() ?: 1
        return EtaMd.Items(items.mapIndexed { i, item ->
            val box = item.child(GT.CHECK_BOX)
            val marker = when {
                box != null -> if ('x' in box.raw().lowercase()) "☑" else "☐"
                node.type == E.ORDERED_LIST -> "${start + i}."
                else -> "•"
            }
            EtaMd.Item(marker, blocks(item, depth + 1))
        })
    }

    private fun fenced(node: ASTNode): EtaMd.Code {
        val language = node.child(T.FENCE_LANG)?.raw().orEmpty().trim().takeWhile { !it.isWhitespace() }.take(40)
        val text = StringBuilder()
        var inBody = false
        for (child in node.children) {
            when (child.type) {
                T.CODE_FENCE_END -> break
                T.EOL -> if (inBody) text.append('\n') else inBody = true
                T.CODE_FENCE_CONTENT -> if (inBody) text.append(child.raw())
            }
        }
        if (text.endsWith('\n') && node.child(T.CODE_FENCE_END) != null) text.setLength(text.length - 1)
        return EtaMd.Code(language, text.toString())
    }

    private fun table(node: ASTNode): EtaMd {
        val rows = node.children.filter { it.type == G.HEADER || it.type == G.ROW }
        val columns = rows.first().children.count { it.type == GT.CELL }
        if (columns !in 1..12 || rows.size * columns > 160) return EtaMd.Paragraph(EtaRich(node.raw()))
        displayed += rows.size * columns
        val alignments = node.child(GT.TABLE_SEPARATOR)?.raw().orEmpty().trim()
            .removePrefix("|").removeSuffix("|").split('|').map {
                val rule = it.trim()
                when {
                    rule.startsWith(':') && rule.endsWith(':') -> EtaColumn.Center
                    rule.endsWith(':') -> EtaColumn.Right
                    rule.startsWith(':') -> EtaColumn.Left
                    else -> EtaColumn.Default
                }
            }
        return EtaMd.Table(rows.map { row ->
            val cells = row.children.filter { it.type == GT.CELL }
            List(columns) { pos -> inline(cells.getOrNull(pos)?.children.orEmpty()) }
        }, alignments)
    }

    private fun inline(nodes: List<ASTNode>): EtaRich {
        val text = StringBuilder()
        val marks = mutableListOf<EtaSpan>()

        fun mark(kind: EtaMdMark, start: Int, url: String? = null) {
            if (start < text.length) marks += EtaSpan(kind, start, text.length, url)
        }

        fun visit(node: ASTNode, parent: IElementType?, depth: Int) {
            if (depth > 48 || marks.size > 2000) throw TooComplex()
            val start = text.length
            fun children() = node.children.forEach { visit(it, node.type, depth + 1) }
            when (node.type) {
                E.STRONG, E.EMPH, G.STRIKETHROUGH -> {
                    children()
                    mark(when (node.type) { E.STRONG -> EtaMdMark.Bold; E.EMPH -> EtaMdMark.Italic; else -> EtaMdMark.Strike }, start)
                }
                E.CODE_SPAN -> {
                    val raw = source.substring(node.children.first().endOffset, node.children.last().startOffset).replace('\n', ' ')
                    text.append(if (raw.length >= 2 && raw.startsWith(' ') && raw.endsWith(' ') && raw.isNotBlank()) raw.substring(1, raw.lastIndex) else raw)
                    mark(EtaMdMark.Code, start)
                }
                E.INLINE_LINK, E.FULL_REFERENCE_LINK, E.SHORT_REFERENCE_LINK, E.IMAGE -> {
                    val link = if (node.type == E.IMAGE) node.children.firstOrNull { it.type == E.INLINE_LINK || it.type == E.FULL_REFERENCE_LINK || it.type == E.SHORT_REFERENCE_LINK } ?: node else node
                    val label = link.child(E.LINK_TEXT) ?: link.child(E.LINK_LABEL)
                    val destination = link.child(E.LINK_DESTINATION)?.raw()?.removeSurrounding("<", ">")
                        ?: link.child(E.LINK_LABEL)?.let { links?.getLinkInfo(it.raw())?.destination?.toString() }
                    if (destination == null && node.type != E.IMAGE) text.append(node.raw())
                    else {
                        label?.children?.filterNot { it.type == T.LBRACKET || it.type == T.RBRACKET }?.forEach { visit(it, label.type, depth + 1) }
                        if (text.length == start) text.append(destination.orEmpty())
                        if (node.type != E.IMAGE && destination != null) webUrl(destination)?.let { mark(EtaMdMark.Link, start, it) }
                    }
                }
                E.AUTOLINK, GT.GFM_AUTOLINK, T.AUTOLINK, T.EMAIL_AUTOLINK -> {
                    val raw = node.raw().removeSurrounding("<", ">")
                    text.append(raw)
                    val url = if (raw.startsWith("www.", true)) "https://$raw" else raw
                    webUrl(url)?.let { mark(EtaMdMark.Link, start, it) }
                }
                T.EMPH -> if (parent != E.STRONG && parent != E.EMPH) text.append(node.raw())
                GT.TILDE -> if (parent != G.STRIKETHROUGH) text.append(node.raw())
                T.EOL -> if (text.lastOrNull() != '\n') text.append('\n')
                T.HARD_LINE_BREAK -> text.append('\n')
                T.BLOCK_QUOTE -> Unit
                T.WHITE_SPACE -> if (text.isNotEmpty() && text.last() != '\n') text.append(node.raw())
                else -> if (node.children.isNotEmpty()) children() else text.append(markdownText(node.raw()))
            }
        }

        nodes.forEach { visit(it, null, 0) }
        val end = text.length - text.takeLastWhile(Char::isWhitespace).length
        return EtaRich(text.substring(0, end), marks.mapNotNull {
            if (it.start >= end) null else it.copy(end = minOf(it.end, end))
        })
    }

    private fun webUrl(value: String): String? {
        val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return null }
        return value.takeIf { uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrEmpty() && uri.userInfo == null }
    }
}
