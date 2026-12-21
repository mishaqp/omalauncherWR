package dev.omalauncher.eta

private val etaHeaderGpt = Regex("""gpt-([0-9]+(?:\.[0-9]+)*o?)(?:-(astra|terra|codex|mini|nano|max|pro))?""")

internal fun etaHeaderModelName(model: String): String {
    val parsed = etaHeaderGpt.matchEntire(model) ?: return model
    val (version, variant) = parsed.destructured
    return "GPT-$version" + if (variant.isEmpty()) "" else " " + variant.replaceFirstChar { it.uppercaseChar() }
}

internal fun etaHeaderShowsNewChat(width: Float, fontScale: Float) = width >= 176f + 106f * fontScale.coerceAtLeast(1f)

internal enum class EtaAccessChip { Full, Label, Icon }

internal fun etaAccessChip(available: Float, fontScale: Float): EtaAccessChip {
    val scale = fontScale.coerceAtLeast(1f)
    return when {
        available >= 80f + 94f * scale -> EtaAccessChip.Full
        available >= 50f + 77f * scale -> EtaAccessChip.Label
        else -> EtaAccessChip.Icon
    }
}

internal fun etaAccessWidth(available: Float, fontScale: Float): Float {
    val scale = fontScale.coerceAtLeast(1f)
    return when (etaAccessChip(available, scale)) {
        EtaAccessChip.Full -> minOf(available - 48f, 53f + 54f * scale)
        EtaAccessChip.Label -> minOf(available - 48f, 22f + 54f * scale)
        EtaAccessChip.Icon -> 48f
    }
}

internal fun etaProgressPlan(messages: List<EtaMessage>): EtaTurnPlan? =
    messages.lastOrNull { it.role == "user" && !it.liveClarification }?.turnPlan?.takeIf { it.outcome == null && it.steps.isNotEmpty() }
