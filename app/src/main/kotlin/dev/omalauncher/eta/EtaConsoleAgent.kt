package dev.omalauncher.eta

internal enum class EtaConsoleAgent(val bin: String) {
    Codex("codex");

    fun validThreadId(value: String): Boolean = when (this) {
        Codex -> etaLocalCodexThreadIdValid(value)
    }

    val acceptsImages: Boolean get() = true
}
