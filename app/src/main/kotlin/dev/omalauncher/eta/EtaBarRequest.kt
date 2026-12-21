package dev.omalauncher.eta

import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign

internal fun etaBarRequestPrompt(wish: String, instructions: String) = etaBarRequestPrompt(wish, instructions, null)

internal fun etaBarRequestPrompt(wish: String, instructions: String, current: BarDesign?) = buildString {
    append(wish).append(" \n\n")
    appendLine(instructions)
    appendLine("background, color, muted, accent, border = #RRGGBB")
    appendLine("color/background ≥ 4.5:1 · muted/background ≥ 3:1 · accent/background ≥ 3:1")
    appendLine("radius 0..32 · borderWidth 0..3 · fontSize 12..22 · font ∈ {mono, sans, serif}")
    appendLine("height 48..88 dp · opacity 0..100 % (background only) · blur 0..24 dp (image only)")
    appendLine("agent, mic, eta = true|false · animation = none|fade|scale")
    appendLine("""left, right = arrays, ≤ 6 buttons total. Add only requested buttons, e.g. {"icon":"camera","tap":"app:pick.camera","hold":"none","size":24}""")
    appendLine("size 16..40 · tap, hold = none|eta|search|voice|drawer|settings|terminal|app:<package>")
    appendLine("icon = eta|search|voice|drawer|settings|terminal|star|camera|heart|app:<package>|image:@1")
    appendLine("Use the same app:<package> for an app logo and its launch action. For unknown packages use app:pick.<name>.")
    appendLine("""image = "" or @1..@7. Reuse an alias for the same item. I will pick apps and images locally. No files or URLs.""")
    appendLine("```oml-bar")
    appendLine((current ?: BarDesign()).etaExample())
    append("```")
}

private fun slotId(index: Int) = index.toString().padStart(64, '0')

private fun BarDesign.etaExample(): String {
    var apps = 0
    var images = 0
    val aliases = refs().associateWith { ref ->
        if (ref.startsWith("image:")) "image:${slotId(++images)}" else "app:pick.app${++apps}"
    }
    val example = bindRefs(aliases).encode(includeDefaults = true)
    return (1..images).fold(example) { json, index -> json.replace(slotId(index), "@$index") }
}

private fun BarDesign.bindRefs(choices: Map<String, String>): BarDesign {
    fun selected(ref: String) = choices[ref] ?: ref
    fun bind(button: BarButton) = button.copy(
        icon = selected(button.icon), tap = selected(button.tap), hold = selected(button.hold),
    )
    return copy(image = selected("image:$image").removePrefix("image:"), left = left.map(::bind), right = right.map(::bind))
}

internal class EtaBarTemplate private constructor(val design: BarDesign, val aliases: Map<String, String>) {
    val refs = design.refs()

    fun bind(choices: Map<String, String>) = design.bindRefs(choices)

    fun pending(choices: Map<String, String>, missing: Set<String>) = refs.filter { ref ->
        (ref in aliases && ref !in choices) || (choices[ref] ?: ref) in missing
    }

    companion object {
        private val slot = Regex(""""(image:)?@([1-7])"""")
        private val appAlias = Regex("app:pick\\.[a-zA-Z][a-zA-Z0-9_]*")

        fun parse(source: String): EtaBarTemplate? {
            if (source.length !in 2..4096) return null
            val aliases = mutableMapOf<String, String>()
            val normalized = slot.replace(source) { match ->
                val (prefix, number) = match.destructured
                val id = slotId(number.toInt())
                aliases["image:$id"] = "@$number"
                """"$prefix$id""""
            }
            if (aliases.keys.any { it.removePrefix("image:") in source }) return null
            val design = BarDesign.parse(normalized) ?: return null
            for (ref in design.refs()) if (appAlias.matches(ref)) aliases[ref] = ref.removePrefix("app:pick.")
            return EtaBarTemplate(design, aliases)
        }
    }
}

internal fun etaBarRequestSeed(
    prompt: String?, profile: String?, agent: EtaConsoleAgent?, settings: EtaConsoleSettings = EtaConsoleSettings(),
): EtaChatSeed {
    if (prompt == null) return EtaChatSeed(restoreLegacyDraft = false)
    return EtaChatSeed(
        profileKey = profile.takeIf { agent == null },
        localChat = agent?.let { EtaLocalChat(agent = it, settings = settings) },
        restoreLegacyDraft = false,
        initialDraft = EtaDraft(prompt),
    )
}
