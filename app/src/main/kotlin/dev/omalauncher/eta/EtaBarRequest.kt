package dev.omalauncher.eta

internal fun etaBarRequestPrompt(wish: String, instructions: String) = buildString {
    append(wish).append(" \n\n")
    appendLine(instructions)
    appendLine("background, color, muted, accent, border = #RRGGBB")
    appendLine("color/background ≥ 4.5:1 · muted/background ≥ 3:1 · accent/background ≥ 3:1")
    appendLine("radius 0..32 · borderWidth 0..3 · fontSize 12..22 · font ∈ {mono, sans, serif}")
    appendLine("```oml-bar")
    appendLine("""{"background":"#13151A","color":"#FFFFFF","muted":"#B0B7C8","accent":"#B5D0FF","border":"#35405A","borderWidth":1,"radius":22,"fontSize":16,"font":"sans"}""")
    append("```")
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
