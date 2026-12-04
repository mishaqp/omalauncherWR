package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Body
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Col
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Decl
import dev.omalauncher.widgets.lang.Expr
import dev.omalauncher.widgets.lang.Item
import dev.omalauncher.widgets.lang.Lexer
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Parser
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Token

private val styleNodes = setOf("Column", "Row", "Flow", "Box", "Grid", "Text", "Image", "Button", "Progress", "Ring", "Sparkline", "Spacer")
private val numericStyle = setOf("width", "height", "size", "padding", "gap", "radius", "border", "opacity", "fontSize", "fontWeight", "letterSpacing", "thickness")
private val colorStyle = setOf("background", "color", "borderColor", "tint", "track")

internal fun etaPreservesOwlBehavior(before: String, after: String): Boolean {
    if (before.length > 60 * 1024 || after.length > 60 * 1024) return false
    return try {
        val original = visualTokens(before) ?: return false
        val edited = visualTokens(after) ?: return false
        original.tokens.size == edited.tokens.size && original.tokens.indices.all { i ->
            val old = original.tokens[i]
            val new = edited.tokens[i]
            val field = original.fields[old.pos]
            old.type == new.type && old.nl == new.nl &&
                (old.text == new.text || (field != null && edited.fields[new.pos] == field))
        }
    } catch (_: CompileError) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: StackOverflowError) {
        false
    }
}

private data class VisualTokens(val tokens: List<Token>, val fields: Map<Int, Pair<String, String>>)

private fun visualTokens(source: String): VisualTokens? {
    val ast = Parser.parse(source)
    if (ast.kind != OwlKind.Widget && ast.kind != OwlKind.Face) return null
    val components = ast.body.decls.filterIsInstance<Decl.Component>()
    if (components.any { it.name in styleNodes }) return null
    val fields = mutableMapOf<Int, Pair<String, String>>()
    val pending = ArrayDeque<Body>()
    pending.addLast(ast.body)
    for (component in components) pending.addLast(component.body)
    while (pending.isNotEmpty()) {
        for (item in pending.removeLast().items) {
            when (item) {
                is Item.If -> {
                    pending.addLast(item.then)
                    item.orElse?.let(pending::addLast)
                }
                is Item.For -> pending.addLast(item.body)
                is Item.Node -> if (item.type in styleNodes) {
                    pending.addLast(item.body)
                    for (prop in item.body.props) {
                        val literal = prop.value as? Expr.Lit ?: continue
                        val allowed = when (val value = literal.value) {
                            is Col -> prop.name in colorStyle
                            is Num -> prop.name in numericStyle && value.v.isFinite()
                            is Str -> prop.name == "text" && (item.type == "Text" || item.type == "Button")
                            is Bool -> item.type == "Text" && (prop.name == "bold" || prop.name == "italic")
                            else -> false
                        }
                        if (allowed) fields[literal.pos] = item.type to prop.name
                    }
                }
                is Item.Call, is Item.Let -> Unit
            }
        }
    }
    return VisualTokens(Lexer(source).run(), fields)
}
