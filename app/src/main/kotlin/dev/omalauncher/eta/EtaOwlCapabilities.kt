package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.*

internal fun validateEtaVisualProgram(
    program: Program, source: String, extraSources: Set<String> = emptySet(),
    extraActions: Set<String> = emptySet(), extraReports: Set<String> = emptySet(),
) {
    val allowedSources = setOf("clock", "android.device", "android.battery") + extraSources
    require(program.globals.filterIsInstance<Global.Source>().all { it.kind in allowedSources } &&
        program.commands.all { it in extraReports } && program.requires.isEmpty() && !program.needsLinux && !program.terminal && !program.browser) {
        "Eta publishes local visual widgets with clock, device or battery data. This source requires external access."
    }
    val localActions = setOf("screen", "close", "refresh", "haptic") + extraActions
    val externalActions = Builtins.actions.keys - localActions
    require(Lexer(source).run().zipWithNext().none { (name, next) -> name.type == T.Ident && name.text in externalActions && next.isP("(") }) {
        "Eta only permits local widget actions. Use the normal editor for external actions."
    }
    fun asset(value: Value?) = (value as? Str)?.v?.startsWith("asset:") == true
    fun font(value: Value?) = asset(value) || (value as? Str)?.v in setOf("mono", "sans", "serif", "icon")
    fun checkRender(nodes: List<WNode>) {
        for (node in nodes) when (node) {
            is WNode.If -> { checkRender(node.then); checkRender(node.orElse) }
            is WNode.For -> checkRender(node.body)
            is WNode.Lets -> checkRender(node.children)
            is WNode.Use -> checkRender(node.body)
            is WNode.Element -> {
                if (node.kind == "Image") require(asset(node.props["src"]?.const)) { "Use an embedded image asset." }
                node.props["font"]?.let { require(font(it.const)) { "Use a built-in font or embedded font asset." } }
                node.props["spans"]?.let { spans ->
                    val items = (spans.const as? Lst)?.items
                    require(items != null && items.all { item ->
                        (item as? Obj)?.fields?.get("font")?.let(::font) != false
                    }) { "Use local, constant rich text spans or separate Text nodes." }
                }
                checkRender(node.children)
            }
            is WNode.Draw -> {
                if (node.op == "image") require(asset(node.args.firstOrNull()?.const)) { "Use an embedded drawing asset." }
                node.named["image"]?.let { require(asset(it.const)) { "Use an embedded texture." } }
                node.named["font"]?.let { require(font(it.const)) { "Use a built-in or embedded font." } }
                node.children?.let(::checkRender)
            }
        }
    }
    require(program.shaders.all { it != null && Compiler.shaderImages(it).isEmpty() }) { "Use a local shader without external image uniforms." }
    checkRender(program.root)
    program.screen?.let(::checkRender)
}
